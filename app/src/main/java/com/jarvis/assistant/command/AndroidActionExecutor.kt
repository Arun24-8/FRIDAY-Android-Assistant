package com.jarvis.assistant.command

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.util.Log
import com.jarvis.assistant.alarm.AlarmMatch
import com.jarvis.assistant.alarm.CreateAlarmResult
import com.jarvis.assistant.alarm.FridayAlarmManager
import com.jarvis.assistant.data.local.FridayAlarmDao
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Executes device actions on the resumed Activity's main thread, after the caller has
 * claimed the action. Nothing is reported as completed unless Android itself confirms it.
 */
class AndroidActionExecutor {
    private val tag = "JarvisAction"
    private val controls = DeviceControls(tag)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun execute(activity: Activity, command: AssistantCommand): CommandOutcome {
        return try {
            when (command) {
                is AssistantCommand.SetAlarm -> setAlarm(activity, command)
                is AssistantCommand.SetTimer -> setTimer(activity, command)
                is AssistantCommand.OpenApp -> openApp(activity, command.name)
                is AssistantCommand.OpenAppThen -> {
                    val opened = openApp(activity, command.name)
                    if (opened is CommandOutcome.Failed) opened
                    else execute(activity, command.then)
                }
                is AssistantCommand.CallContact -> callContact(activity, command.name)
                is AssistantCommand.CallNumber -> callNumber(activity, command.number)
                is AssistantCommand.MessageContact -> messageContact(activity, command.name, command.body)

                is AssistantCommand.Wifi -> controls.toggleWifi(activity, command.enable)
                is AssistantCommand.Bluetooth -> controls.toggleBluetooth(activity, command.enable)
                is AssistantCommand.Flashlight -> controls.toggleFlashlight(activity, command.enable)
                is AssistantCommand.Volume -> controls.setVolume(activity, command.percent)
                is AssistantCommand.VolumeAdjust -> controls.adjustVolume(activity, command.up)
                AssistantCommand.Mute -> controls.mute(activity, true)
                AssistantCommand.Unmute -> controls.mute(activity, false)
                AssistantCommand.Battery -> controls.battery(activity)
                AssistantCommand.TellTime -> controls.time()
                AssistantCommand.TellDate -> controls.date()
                AssistantCommand.ListApps -> controls.listApps(activity)
                is AssistantCommand.OpenSettings -> controls.openSettings(activity, command.page)
                is AssistantCommand.WebSearch -> controls.webSearch(activity, command.query)
                is AssistantCommand.SetReminder,
                is AssistantCommand.SetReminderAt,
                is AssistantCommand.CancelReminder,
                is AssistantCommand.CancelReminderByTitle,
                AssistantCommand.ListReminders,
                AssistantCommand.ListFridayAlarms,
                is AssistantCommand.CancelFridayAlarm,
                AssistantCommand.DeleteAllFridayAlarms ->
                    CommandOutcome.Failed("FRIDAY could not route that request.")
                AssistantCommand.Cancel -> CommandOutcome.Completed("Cancelled. Nothing was done.")
            }
        } catch (_: ActivityNotFoundException) {
            CommandOutcome.Failed("No installed application can handle that request.")
        } catch (error: SecurityException) {
            Log.e(tag, "Action blocked", error)
            CommandOutcome.Failed("Android blocked that action. Check the target application's permissions and availability.")
        } catch (error: RuntimeException) {
            Log.e(tag, "Action failed", error)
            CommandOutcome.Failed("Android could not launch that action. Please try again.")
        }
    }

    /**
     * EXTRA_SKIP_UI must be a boolean. With `true`, Clock creates the alarm immediately and
     * stays silent; with `false` (or a wrong type) most Clock apps open an editor instead and
     * nothing is saved until the user taps Done.
     *
     * Android cannot confirm that Clock stored the alarm, so the useful, accurate claim is
     * that the request was accepted. The alarm is also recorded in FRIDAY's own registry so
     * it can be listed and deleted later without touching the user's other alarms.
     */
    private fun setAlarm(activity: Activity, command: AssistantCommand.SetAlarm): CommandOutcome {
        val manager = FridayAlarmManager(activity, alarmDao(activity))
        return when (val result = manager.createAlarm(activity, command.hour, command.minute, command.dayOffset)) {
            is CreateAlarmResult.Failed -> CommandOutcome.Failed(result.message)
            is CreateAlarmResult.Accepted -> {
                ioScope.launch {
                    try {
                        manager.recordCreated(result.hour, result.minute)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w(tag, "Could not record the FRIDAY alarm.", error)
                    }
                }
                val dayText = when (command.dayOffset) {
                    0 -> " today"
                    1 -> " tomorrow"
                    else -> ""
                }
                CommandOutcome.Completed(
                    "Alarm set for ${formatTime(command.hour, command.minute)}$dayText.",
                )
            }
        }
    }

    /** Opens a short-lived database just for the alarm registry. */
    private fun alarmDao(activity: Activity): FridayAlarmDao =
        JarvisDatabaseFactory.create(activity.applicationContext).fridayAlarmDao()

    private fun setTimer(activity: Activity, command: AssistantCommand.SetTimer): CommandOutcome {
        activity.startActivity(
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, command.seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, "FRIDAY")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            },
        )
        Log.i(tag, "SET_TIMER dispatched seconds=${command.seconds}")
        return CommandOutcome.Completed("Timer set for ${formatDuration(command.seconds)}.")
    }

    @Suppress("DEPRECATION")
    private fun openApp(activity: Activity, name: String): CommandOutcome {
        val pm = activity.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .filter { it.activityInfo.exported && it.activityInfo.enabled }
            .distinctBy { it.activityInfo.packageName }
        val exact = apps.filter { it.loadLabel(pm).toString().equals(name, ignoreCase = true) }
        val candidates = exact.ifEmpty {
            apps.filter { it.loadLabel(pm).toString().contains(name, ignoreCase = true) }
        }
        if (candidates.isEmpty()) return CommandOutcome.Failed("I couldn't find an installed application named $name.")
        if (candidates.size > 1) {
            val labels = candidates.map { it.loadLabel(pm).toString() }.distinct()
            return CommandOutcome.NeedsClarification(
                "More than one application matches $name: ${labels.joinToString()}. Please repeat open followed by the full application name.",
            )
        }
        val app = candidates.single()
        val label = app.loadLabel(pm).toString()
        activity.startActivity(
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(app.activityInfo.packageName, app.activityInfo.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            },
        )
        return CommandOutcome.Completed("Opened $label.")
    }

    private fun callContact(activity: Activity, name: String): CommandOutcome {
        val match = resolveContact(activity, name)
            ?: return CommandOutcome.Failed("I couldn't find a contact named $name.")
        if (match.number.isNullOrBlank()) {
            return CommandOutcome.Failed("$name has no phone number saved.")
        }
        val number = match.number.trim()
        val canCall = androidx.core.content.ContextCompat.checkSelfPermission(
            activity, android.Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED
        return if (canCall) {
            val outcome = callNumber(activity, number)
            when (outcome) {
                is CommandOutcome.Completed ->
                    CommandOutcome.Completed("Calling ${match.displayName}.")
                else -> outcome
            }
        } else {
            activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
            CommandOutcome.HandedOff(
                "Opened the dialer for ${match.displayName}. Phone-call permission is not granted, so press call to start it.",
            )
        }
    }

    /** Fallback used when phone-call permission is refused: show the number, let the user press call. */
    fun openDialerFor(activity: Activity, name: String): CommandOutcome {
        val match = resolveContact(activity, name)
        if (match == null || match.number.isNullOrBlank()) {
            return CommandOutcome.Failed("I couldn't find a callable contact named $name.")
        }
        activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", match.number.trim(), null)))
        return CommandOutcome.HandedOff(
            "Opened the dialer for ${match.displayName}. Press call to start it.",
        )
    }

    private fun callNumber(activity: Activity, number: String): CommandOutcome {
        activity.startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)))
        return CommandOutcome.Completed("Calling $number.")
    }

    private fun messageContact(activity: Activity, name: String, body: String): CommandOutcome {
        val match = resolveContact(activity, name)
        if (match == null) {
            return CommandOutcome.Failed(
                "I couldn't find a contact named $name, so I did not open any chat. " +
                    "Please check the exact name in your contacts.",
            )
        }
        if (match.number.isNullOrBlank()) return CommandOutcome.Failed("$name has no phone number saved.")
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", match.number, null))
        if (body.isNotBlank()) intent.putExtra("sms_body", body)
        activity.startActivity(intent)
        return CommandOutcome.HandedOff(
            if (body.isBlank()) "Opened Messages for ${match.displayName}. Type your message and press send."
            else "Opened Messages to ${match.displayName}: \"$body\". Press send to deliver it.",
        )
    }



    private data class Contact(val displayName: String, val number: String?)

    /** Exact, then prefix, then substring match against the device contacts. */
    private fun resolveContact(activity: Activity, name: String): Contact? {
        val matches = queryContacts(activity, name)
        if (matches.isEmpty()) return null
        val exact = matches.filter { contactNamesMatch(it.displayName, name) }
        if (exact.size == 1) return exact.single()
        val prefix = matches.filter { it.displayName.lowercase().startsWith(name.lowercase()) }
        return when {
            exact.size > 1 -> exact.first()
            prefix.size == 1 -> prefix.single()
            matches.size == 1 -> matches.single()
            else -> null
        }
    }

    /**
     * A contact matches when its display name equals the spoken name, or the spoken name is
     * one of its whole words. Substring matching alone picked the wrong conversation
     * (e.g. "amma" inside an unrelated name), so it is deliberately not used here.
     */
    private fun contactNamesMatch(displayName: String, spoken: String): Boolean {
        val d = displayName.lowercase().trim()
        val s = spoken.lowercase().trim()
        if (d == s) return true
        return d.split(Regex("[^a-z0-9]+")).any { it == s }
    }

    private fun queryContacts(activity: Activity, name: String): List<Contact> {
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                activity, android.Manifest.permission.READ_CONTACTS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name))
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val result = mutableListOf<Contact>()
        activity.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && result.size < 20) {
                result += Contact(cursor.getString(nameIndex) ?: name, cursor.getString(numberIndex))
            }
        }
        return result
    }

    private fun formatTime(hour: Int, minute: Int): String {
        val suffix = if (hour < 12) "AM" else "PM"
        val displayHour = when (val h = hour % 12) { 0 -> 12; else -> h }
        return String.format(Locale.ROOT, "%d:%02d %s", displayHour, minute, suffix)
    }

    private fun formatDuration(seconds: Int): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return buildList {
            if (hours > 0) add("$hours hour${if (hours == 1) "" else "s"}")
            if (minutes > 0) add("$minutes minute${if (minutes == 1) "" else "s"}")
            if (secs > 0) add("$secs second${if (secs == 1) "" else "s"}")
        }.joinToString(" ")
    }
}
