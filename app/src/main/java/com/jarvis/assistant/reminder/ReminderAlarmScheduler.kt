package com.jarvis.assistant.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.jarvis.assistant.data.local.ReminderEntity

/**
 * Result of asking Android to hold a reminder. The caller must never claim success unless
 * this is [Armed.Exact] or [Armed.Inexact].
 */
sealed interface ArmResult {
    /** `setExactAndAllowWhileIdle` accepted the request. */
    data object Exact : ArmResult

    /** Exact alarms are not permitted, so a non-exact alarm was accepted instead. */
    data object Inexact : ArmResult

    /** the alarm API rejected the request; nothing is armed. */
    data class Failed(val message: String) : ArmResult

    val armed: Boolean get() = this is Exact || this is Inexact
}

/**
 * Arms reminders with [AlarmManager].
 *
 * Why AlarmManager and not WorkManager: WorkManager is designed for deferrable work. A
 * reminder must ring at the time the user asked for, even in Doze, and exact alarms (with
 * [AlarmManager.setExactAndAllowWhileIdle]) are the only supported mechanism that does that.
 * When `SCHEDULE_EXACT_ALARM` is denied, Android rejects exact alarms, so a normal alarm is
 * used instead and the caller reports that delivery may be delayed rather than overstating it.
 *
 * Each reminder's PendingIntent is keyed on its stable `scheduleToken`, so editing a reminder
 * replaces its alarm instead of stacking a second one.
 */
class ReminderAlarmScheduler(private val context: Context) {

    private val alarmManager: AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    fun canScheduleExact(): Boolean {
        val manager = alarmManager ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return manager.canScheduleExactAlarms()
    }

    fun schedule(reminder: ReminderEntity): ArmResult {
        val manager = alarmManager
            ?: return ArmResult.Failed("This device has no alarm service.")
        if (reminder.scheduledAt <= System.currentTimeMillis()) {
            return ArmResult.Failed("That time has already passed.")
        }
        val operation = pendingIntent(reminder, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ?: return ArmResult.Failed("Android could not create the reminder alarm.")
        return try {
            if (canScheduleExact()) {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.scheduledAt,
                    operation,
                )
                ArmResult.Exact
            } else {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.scheduledAt,
                    operation,
                )
                ArmResult.Inexact
            }
        } catch (error: SecurityException) {
            // Exact-alarm permission was revoked between the check and the call.
            Log.w(TAG, "Exact alarm denied; falling back to a normal alarm.", error)
            try {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.scheduledAt, operation)
                ArmResult.Inexact
            } catch (fallback: RuntimeException) {
                ArmResult.Failed("Android blocked the reminder alarm.")
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not arm reminder ${reminder.id}.", error)
            ArmResult.Failed("Android could not schedule the reminder alarm.")
        }
    }

    fun cancel(reminder: ReminderEntity): Boolean {
        val manager = alarmManager ?: return false
        val operation = pendingIntent(reminder, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            ?: return false
        return try {
            manager.cancel(operation)
            operation.cancel()
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not cancel alarm for reminder ${reminder.id}.", error)
            false
        }
    }

    fun isArmed(reminder: ReminderEntity): Boolean =
        alarmManager != null &&
            pendingIntent(reminder, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null

    /**
     * A UNIQUE request code per reminder. 32 bits is enough for billions of reminders, and
     * collisions across tokens would only share an alarm, never lose one.
     */
    fun requestCode(reminder: ReminderEntity): Int = (reminder.scheduleToken xor (reminder.scheduleToken shr 32)).toInt()

    private fun pendingIntent(reminder: ReminderEntity, flags: Int): PendingIntent? {
        val intent = Intent(context, ReminderAlertReceiver::class.java).apply {
            action = ReminderAlertReceiver.ACTION_REMINDER_ALARM
            putExtra(ReminderAlertReceiver.EXTRA_REMINDER_ID, reminder.id)
            putExtra(ReminderAlertReceiver.EXTRA_SCHEDULE_TOKEN, reminder.scheduleToken)
            // Distinct data makes the intent unique even if two reminders share an id slot.
            data = android.net.Uri.parse("friday-reminder://${reminder.id}/${reminder.scheduleToken}")
        }
        return PendingIntent.getBroadcast(context, requestCode(reminder), intent, flags)
    }

    /** True when the OS would refuse an exact alarm, so the UI can offer the settings page. */
    fun needsExactAlarmPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager?.canScheduleExactAlarms() != true

    companion object {
        private const val TAG = "FridayReminderAlarm"
    }
}
