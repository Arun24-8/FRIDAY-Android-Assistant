package com.jarvis.assistant.command

import com.jarvis.assistant.model.ConversationType

sealed interface AssistantCommand {
    /** [dayOffset] is 0 for today, 1 for tomorrow, or null when no day was spoken. */
    data class SetAlarm(val hour: Int, val minute: Int, val dayOffset: Int? = null) : AssistantCommand
    data class SetTimer(val seconds: Int) : AssistantCommand
    data class OpenApp(val name: String) : AssistantCommand
    /** Opens an app, then runs a follow-up action ("open whatsapp and send ..."). */
    data class OpenAppThen(val name: String, val then: AssistantCommand) : AssistantCommand
    /** Open the dialer/phone app with a number pre-filled (the user places the call). */
    data class CallContact(val name: String) : AssistantCommand
    /** Place a call directly with CALL_PHONE; requires the runtime permission. */
    data class CallNumber(val number: String) : AssistantCommand
    /** Open the SMS composer pre-filled for a contact; the user presses send. */
    data class MessageContact(val name: String, val body: String) : AssistantCommand

    data class Wifi(val enable: Boolean) : AssistantCommand
    data class Bluetooth(val enable: Boolean) : AssistantCommand
    data class Flashlight(val enable: Boolean) : AssistantCommand
    data class Volume(val percent: Int) : AssistantCommand
    data class VolumeAdjust(val up: Boolean) : AssistantCommand
    data object Mute : AssistantCommand
    data object Unmute : AssistantCommand
    data object Battery : AssistantCommand
    data object TellTime : AssistantCommand
    data object TellDate : AssistantCommand
    data object ListApps : AssistantCommand
    data class OpenSettings(val page: String) : AssistantCommand
    data class WebSearch(val query: String) : AssistantCommand

    /** Absolute reminder: [scheduledAt] is already resolved by the parser. */
    data class SetReminderAt(
        val title: String,
        val scheduledAt: Long,
        val whenText: String,
    ) : AssistantCommand

    /** Relative reminder, kept for "in ten minutes"; resolved at execution time. */
    data class SetReminder(val title: String, val delayMillis: Long) : AssistantCommand
    data class CancelReminder(val reminderId: Long) : AssistantCommand
    data class CancelReminderByTitle(val title: String) : AssistantCommand
    data object ListReminders : AssistantCommand

    /** Lists only alarms FRIDAY created, read from its own registry. */
    data object ListFridayAlarms : AssistantCommand
    data class CancelFridayAlarm(val hour: Int, val minute: Int) : AssistantCommand
    /** Deletes every alarm FRIDAY created; always confirmed first. */
    data object DeleteAllFridayAlarms : AssistantCommand

    data object Cancel : AssistantCommand
}

sealed interface CommandParseResult {
    data class Action(val command: AssistantCommand) : CommandParseResult
    data class Clarification(val message: String) : CommandParseResult
    data object Conversation : CommandParseResult
}

data class PendingCommand(
    val id: Long,
    val command: AssistantCommand,
    val conversationType: ConversationType,
)
