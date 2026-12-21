package com.jarvis.assistant.reminder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.data.local.ReminderDao
import com.jarvis.assistant.data.local.ReminderEntity
import com.jarvis.assistant.data.local.ReminderStatus
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Result of a reminder write. [message] is written for speech, so it never claims more than
 * what actually happened.
 */
sealed interface ReminderWriteResult {
    data class Success(val reminder: ReminderEntity, val message: String) : ReminderWriteResult
    data class Duplicate(val reminder: ReminderEntity, val message: String) : ReminderWriteResult
    data class Failed(val message: String) : ReminderWriteResult
}

/**
 * Owns reminder persistence and scheduling.
 *
 * Invariants:
 * - A reminder is only reported as set after [ReminderAlarmScheduler] accepted the alarm.
 *   If arming fails, the row is rolled back so the UI never shows a reminder that cannot fire.
 * - Cancelling changes [ReminderStatus] *and* disarms the OS alarm. The status check is the
 *   durable half: even if an alarm fires late, [ReminderAlertReceiver] ignores non-pending rows.
 * - Completed reminders stay in the database (history) but are no longer pending, so they can
 *   never fire again.
 * - Creating the same title at the same instant twice returns [ReminderWriteResult.Duplicate]
 *   instead of a second row.
 */
class ReminderManager internal constructor(
    private val dao: ReminderDao,
    private val scheduler: ReminderScheduler,
    private val notificationsEnabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Legacy API kept for existing callers; creates a relative reminder. */
    suspend fun create(title: String, delayMillis: Long): ReminderEntity {
        val now = clock()
        val result = createAt(title, now + delayMillis)
        return when (result) {
            is ReminderWriteResult.Success -> result.reminder
            is ReminderWriteResult.Duplicate -> result.reminder
            is ReminderWriteResult.Failed -> throw IOException(result.message)
        }
    }

    suspend fun createAt(title: String, scheduledAt: Long): ReminderWriteResult {
        val normalizedTitle = normalizeTitle(title)
        if (normalizedTitle.isEmpty()) {
            return ReminderWriteResult.Failed("A reminder needs something to remember.")
        }
        if (normalizedTitle.length > MAX_TITLE_LENGTH) {
            return ReminderWriteResult.Failed(
                "A reminder title must be at most $MAX_TITLE_LENGTH characters.",
            )
        }
        val now = clock()
        if (scheduledAt <= now) {
            return ReminderWriteResult.Failed("That reminder time has already passed, so I did not set it.")
        }
        if (!notificationsEnabled()) {
            return ReminderWriteResult.Failed(
                "Notifications are off for FRIDAY, so a reminder could not alert you. " +
                    "Allow notifications, then ask again.",
            )
        }

        dao.findDuplicate(normalizedTitle, scheduledAt, DUPLICATE_WINDOW_MILLIS)?.let { existing ->
            return ReminderWriteResult.Duplicate(
                existing,
                "You already have a reminder for \"${existing.title}\" at ${speakTime(existing.scheduledAt)}.",
            )
        }

        val reminder = ReminderEntity(
            title = normalizedTitle,
            createdAt = now,
            scheduledAt = scheduledAt,
            // Derive a stable token from the clock and the schedule so two reminders created
            // in the same millisecond still differ; 0 is reserved for "unassigned".
            scheduleToken = nextToken(now, scheduledAt),
            status = ReminderStatus.PENDING,
        )
        val id = dao.insert(reminder)
        val saved = reminder.copy(id = id, scheduleToken = if (reminder.scheduleToken == 0L) id else reminder.scheduleToken)
        if (saved.scheduleToken != reminder.scheduleToken) {
            dao.update(saved)
        }

        return try {
            scheduler.schedule(saved, replaceExisting = true)
            dao.update(saved.copy(armedAt = now))
            ReminderWriteResult.Success(
                saved.copy(armedAt = now),
                "Your ${saved.title} reminder is set for ${speakTime(saved.scheduledAt)}.",
            )
        } catch (error: CancellationException) {
            runCatching { dao.delete(id) }
            throw error
        } catch (error: Exception) {
            try {
                dao.delete(id)
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            ReminderWriteResult.Failed(
                "FRIDAY could not schedule that reminder, so it was not created.",
            )
        }
    }

    /**
     * Edits the title and/or time. Re-arms the alarm only after the new row is saved, and
     * cancels the old alarm first so an edit can never leave two alarms behind.
     */
    suspend fun edit(
        reminderId: Long,
        newTitle: String?,
        newScheduledAt: Long?,
    ): ReminderWriteResult {
        val existing = dao.getReminder(reminderId)
            ?: return ReminderWriteResult.Failed("That reminder no longer exists.")
        val title = (newTitle ?: existing.title).trim().ifEmpty { existing.title }
        val scheduledAt = newScheduledAt ?: existing.scheduledAt
        if (scheduledAt <= clock()) {
            return ReminderWriteResult.Failed("The new reminder time has already passed.")
        }
        val updated = existing.copy(
            title = title,
            scheduledAt = scheduledAt,
            // A new token means the old alarm's PendingIntent cannot be reused by accident.
            scheduleToken = nextToken(clock(), scheduledAt),
            status = ReminderStatus.PENDING,
            completedAt = null,
            armedAt = null,
        )
        dao.update(updated)
        scheduler.cancel(existing)
        return try {
            scheduler.schedule(updated, replaceExisting = true)
            val armed = updated.copy(armedAt = clock())
            dao.update(armed)
            ReminderWriteResult.Success(
                armed,
                "Updated \"${armed.title}\" for ${speakTime(armed.scheduledAt)}.",
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Roll back to the previous row *and* re-arm it, so the user keeps what they had.
            dao.update(existing)
            runCatching { scheduler.schedule(existing, replaceExisting = true) }
            ReminderWriteResult.Failed("The reminder could not be rescheduled, so it was left unchanged.")
        }
    }

    suspend fun cancel(reminderId: Long): Boolean {
        if (reminderId <= 0L) return false
        val reminder = dao.getReminder(reminderId) ?: return false
        if (!reminder.isPending) return false
        scheduler.cancel(reminder)
        return dao.markCancelled(reminderId, clock()) > 0
    }

    /** Cancels the single pending reminder whose title matches. Ambiguity is reported. */
    suspend fun cancelByTitle(rawTitle: String): ReminderWriteResult {
        val wanted = normalize(rawTitle)
        val pending = dao.getPendingReminders()
        val matches = pending.filter { normalize(it.title) == wanted }
        val chosen = when {
            matches.size == 1 -> matches.single()
            matches.isEmpty() -> pending.filter {
                normalize(it.title).contains(wanted) || wanted.contains(normalize(it.title))
            }.singleOrNull()
            else -> null
        } ?: return if (matches.isEmpty()) {
            ReminderWriteResult.Failed("I couldn't find a reminder called \"${rawTitle.trim()}\".")
        } else {
            ReminderWriteResult.Failed(
                "More than one reminder matches \"${rawTitle.trim()}\". " +
                    matches.joinToString(", ") { "${it.title} at ${speakTime(it.scheduledAt)}" } +
                    ". Please cancel it from the Reminders screen.",
            )
        }
        scheduler.cancel(chosen)
        dao.markCancelled(chosen.id, clock())
        return ReminderWriteResult.Success(
            chosen.copy(status = ReminderStatus.CANCELLED, completedAt = clock()),
            "Cancelled your ${chosen.title} reminder.",
        )
    }

    suspend fun markCompleted(reminderId: Long): Boolean {
        val reminder = dao.getReminder(reminderId) ?: return false
        scheduler.cancel(reminder)
        return dao.markCompleted(reminderId, clock()) > 0
    }

    suspend fun delete(reminderId: Long): Boolean {
        val reminder = dao.getReminder(reminderId) ?: return false
        scheduler.cancel(reminder)
        return dao.delete(reminderId) > 0
    }

    suspend fun pendingReminders(): List<ReminderEntity> = dao.getPendingReminders()

    suspend fun allReminders(): List<ReminderEntity> = dao.getReminders()

    fun observeAll(): Flow<List<ReminderEntity>> = dao.observeReminders()
    fun observePending(): Flow<List<ReminderEntity>> = dao.observePendingReminders()

    /**
     * Re-arms every pending reminder. Called on app start, after a reboot, after the system
     * clock or time zone changes, and after exact-alarm permission is granted. Alarms do not
     * survive a reboot, so this is what makes reminders durable.
     *
     * Past-due reminders (the phone was off or the alarm was missed) still alert once,
     * immediately, instead of being silently dropped.
     */
    suspend fun reconcilePendingReminders() {
        dao.getPendingReminders().forEach { reminder ->
            try {
                scheduler.schedule(reminder, replaceExisting = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Keep the row: the next reconcile or app start retries it.
            }
        }
    }

    /**
     * Fixes up rows whose absolute time is meaningless after a time zone change: a reminder
     * scheduled in the past is not deleted, but it is re-armed so it fires as soon as
     * possible rather than never.
     */
    suspend fun rearmAfterTimeChange() {
        val now = clock()
        dao.getPendingReminders().forEach { reminder ->
            val target = if (reminder.scheduledAt <= now) now + MINUTE_IN_MILLIS else reminder.scheduledAt
            val adjusted = if (target == reminder.scheduledAt) reminder else reminder.copy(scheduledAt = target)
            if (adjusted != reminder) dao.update(adjusted)
            runCatching { scheduler.schedule(adjusted, replaceExisting = true) }
        }
    }

    private fun normalize(text: String): String =
        text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    /**
     * Keeps the user's own wording; only whitespace is collapsed so storage and comparison agree.
     */
    private fun normalizeTitle(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    private fun nextToken(now: Long, scheduledAt: Long): Long {
        // A process-wide counter makes the token unique even for two reminders created in the
        // same millisecond with the same schedule, which a pure clock hash did not guarantee.
        val sequence = tokenSequence.incrementAndGet()
        val token = ((now and 0x7FFF_FFFFL) shl 16) or ((scheduledAt / 1_000L) and 0xFFFFL)
        return (token xor sequence).takeIf { it > 0L } ?: sequence
    }

    companion object {
        private const val MAX_TITLE_LENGTH = 160
        private const val MINUTE_IN_MILLIS = 60_000L
        private val tokenSequence = java.util.concurrent.atomic.AtomicLong(0L)

        /** Two recognitions of the same sentence can land seconds apart; still one reminder. */
    /**
     * Window used to recognise the same spoken reminder twice. It only has to absorb the
     * retry of one voice command, so it is deliberately small: separate reminders a minute
     * apart must both survive.
     */
    private const val DUPLICATE_WINDOW_MILLIS = 2_000L

        /**
         * Spoken form of a reminder time, following the user's Android 12/24-hour setting.
         *
         * The *parser* accepts both formats regardless ("7:30 PM" and "19:30" both work);
         * only the confirmation follows the phone's own clock preference, so a user who reads
         * 24-hour times is not told "7:30 PM" and a user who reads AM/PM is not told "19:30".
         *
         * Falls back to the 12-hour form when no app context has been registered yet, which only
         * happens in plain unit tests that construct the manager directly.
         */
        fun speakTime(epochMillis: Long): String {
            val context = appContext
            val twentyFourHour = context != null &&
                android.text.format.DateFormat.is24HourFormat(context)
            val pattern = if (twentyFourHour) "HH:mm" else "h:mm a"
            return java.text.SimpleDateFormat(pattern, Locale.getDefault()).format(Date(epochMillis))
        }

        /** Registered by [create] so [speakTime] can follow the device clock preference. */
        @Volatile
        private var appContext: Context? = null

        fun displayTime(epochMillis: Long): String =
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMillis))

        fun create(context: Context, dao: ReminderDao): ReminderManager {
            val appContext = context.applicationContext
            this.appContext = appContext
            val alarmScheduler = ReminderAlarmScheduler(appContext)
            return ReminderManager(
                dao = dao,
                scheduler = AlarmManagerReminderScheduler(alarmScheduler),
                notificationsEnabled = { notificationsEnabled(appContext) },
            )
        }

        fun notificationsEnabled(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        /** Used by [ReminderAlertService] when the user taps DONE on the notification. */
        suspend fun markCompletedByService(context: Context, reminderId: Long, token: Long) {
            withContext(Dispatchers.IO) {
                val database = JarvisDatabaseFactory.create(context.applicationContext)
                try {
                    val dao = database.reminderDao()
                    val reminder = dao.getReminder(reminderId) ?: return@withContext
                    if (reminder.scheduleToken != token || !reminder.isPending) return@withContext
                    dao.update(
                        reminder.copy(
                            status = ReminderStatus.COMPLETED,
                            completedAt = System.currentTimeMillis(),
                        ),
                    )
                } finally {
                    database.close()
                }
            }
        }
    }
}

/** Adapts the AlarmManager-backed scheduler to the scheduler the manager depends on. */
internal class AlarmManagerReminderScheduler(
    private val alarms: ReminderAlarmScheduler,
) : ReminderScheduler {
    override suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean) {
        val result = alarms.schedule(reminder)
        if (!result.armed) {
            val failure = result as? ArmResult.Failed
            throw IOException(failure?.message ?: "The alarm could not be scheduled.")
        }
    }

    override suspend fun cancel(reminderId: Long) = Unit

    override suspend fun cancel(reminder: ReminderEntity) {
        alarms.cancel(reminder)
    }
}

fun ReminderEntity.displayText(): String {
    val whenText = ReminderManager.displayTime(scheduledAt)
    return "Reminder #$id: $title — $whenText"
}
