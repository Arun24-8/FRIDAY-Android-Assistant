package com.jarvis.assistant.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import kotlinx.coroutines.CancellationException

class ReminderNotificationWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val reminderId = inputData.getLong(REMINDER_ID, INVALID_ID)
        if (reminderId <= 0L) return Result.failure()

        val database = JarvisDatabaseFactory.create(applicationContext)
        return try {
            val reminder = database.reminderDao().getReminder(reminderId) ?: return Result.success()
            if (reminder.scheduledAt > System.currentTimeMillis()) return Result.retry()
            if (!notificationsEnabled()) {
                Log.w(TAG, "Notification permission is disabled; reminder $reminderId remains saved.")
                return Result.success()
            }

            if (!showNotification(reminder)) {
                Log.w(TAG, "Android blocked reminder notification $reminderId; keeping it for recovery.")
                return Result.success()
            }
            database.reminderDao().delete(reminderId)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: SecurityException) {
            Log.w(TAG, "Android blocked reminder notification $reminderId.", error)
            Result.success()
        } catch (error: Exception) {
            Log.e(TAG, "Reminder $reminderId could not be delivered; WorkManager will retry.", error)
            Result.retry()
        } finally {
            database.close()
        }
    }

    private fun notificationsEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()
    }

    private fun showNotification(reminder: com.jarvis.assistant.data.local.ReminderEntity): Boolean {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "FRIDAY reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Notifications for reminders created in FRIDAY."
            },
        )
        val openFriday = PendingIntent.getActivity(
            applicationContext,
            reminder.id.hashCode(),
            Intent(applicationContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return try {
            NotificationManagerCompat.from(applicationContext).notify(
                reminder.id.hashCode(),
                NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("FRIDAY reminder")
                    .setContentText(reminder.title)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(openFriday)
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setWhen(reminder.scheduledAt)
                    .build(),
            )
            true
        } catch (error: SecurityException) {
            Log.w(TAG, "Android rejected reminder notification ${reminder.id}.", error)
            false
        }
    }

    companion object {
        const val REMINDER_ID = "reminder_id"
        private const val INVALID_ID = -1L
        private const val CHANNEL_ID = "friday_reminders"
        private const val TAG = "FridayReminderWorker"
    }
}
