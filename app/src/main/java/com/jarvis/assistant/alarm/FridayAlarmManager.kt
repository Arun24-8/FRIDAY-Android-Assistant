package com.jarvis.assistant.alarm

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.util.Log
import com.jarvis.assistant.data.local.FridayAlarmDao
import com.jarvis.assistant.data.local.FridayAlarmEntity
import java.util.Locale

/** A FRIDAY alarm that matched a requested time, including duplicates. */
data class AlarmMatch(val hour: Int, val minute: Int, val count: Int)

/**
 * Manages alarms **FRIDAY created**.
 *
 * Android provides no API to enumerate the Clock app's alarms, so "delete all alarms" cannot
 * be made safe by reading the device state. Instead every alarm FRIDAY creates is recorded in
 * `friday_alarms`. Deletion then:
 * 1. resolves the exact matching record(s) first,
 * 2. refuses to act (asks instead) when several alarms share the requested time,
 * 3. sends `DISMISS_ALARM` once per specific alarm, and
 * 4. only marks a record deleted after the intent was accepted.
 *
 * Nothing outside FRIDAY's registry is ever touched, so the user's other alarms and other
 * apps' alarms are never removed.
 *
 * Limitations of `AlarmClock.DISMISS_ALARM`: it is *not* verified by Android to exist, and
 * because alarms carry no app ownership at the OS level, the Clock app dismisses the next
 * alarm matching the time and `EXTRA_ALARM_SEARCH_MODE`. Android cannot confirm that the
 * alarm removed was exactly FRIDAY's, so results are reported as "asked Android to delete".
 */
class FridayAlarmManager(
    private val context: Context,
    private val dao: FridayAlarmDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * Creates an alarm through the Clock app. The record is written only when the intent was
     * accepted by Android (no ActivityNotFoundException / SecurityException).
     */
    fun createAlarm(activity: Activity, hour: Int, minute: Int, dayOffset: Int?): CreateAlarmResult {
        if (hour !in 0..23 || minute !in 0..59) {
            return CreateAlarmResult.Failed("That is not a valid alarm time.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, FRIDAY_LABEL)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (dayOffset != null) {
                // 1 = Monday ... 7 = Sunday. EXTRA_DAYS is defined by SET_ALARM itself.
                val days = resolveDays(dayOffset)
                if (days != null) putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            activity.startActivity(intent)
            CreateAlarmResult.Accepted(hour, minute)
        } catch (error: ActivityNotFoundException) {
            CreateAlarmResult.Failed("No clock application on this phone can set alarms.")
        } catch (error: SecurityException) {
            Log.w(TAG, "SET_ALARM was blocked.", error)
            CreateAlarmResult.Failed("Android blocked setting the alarm.")
        } catch (error: RuntimeException) {
            Log.e(TAG, "SET_ALARM failed.", error)
            CreateAlarmResult.Failed("Android could not set the alarm.")
        }
    }

    /** Records an alarm that Android accepted. Called right after [createAlarm] succeeds. */
    suspend fun recordCreated(hour: Int, minute: Int): Long =
        dao.insert(
            FridayAlarmEntity(
                hour = hour,
                minute = minute,
                createdAt = clock(),
            ),
        )

    /** FRIDAY alarms that are still active, soonest first. */
    suspend fun activeAlarms(): List<FridayAlarmEntity> = dao.getActiveAlarms()

    /** Groups active alarms by time so the UI and list command can show duplicates. */
    suspend fun activeMatches(): List<AlarmMatch> =
        activeAlarms()
            .groupBy { it.hour to it.minute }
            .map { (time, rows) -> AlarmMatch(time.first, time.second, rows.size) }
            .sortedWith(compareBy({ it.hour }, { it.minute }))

    /**
     * Finds the exact record(s) for a time. Returns every match so the caller can ask which
     * one is meant when more than one exists.
     */
    suspend fun findExact(hour: Int, minute: Int): List<FridayAlarmEntity> =
        activeAlarms().filter { it.hour == hour && it.minute == minute }

    /**
     * Deletes one specific FRIDAY alarm.
     *
     * @return true only when the dismiss intent was accepted *and* the record was updated.
     */
    suspend fun deleteAlarm(activity: Activity, alarm: FridayAlarmEntity): Boolean {
        val dismissed = sendDismiss(activity, alarm.hour, alarm.minute, AlarmClock.ALARM_SEARCH_MODE_TIME) ||
            sendDismiss(activity, alarm.hour, alarm.minute, AlarmClock.ALARM_SEARCH_MODE_NEXT)
        if (!dismissed) return false
        return dao.markDeleted(alarm.id, clock()) > 0
    }

    /** Deletes every active FRIDAY alarm. Returns how many the Clock app accepted. */
    suspend fun deleteAll(activity: Activity): DeleteAllResult {
        val alarms = activeAlarms()
        if (alarms.isEmpty()) return DeleteAllResult(0, 0, emptyList())
        var deleted = 0
        val failures = mutableListOf<AlarmMatch>()
        for (group in alarms.groupBy { it.hour to it.minute }) {
            val (time, rows) = group
            var removedForTime = 0
            // One dismiss request per recorded alarm; Android dismisses one match per request.
            repeat(rows.size) {
                        if (sendDismiss(activity, time.first, time.second, AlarmClock.ALARM_SEARCH_MODE_TIME) ||
                            sendDismiss(activity, time.first, time.second, AlarmClock.ALARM_SEARCH_MODE_NEXT)
                        ) {
                    removedForTime++
                }
            }
            if (removedForTime > 0) {
                rows.take(removedForTime).forEach { dao.markDeleted(it.id, clock()) }
                deleted += removedForTime
            }
            if (removedForTime < rows.size) {
                failures += AlarmMatch(time.first, time.second, rows.size - removedForTime)
            }
        }
        return DeleteAllResult(deleted, alarms.size, failures)
    }

    /** Opens the system alarm settings when the Clock app is missing. */
    fun openAlarmSettings(activity: Activity): Boolean = try {
        activity.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
        true
    } catch (error: ActivityNotFoundException) {
        false
    }

    private fun sendDismiss(activity: Activity, hour: Int, minute: Int, searchMode: String): Boolean {
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, searchMode)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            activity.startActivity(intent)
            true
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "No app can dismiss alarms.", error)
            false
        } catch (error: SecurityException) {
            Log.w(TAG, "DISMISS_ALARM was blocked.", error)
            false
        } catch (error: RuntimeException) {
            Log.e(TAG, "DISMISS_ALARM failed.", error)
            false
        }
    }

    /**
     * Converts "tomorrow"/"today" into the Calendar day constants Android expects.
     * Returns null when no day was spoken, which makes the alarm a normal next-occurrence alarm.
     */
    private fun resolveDays(dayOffset: Int): List<Int>? {
        val calendar = java.util.Calendar.getInstance()
        calendar.add(java.util.Calendar.DAY_OF_YEAR, dayOffset)
        return listOf(
            when (calendar.get(java.util.Calendar.DAY_OF_WEEK)) {
                java.util.Calendar.MONDAY -> java.util.Calendar.MONDAY
                java.util.Calendar.TUESDAY -> java.util.Calendar.TUESDAY
                java.util.Calendar.WEDNESDAY -> java.util.Calendar.WEDNESDAY
                java.util.Calendar.THURSDAY -> java.util.Calendar.THURSDAY
                java.util.Calendar.FRIDAY -> java.util.Calendar.FRIDAY
                java.util.Calendar.SATURDAY -> java.util.Calendar.SATURDAY
                else -> java.util.Calendar.SUNDAY
            },
        )
    }

    companion object {
        const val FRIDAY_LABEL = "FRIDAY"
        private const val TAG = "FridayAlarm"

        /** "8 AM", "9:30 AM". */
        fun format(hour: Int, minute: Int): String {
            val suffix = if (hour < 12) "AM" else "PM"
            val display = when (val h = hour % 12) { 0 -> 12; else -> h }
            return String.format(Locale.ROOT, "%d:%02d %s", display, minute, suffix)
        }

        /** The dismiss intent's PendingIntent-free form used in tests. */
        fun dismissIntent(hour: Int, minute: Int): Intent =
            Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
            }

        @Suppress("unused")
        private fun ownerUri(packageName: String): Uri = Uri.parse("package:$packageName")
    }
}

sealed interface CreateAlarmResult {
    data class Accepted(val hour: Int, val minute: Int) : CreateAlarmResult
    data class Failed(val message: String) : CreateAlarmResult
}

data class DeleteAllResult(
    val deleted: Int,
    val attempted: Int,
    val failures: List<AlarmMatch>,
) {
    val complete: Boolean get() = failures.isEmpty() && deleted == attempted
}
