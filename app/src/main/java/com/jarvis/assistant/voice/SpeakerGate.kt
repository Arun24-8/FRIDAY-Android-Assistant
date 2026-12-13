package com.jarvis.assistant.voice

import android.content.Context
import com.jarvis.assistant.command.AssistantCommand

/**
 * Decides whether a command needs the enrolled speaker's voice.
 *
 * This is intentionally a *small* gate with one job: stop someone else's "set an alarm" from
 * being acted on when the owner has enrolled their voice. It is not authentication and never
 * unlocks anything.
 *
 * What it protects, and why:
 * - [SENSITIVE] commands change the device or another person's phone (alarms, calls, messages,
 *   deletion). A false accept here is the expensive mistake, so these fail closed.
 * - Everything else (time, battery, reminders FRIDAY stores itself) stays available so a false
 *   reject does not make the assistant feel broken.
 */
object SpeakerGate {

    /** Commands that must not run unless the enrolled speaker is speaking. */
    val SENSITIVE: Set<String> = setOf(
        "SetAlarm", "CancelFridayAlarm", "DeleteAllFridayAlarms",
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
}
