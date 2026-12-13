package com.jarvis.assistant.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * Entry point for a fired reminder alarm.
 *
 * A BroadcastReceiver cannot ring, speak and show a notification reliably (it is killed
 * within seconds), so it verifies the reminder is still pending and then starts
 * [ReminderAlertService] as a foreground service. Verification here is what stops a stale
 * alarm from alerting after the user already cancelled or completed the reminder.
 */
class ReminderAlertReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMINDER_ALARM) return
        val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
        val token = intent.getLongExtra(EXTRA_SCHEDULE_TOKEN, -1L)
        if (reminderId <= 0L) return

        val appContext = context.applicationContext
        val pendingIntent = goAsync()
        val thread = Thread {
            try {
                val database = JarvisDatabaseFactory.create(appContext)
                val reminder = try {
                    runBlocking { database.reminderDao().getReminder(reminderId) }
                } finally {
                    database.close()
                }
                when {
                    reminder == null -> Log.i(TAG, "Reminder $reminderId no longer exists; ignoring alarm.")
                    !reminder.isPending -> Log.i(TAG, "Reminder $reminderId is ${reminder.status}; ignoring alarm.")
                    token > 0L && reminder.scheduleToken != token ->
                        Log.i(TAG, "Reminder $reminderId was rescheduled; ignoring stale alarm.")
                    else -> ReminderAlertService.start(appContext, reminderId, reminder.scheduleToken)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Could not start the reminder alert for $reminderId.", error)
            } finally {
                pendingIntent.finish()
            }
        }
        thread.start()
    }

    companion object {
        const val ACTION_REMINDER_ALARM = "com.jarvis.assistant.action.REMINDER_ALARM"
        const val EXTRA_REMINDER_ID = "reminder_id"
        const val EXTRA_SCHEDULE_TOKEN = "schedule_token"
        private const val TAG = "FridayReminderReceiver"
    }
}
