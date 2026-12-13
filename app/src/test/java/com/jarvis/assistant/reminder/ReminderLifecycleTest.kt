package com.jarvis.assistant.reminder

import android.content.Context
import androidx.room.Room
import com.jarvis.assistant.data.local.JarvisDatabase
import com.jarvis.assistant.data.local.ReminderEntity
import com.jarvis.assistant.data.local.ReminderStatus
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

/**
 * Reminder lifecycle guarantees: no duplicates, cancellation is durable, completed reminders can
 * never fire again, and arming failure never looks like success.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderLifecycleTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun database(): JarvisDatabase =
        Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun manager(
        db: JarvisDatabase,
        scheduler: RecordingScheduler = RecordingScheduler(),
        now: Long = 1_000L,
        notifications: Boolean = true,
    ) = ReminderManager(db.reminderDao(), scheduler, { notifications }) { now }

    @Test
    fun `the same title at the same time is not duplicated`() = runBlocking {
        val db = database()
        try {
            val scheduler = RecordingScheduler()
            val manager = manager(db, scheduler)
            val first = manager.createAt("tcs exam", 61_000L)
            val second = manager.createAt("TCS exam  ", 61_000L)

            assertTrue(first is ReminderWriteResult.Success)
            assertTrue("a repeat must be reported as a duplicate, got $second", second is ReminderWriteResult.Duplicate)
            assertEquals(1, manager.pendingReminders().size)
            assertEquals(1, scheduler.scheduled.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `different times are separate reminders`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db)
            manager.createAt("study", 61_000L)
            manager.createAt("study", 121_000L)
            assertEquals(2, manager.pendingReminders().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `cancel persists the status and disarms the alarm`() = runBlocking {
        val db = database()
        try {
            val scheduler = RecordingScheduler()
            val manager = manager(db, scheduler)
            val created = manager.createAt("call mom", 61_000L) as ReminderWriteResult.Success

            assertTrue(manager.cancel(created.reminder.id))
            val stored = db.reminderDao().getReminder(created.reminder.id)!!
            assertEquals(ReminderStatus.CANCELLED, stored.status)
            assertFalse(stored.isPending)
            // The row survives so history is shown, but it is never pending again.
            assertTrue(manager.pendingReminders().isEmpty())
            assertEquals(listOf(created.reminder.id), scheduler.cancelled.map { it.id })
            // A second cancel is a no-op rather than an error.
            assertFalse(manager.cancel(created.reminder.id))
        } finally {
            db.close()
        }
    }

    @Test
    fun `completed reminders never become pending again`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db)
            val created = manager.createAt("submit report", 61_000L) as ReminderWriteResult.Success
            assertTrue(manager.markCompleted(created.reminder.id))

            val stored = db.reminderDao().getReminder(created.reminder.id)!!
            assertEquals(ReminderStatus.COMPLETED, stored.status)
            assertFalse(manager.markCompleted(created.reminder.id))
            assertTrue(manager.pendingReminders().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `a schedule failure rolls back and reports failure`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db, RecordingScheduler(fail = true))
            val result = manager.createAt("never armed", 61_000L)
            assertTrue(result is ReminderWriteResult.Failed)
            assertTrue(manager.pendingReminders().isEmpty())
            assertTrue(db.reminderDao().getReminders().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `a past time is refused instead of scheduled`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db, now = 100_000L)
            val result = manager.createAt("too late", 50_000L)
            assertTrue(result is ReminderWriteResult.Failed)
            assertTrue(manager.pendingReminders().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `disabled notifications refuse creation rather than silently failing later`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db, notifications = false)
            assertTrue(manager.createAt("quiet", 61_000L) is ReminderWriteResult.Failed)
            assertTrue(manager.pendingReminders().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `cancel by title targets the single matching pending reminder`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db)
            manager.createAt("tcs exam", 61_000L)
            manager.createAt("call friend", 62_000L)

            val result = manager.cancelByTitle("TCS exam")
            assertTrue(result is ReminderWriteResult.Success)
            assertEquals(listOf("call friend"), manager.pendingReminders().map { it.title })
        } finally {
            db.close()
        }
    }

    @Test
    fun `cancel by title reports an unknown reminder`() = runBlocking {
        val db = database()
        try {
            val manager = manager(db)
            manager.createAt("tcs exam", 61_000L)
            assertTrue(manager.cancelByTitle("dentist") is ReminderWriteResult.Failed)
        } finally {
            db.close()
        }
    }

    @Test
    fun `reconcile re-arms every pending reminder`() = runBlocking {
        val db = database()
        try {
            val scheduler = RecordingScheduler()
            val manager = manager(db, scheduler)
            manager.createAt("a", 61_000L)
            manager.createAt("b", 62_000L)
            scheduler.scheduled.clear()

            manager.reconcilePendingReminders()
            assertEquals(2, scheduler.scheduled.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `reconcile skips cancelled reminders`() = runBlocking {
        val db = database()
        try {
            val scheduler = RecordingScheduler()
            val manager = manager(db, scheduler)
            val created = manager.createAt("a", 61_000L) as ReminderWriteResult.Success
            manager.cancel(created.reminder.id)
            scheduler.scheduled.clear()

            manager.reconcilePendingReminders()
            assertTrue(scheduler.scheduled.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `edit replaces the alarm so two alarms are never left behind`() = runBlocking {
        val db = database()
        try {
            val scheduler = RecordingScheduler()
            val manager = manager(db, scheduler)
            val created = manager.createAt("study", 61_000L) as ReminderWriteResult.Success

            val edited = manager.edit(created.reminder.id, "study harder", 200_000L)
            assertTrue(edited is ReminderWriteResult.Success)
            assertEquals(1, scheduler.cancelled.size)
            val pending = manager.pendingReminders().single()
            assertEquals("study harder", pending.title)
            assertEquals(200_000L, pending.scheduledAt)
            assertTrue(
                "a new arming must use a new schedule token",
                pending.scheduleToken != created.reminder.scheduleToken,
            )
        } finally {
            db.close()
        }
    }

    private class RecordingScheduler(private val fail: Boolean = false) : ReminderScheduler {
        val scheduled = mutableListOf<ReminderEntity>()
        val cancelled = mutableListOf<ReminderEntity>()

        override suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean) {
            if (fail) throw IOException("scheduler refused")
            scheduled += reminder
        }

        override suspend fun cancel(reminder: ReminderEntity) {
            cancelled += reminder
        }

        override suspend fun cancel(reminderId: Long) {
            Unit
        }
    }
}
