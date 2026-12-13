package com.jarvis.assistant.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * Re-arms reminders after Android forgets every alarm.
 *
 * The OS clears all AlarmManager alarms on reboot, and a time zone or clock change shifts
 * what "5 PM" means in UTC terms. This receiver handles all three and re-arms every pending
 * reminder. It runs in a single short-lived background thread (via `goAsync`) so it is safe
 * from a manifest receiver on Android 16.
 */
class ReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        Thread {
            try {
                val database = JarvisDatabaseFactory.create(appContext)
                try {
                    val manager = ReminderManager.create(appContext, database.reminderDao())
                    runBlocking {
                        if (action == Intent.ACTION_TIMEZONE_CHANGED || action == Intent.ACTION_TIME_CHANGED) {
                            manager.rearmAfterTimeChange()
                        } else {
                            manager.reconcilePendingReminders()
                        }
                    }
                } finally {
                    database.close()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Could not restore reminders after $action.", error)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "FridayReminderBoot"

        /**
         * BOOT_COMPLETED covers a normal restart; LOCKED_BOOT_COMPLETED is not used because
         * FRIDAY's data is credential-encrypted and unavailable before the first unlock.
         * MY_PACKAGE_REPLACED re-arms alarms after an app update clears them.
         */
        val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
        )
    }
}
