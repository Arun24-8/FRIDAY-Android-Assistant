package com.jarvis.assistant.reminder

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.jarvis.assistant.data.local.ReminderEntity
import java.util.concurrent.TimeUnit

internal interface ReminderScheduler {
    suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean)
    suspend fun cancel(reminderId: Long)
}

internal class WorkManagerReminderScheduler(context: Context) : ReminderScheduler {
    private val workManager = WorkManager.getInstance(context.applicationContext)

    override suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean) {
        val request = OneTimeWorkRequestBuilder<ReminderNotificationWorker>()
            .setInputData(workDataOf(ReminderNotificationWorker.REMINDER_ID to reminder.id))
            .setInitialDelay(
                (reminder.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L),
                TimeUnit.MILLISECONDS,
            )
            .build()
        val policy = if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager.enqueueUniqueWork(workName(reminder.id), policy, request).result.get()
    }

    override suspend fun cancel(reminderId: Long) {
        workManager.cancelUniqueWork(workName(reminderId)).result.get()
    }

    private fun workName(reminderId: Long) = "friday_reminder_$reminderId"
}
