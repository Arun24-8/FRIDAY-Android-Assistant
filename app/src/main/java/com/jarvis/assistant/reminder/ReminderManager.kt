package com.jarvis.assistant.reminder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.local.ReminderDao
import com.jarvis.assistant.data.local.ReminderEntity
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException

class ReminderManager internal constructor(
    private val dao: ReminderDao,
    private val scheduler: ReminderScheduler,
    private val notificationsEnabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun create(title: String, delayMillis: Long): ReminderEntity {
        val normalizedTitle = title.trim()
        if (normalizedTitle.isEmpty() || normalizedTitle.length > MAX_TITLE_LENGTH) {
            throw IOException("Reminder text must contain between 1 and $MAX_TITLE_LENGTH characters.")
        }
        if (delayMillis <= 0L) throw IOException("Reminder time must be in the future.")
        if (!notificationsEnabled()) {
            throw IOException("Enable FRIDAY notifications before creating a reminder.")
        }

        val now = clock()
        val reminder = ReminderEntity(
            title = normalizedTitle,
            createdAt = now,
            scheduledAt = Math.addExact(now, delayMillis),
        )
        val id = dao.insert(reminder)
        val saved = reminder.copy(id = id)
        try {
            scheduler.schedule(saved, replaceExisting = true)
        } catch (error: CancellationException) {
            dao.delete(id)
            throw error
        } catch (error: Exception) {
            try {
                dao.delete(id)
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw IOException("FRIDAY could not schedule the reminder, so it was not created.", error)
        }
        return saved
    }

    suspend fun cancel(reminderId: Long): Boolean {
        if (reminderId <= 0L) return false
        if (dao.getReminder(reminderId) == null) return false
        scheduler.cancel(reminderId)
        return dao.delete(reminderId) > 0
    }

    suspend fun pendingReminders(): List<ReminderEntity> = dao.getReminders()

    suspend fun reconcilePendingReminders() {
        if (!notificationsEnabled()) return
        dao.getReminders().forEach { reminder ->
            scheduler.schedule(reminder, replaceExisting = false)
        }
    }

    companion object {
        private const val MAX_TITLE_LENGTH = 160

        fun create(context: Context, dao: ReminderDao): ReminderManager {
            val appContext = context.applicationContext
            return ReminderManager(
                dao = dao,
                scheduler = WorkManagerReminderScheduler(appContext),
                notificationsEnabled = {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(
                            appContext,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        false
                    } else {
                        NotificationManagerCompat.from(appContext).areNotificationsEnabled()
                    }
                },
            )
        }
    }
}

fun ReminderEntity.displayText(): String {
    val whenText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(scheduledAt))
    return "Reminder #$id: $title — $whenText"
}
