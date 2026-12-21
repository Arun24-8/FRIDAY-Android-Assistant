package com.jarvis.assistant.voice

import android.content.Context
import com.jarvis.assistant.command.AssistantCommand

/**
 * Decides whether a command needs the enrolled speaker's voice.
 *
 * This is intentionally a *small* gate with one job: stop someone else's "set a reminder",
 * "set an alarm" or "call X" from being acted on when the owner has enrolled their voice. It is
 * not authentication and never unlocks anything.
 *
 * What it protects, and why:
 * - [SENSITIVE] commands change the device, contact another person, or create personal data
 *   (alarms, reminders, calls, messages, app opening). A false accept here is the expensive
 *   mistake, so these fail closed when a profile exists and the user enabled the check.
 * - Everything else (time, battery, conversation history) stays available so a false reject
 *   does not make the assistant feel broken.
 *
 * The check never blocks the wake word itself: detection always runs and the result is applied
 * only when the recognized command is executed, so a rejected speaker cannot make FRIDAY deaf.
 *
 * The connection to [SpeakerVerifier] is the honest part: the check only applies when a profile
 * is enrolled **and** the user enabled it. With no profile, FRIDAY behaves exactly as before and
 * the Settings screen says so.
 */
object SpeakerGate {

    /** Commands that must not run unless the enrolled speaker is speaking. */
    val SENSITIVE: Set<String> = setOf(
        "SetAlarm", "CancelFridayAlarm", "DeleteAllFridayAlarms",
        "SetReminder", "SetReminderAt", "CancelReminder", "CancelReminderByTitle",
        "CallContact", "CallNumber", "MessageContact",
        "SetTimer", "OpenApp", "OpenAppThen", "OpenSettings", "Wifi", "Bluetooth",
    )

    fun isSensitive(command: AssistantCommand): Boolean =
        SENSITIVE.contains(command::class.simpleName ?: "")

    /**
     * Whether the current turn must be verified before [command] runs.
     *
     * @return false when the owner never enrolled or turned the check off, in which case FRIDAY
     *   behaves as it did before this feature existed.
     */
    fun requiresVerification(context: Context, command: AssistantCommand): Boolean =
        SpeakerVerifier.isEnabled(context) && isSensitive(command)

    /**
     * The message spoken when the speaker check fails. It says what happened and what to do,
     * without revealing the profile or the score.
     */
    const val REJECTION_MESSAGE =
        "I didn't recognise that voice, so I didn't run that action. Enrol your voice in FRIDAY Settings, or repeat the request."

    /**
     * Spoken when the owner check is on but this activation path had no audio to compare
     * with the enrolled profile (for example the floating shortcut, where Android's speech
     * recognizer, not FRIDAY, holds the microphone). Uncertain is never treated as a match.
     */
    const val UNVERIFIED_MESSAGE =
        "The voice owner check is on, and I couldn't verify this voice from the shortcut. " +
            "Say Friday with the wake word, or turn the owner check off in FRIDAY Settings."
}
