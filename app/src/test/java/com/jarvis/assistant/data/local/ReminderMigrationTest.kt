package com.jarvis.assistant.data.local

import android.content.Context
import androidx.room.Room
import com.jarvis.assistant.reminder.ReminderManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The v2.0 databases are already on user phones. Upgrading must add the reminder state machine
 * and the alarm registry **without** touching conversations or existing reminders.
 *
 * The legacy database is created by hand at schema version 3 so the real [MIGRATION_3_4] runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderMigrationTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun createLegacyVersion3(): String {
        val name = "legacy_v3_${System.nanoTime()}.db"
        val legacy = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        // Schema v3, as shipped in FRIDAY 2.0 (see MIGRATION_1_2 and MIGRATION_2_3).
        legacy.execSQL(
            """
            CREATE TABLE conversations (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                type TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                lastActivity INTEGER NOT NULL,
                active INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        legacy.execSQL(
            """
            CREATE TABLE conversation_messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                text TEXT NOT NULL,
                sender TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                conversationId INTEGER NOT NULL,
                FOREIGN KEY(conversationId) REFERENCES conversations(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        legacy.execSQL(
            "CREATE INDEX index_conversations_type_active ON conversations(type, active)",
        )
        legacy.execSQL(
            "CREATE INDEX index_conversation_messages_conversationId " +
                "ON conversation_messages(conversationId)",
        )
        legacy.execSQL(
            """
            CREATE TABLE reminders (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                title TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                scheduledAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        legacy.execSQL("CREATE INDEX index_reminders_scheduledAt ON reminders(scheduledAt)")
        legacy.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        legacy.execSQL(
            "INSERT INTO conversations (id, type, createdAt, lastActivity, active) " +
                "VALUES (1, 'TAP_AND_SPEAK', 1000, 3000, 1)",
        )
        legacy.execSQL(
            "INSERT INTO conversation_messages (text, sender, timestamp, conversationId) " +
                "VALUES ('old question', 'USER', 1000, 1), ('old answer', 'ASSISTANT', 3000, 1)",
        )
        legacy.execSQL(
            "INSERT INTO reminders (id, title, createdAt, scheduledAt) " +
                "VALUES (7, 'existing reminder', 1500, 999999999)",
        )
        legacy.version = 3
        legacy.close()
        return name
    }

    @Test
    fun `upgrading to version 4 keeps conversations and existing reminders`() = runBlocking {
        val name = createLegacyVersion3()
        val database = Room.databaseBuilder(context, JarvisDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()
        try {
            // Conversations are unchanged.
            val messages = database.conversationDao().observeActiveMessages("TAP_AND_SPEAK").first()
            assertEquals(listOf("old question", "old answer"), messages.map { it.text })
            assertEquals(1, database.conversationDao().observeConversations("TAP_AND_SPEAK").first().size)

            // The existing reminder survived and is now a pending, armed-capable row.
            val reminder = database.reminderDao().getReminder(7)
            assertTrue("the pre-existing reminder must survive", reminder != null)
            reminder!!
            assertEquals("existing reminder", reminder.title)
            assertEquals(1500L, reminder.createdAt)
            assertEquals(999_999_999L, reminder.scheduledAt)
            assertEquals(ReminderStatus.PENDING, reminder.status)
            assertTrue("a schedule token must be backfilled", reminder.scheduleToken > 0L)
            assertTrue(reminder.isPending)

            // The alarm registry table exists and is empty, so "delete all" cannot touch
            // alarms that were never created through FRIDAY.
            assertTrue(database.fridayAlarmDao().getActiveAlarms().isEmpty())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `a migrated reminder is listed by the manager`() = runBlocking {
        val name = createLegacyVersion3()
        val database = Room.databaseBuilder(context, JarvisDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()
        try {
            val manager = ReminderManager(
                database.reminderDao(),
                NoopScheduler,
                notificationsEnabled = { true },
                clock = { 1_000L },
            )
            val pending = manager.pendingReminders()
            assertEquals(listOf("existing reminder"), pending.map { it.title })
            assertFalse(pending.single().scheduleToken == 0L)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private object NoopScheduler : com.jarvis.assistant.reminder.ReminderScheduler {
        override suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean) = Unit
        override suspend fun cancel(reminder: ReminderEntity) = Unit
        override suspend fun cancel(reminderId: Long) = Unit
    }
}
