package com.jarvis.assistant.command

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.jarvis.assistant.data.repository.LocalResponseProvider

/**
 * Routes every action through one place so that "never claim success" holds everywhere.
 * Commands that Android requires a permission for either run directly (if granted)
 * or raise a request; nothing is reported as done without a confirmed result.
 */
class CommandProcessor(private val responseProvider: LocalResponseProvider) {
    private val parser = CommandParser()

    fun parse(text: String): CommandParseResult = parser.parse(text)

    fun conversationalResponse(text: String): String = responseProvider.respondTo(text)

    fun knownConversationalResponse(text: String): String? = responseProvider.respondToKnown(text)

    /** Describes an action and the permission it needs. Returned before execution so the
     * Activity can request missing permissions, then execute the same command. */
    fun permissionFor(command: AssistantCommand): String? = when (command) {
        is AssistantCommand.CallNumber -> Manifest.permission.CALL_PHONE

        is AssistantCommand.CallContact -> Manifest.permission.READ_CONTACTS
        is AssistantCommand.MessageContact -> Manifest.permission.READ_CONTACTS
        else -> null
    }

    /**
     * "Call Amma" first places the call directly (needs CALL_PHONE). If the user refuses the
     * phone permission, the executor falls back to opening the dialer pre-filled so the
     * action is still useful.
     */
    fun secondPermissionFor(command: AssistantCommand): String? = when (command) {
        is AssistantCommand.CallContact -> Manifest.permission.CALL_PHONE
        else -> null
    }

    /** Actions that must be confirmed before they touch another person's device. */
    fun needsConfirmation(command: AssistantCommand): Boolean = when (command) {
        is AssistantCommand.MessageContact -> true
        // Deleting every alarm FRIDAY created is destructive and must be confirmed.
        AssistantCommand.DeleteAllFridayAlarms -> true
        // Deleting one FRIDAY alarm is confirmed too: the Clock app matches by time only, so
        // the user should agree to the exact alarm before it is dismissed.
        is AssistantCommand.CancelFridayAlarm -> true
        // Never let a phone-level operation delete alarms FRIDAY did not create.
        else -> false
    }

    fun confirmationPrompt(command: AssistantCommand): String = when (command) {
        is AssistantCommand.MessageContact ->
            if (command.body.isBlank()) "Open Messages for ${command.name}?"
            else "Open Messages to ${command.name} saying \"${command.body}\"?"
        AssistantCommand.DeleteAllFridayAlarms ->
            "Delete all alarms FRIDAY created? Alarms you or other apps created are not touched."
        is AssistantCommand.CancelFridayAlarm ->
            "Ask Android to delete your ${formatAlarmTime(command.hour, command.minute)} FRIDAY alarm?"
        else -> "Continue?"
    }

    private fun formatAlarmTime(hour: Int, minute: Int): String {
        val suffix = if (hour < 12) "AM" else "PM"
        val display = when (val h = hour % 12) { 0 -> 12; else -> h }
        return java.lang.String.format(java.util.Locale.ROOT, "%d:%02d %s", display, minute, suffix)
    }

    fun hasPermission(activity: ComponentActivity, command: AssistantCommand): Boolean =
        hasPermission(activity, command, permissionFor(command))

    fun hasPermission(activity: ComponentActivity, command: AssistantCommand, permission: String?): Boolean {
        if (permission == null) return true
        return ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun missingPermissionMessage(command: AssistantCommand): String = when (command) {
        is AssistantCommand.CallNumber ->
            "Call permission was denied, so I did not place the call. You can allow Phone access in app settings."

        is AssistantCommand.CallContact ->
            "Contacts permission was denied, so I could not look up that contact."
        is AssistantCommand.MessageContact ->
            "Contacts permission was denied, so I could not look up that contact."
        else -> "A required permission was denied."
    }

    fun execute(activity: ComponentActivity, command: AssistantCommand): CommandOutcome =
        AndroidActionExecutor().execute(activity, command)

    /** Turns a URI such as tel:+1... into a dial/send intent target. */
    fun callUri(number: String): Uri = "tel:${Uri.encode(number)}".toUri()

    fun smsUri(number: String): Uri = "smsto:${Uri.encode(number)}".toUri()
}
