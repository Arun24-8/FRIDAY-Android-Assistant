package com.jarvis.assistant.reminder

import android.content.Context
import androidx.room.Room
import com.jarvis.assistant.data.local.JarvisDatabase
import com.jarvis.assistant.data.local.ReminderEntity
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderManagerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun createPersistsOnlyAfterWorkHasBeenQueued() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val scheduler = FakeReminderScheduler()
        val manager = ReminderManager(
            database.reminderDao(),
            scheduler,
            notificationsEnabled = { true },
            clock = { 1_000L },
        )

        try {
            val reminder = manager.create("take a break", 60_000L)
            assertEquals(1L, reminder.id)
            assertEquals(61_000L, reminder.scheduledAt)
            assertEquals(listOf(1L), scheduler.scheduledIds)
            // The stored row is the armed row; scheduleToken is assigned on creation.
            assertEquals(listOf(reminder.id), manager.pendingReminders().map { it.id })
            assertTrue("a stable schedule token must be assigned", reminder.scheduleToken > 0L)
        } finally {
            database.close()
        }
    }

    @Test
    fun failedSchedulingRollsBackReminderAndDoesNotReportSuccess() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val manager = ReminderManager(
            database.reminderDao(),
            FakeReminderScheduler(failScheduling = true),
            notificationsEnabled = { true },
            clock = { 1_000L },
        )

        try {
            val error = runCatching { manager.create("test", 60_000L) }.exceptionOrNull()
            assertTrue(error is IOException)
            assertTrue(manager.pendingReminders().isEmpty())
        } finally {
            database.close()
        }
    }

    @Test
    fun disabledNotificationsPreventCreatingAndCancellationRemovesScheduledWork() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val disabledManager = ReminderManager(
            database.reminderDao(),
            FakeReminderScheduler(),
            notificationsEnabled = { false },
            clock = { 1_000L },
        )
        val scheduler = FakeReminderScheduler()
        val manager = ReminderManager(
            database.reminderDao(),
            scheduler,
            notificationsEnabled = { true },
            clock = { 1_000L },
        )

        try {
            assertTrue(runCatching { disabledManager.create("blocked", 60_000L) }.exceptionOrNull() is IOException)
            assertTrue(manager.pendingReminders().isEmpty())
            val reminder = manager.create("cancel me", 60_000L)
            assertTrue(manager.cancel(reminder.id))
            assertFalse(manager.cancel(reminder.id))
            assertEquals(listOf(reminder.id), scheduler.cancelledIds)
            assertTrue(manager.pendingReminders().isEmpty())
        } finally {
            database.close()
        }
    }

    private class FakeReminderScheduler(
        private val failScheduling: Boolean = false,
    ) : ReminderScheduler {
        val scheduledIds = mutableListOf<Long>()
        val cancelledIds = mutableListOf<Long>()

        override suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean) {
            if (failScheduling) throw IOException("test scheduler failure")
            scheduledIds += reminder.id
        }

        override suspend fun cancel(reminder: ReminderEntity) {
            cancelledIds += reminder.id
        }

        override suspend fun cancel(reminderId: Long) {
            cancelledIds += reminderId
        }
    }
}
