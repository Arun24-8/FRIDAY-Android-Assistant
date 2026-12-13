package com.jarvis.assistant.voice

import com.jarvis.assistant.command.AssistantCommand

/**
 * Which commands must wait for FRIDAY's own screen before they run.
 *
 * Wake-word commands arrive while the app is closed or the phone is locked. Anything that
 * starts another Activity (an app, the dialer, the Clock app), touches contact data, deletes
 * device alarms, or changes a system setting would either be blocked by Android or act on a
 * locked device, so it is queued, encrypted, and resumed only after the user unlocks and
 * FRIDAY is foregrounded. Read-only answers and reminders stored by FRIDAY itself are safe to
 * complete immediately.
 */
object ForegroundCommandPolicy {
    fun requiresForeground(command: AssistantCommand): Boolean = when (command) {
        // Reminders are FRIDAY's own data: stored locally and armed with AlarmManager, with no
        // other app involved and no device state changed. Safe to complete immediately, so a
        // reminder can be set from a locked screen without unlocking first.
        is AssistantCommand.SetReminder,
            is AssistantCommand.SetReminderAt,
            is AssistantCommand.CancelReminder,
            is AssistantCommand.CancelReminderByTitle,
            AssistantCommand.ListReminders -> false

        // Alarms live in the Clock app. Creating or deleting one launches a Clock intent, and
        // deleting FRIDAY alarms is destructive and must be confirmed on screen, so these
        // always run in the foreground (and therefore only on an unlocked device).
        is AssistantCommand.SetAlarm,
            is AssistantCommand.CancelFridayAlarm,
            AssistantCommand.DeleteAllFridayAlarms -> true

        // Listing FRIDAY alarms only reads FRIDAY's own registry.
        AssistantCommand.ListFridayAlarms -> false

        is AssistantCommand.SetTimer,
            is AssistantCommand.OpenApp,
            is AssistantCommand.OpenAppThen,
            is AssistantCommand.CallContact,
            is AssistantCommand.CallNumber,
            is AssistantCommand.MessageContact,
            is AssistantCommand.Wifi,
            is AssistantCommand.Bluetooth,
            is AssistantCommand.Flashlight,
            is AssistantCommand.Volume,
            is AssistantCommand.VolumeAdjust,
            AssistantCommand.Mute,
            AssistantCommand.Unmute,
            AssistantCommand.ListApps,
            is AssistantCommand.OpenSettings -> true

        AssistantCommand.Battery,
            AssistantCommand.TellTime,
            AssistantCommand.TellDate,
            is AssistantCommand.WebSearch,
            AssistantCommand.Cancel -> false
    }
}
