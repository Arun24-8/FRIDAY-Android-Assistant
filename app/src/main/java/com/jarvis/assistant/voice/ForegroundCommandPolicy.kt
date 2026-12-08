package com.jarvis.assistant.voice

import com.jarvis.assistant.command.AssistantCommand

object ForegroundCommandPolicy {
    fun requiresForeground(command: AssistantCommand): Boolean = when (command) {
        is AssistantCommand.SetAlarm,
        is AssistantCommand.SetTimer,
        is AssistantCommand.OpenApp,
        is AssistantCommand.OpenAppThen,
        is AssistantCommand.CallContact,
        is AssistantCommand.CallNumber,
        is AssistantCommand.MessageContact,
        is AssistantCommand.SetReminder,
        is AssistantCommand.CancelReminder,
        AssistantCommand.ListReminders,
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
