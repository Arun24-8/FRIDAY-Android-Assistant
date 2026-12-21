package com.jarvis.assistant.command

import android.content.Context
import android.util.Log
import com.jarvis.assistant.alarm.FridayAlarmManager
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.data.repository.AssistantPreferences
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.reminder.ReminderManager
import com.jarvis.assistant.reminder.ReminderWriteResult
import com.jarvis.assistant.search.DuckDuckGoSearchClient
import com.jarvis.assistant.search.WebSearchAnswerComposer
import com.jarvis.assistant.voice.ForegroundCommandPolicy
import com.jarvis.assistant.voice.SpeakerGate
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A finished assistant turn: what is stored in history and what is spoken. */
data class AssistantReply(
    val text: String,
    val spoken: String = text,
    /** True when the answer needs the user's screen to continue (e.g. an alarm intent). */
    val needsForeground: Boolean = false,
    /** The command that needs the screen, when [needsForeground] is true. */
    val deferred: AssistantCommand? = null,
)

/**
 * The single command pipeline.
 *
 * Both activation paths - background wake word and the floating shortcut - call
 * [AssistantCommandRunner.run]. It uses the same [CommandParser], the same [ReminderManager],
 * the same FRIDAY alarm registry and the same web-search client as the in-app Tap & Speak flow,
 * so a command cannot behave differently depending on how it was spoken.
 *
 * What it deliberately does *not* do: launch other apps, dial, or change system settings. Those
 * need an Activity and the user's unlocked screen, so they are reported as
 * [AssistantReply.needsForeground] and handled by the caller (see [ForegroundCommandPolicy]),
 * exactly as the wake-word path already did.
 */
class AssistantCommandRunner(context: Context) {

    private val appContext = context.applicationContext
    private val parser = CommandParser()
    private val database by lazy { JarvisDatabaseFactory.create(appContext) }
    private val repository by lazy { ConversationRepository(database.conversationDao()) }
    private val reminderManager by lazy {
        ReminderManager.create(appContext, database.reminderDao())
    }
    private val alarmManager by lazy {
        FridayAlarmManager(appContext, database.fridayAlarmDao())
    }
    private val webSearch = DuckDuckGoSearchClient()
    private val responses = LocalResponseProvider()

    /**
     * Parses and executes [text], storing both sides of the conversation.
     *
     * @param type which history the turn belongs to; the floating shortcut records as
     *   [ConversationType.WAKE_WORD] so the user keeps one history for "I did not open the app".
     * @param onProgress optional status text, e.g. "Searching…", for the orb and notification.
     */
    suspend fun run(
        text: String,
        type: ConversationType = ConversationType.WAKE_WORD,
        onProgress: (String) -> Unit = {},
        /**
         * Outcome of the local speaker check for this turn when the user enabled the owner
         * check: true = verified, false = rejected, null = not checked / no profile.
         */
        speakerVerified: Boolean? = null,
    ): AssistantReply {
        val spoken = text.trim()
        if (spoken.isEmpty()) return AssistantReply("I didn't catch that.")
        addMessage(spoken, MessageSender.USER, type)

        val parsed = try {
            parser.parse(spoken)
        } catch (error: Exception) {
            Log.e(TAG, "Command parsing failed.", error)
            return AssistantReply("I couldn't understand that command. Please try again.")
        }

        val reply = when (parsed) {
            is CommandParseResult.Clarification -> AssistantReply(parsed.message)
            CommandParseResult.Conversation -> conversational(spoken, type, onProgress)
            is CommandParseResult.Action -> {
                if (SpeakerGate.requiresVerification(appContext, parsed.command) && speakerVerified != true) {
                    // The owner check is on and this turn could not be positively verified
                    // (mismatch or no audio available, e.g. the shortcut path where Android's
                    // SpeechRecognizer owns the microphone): nothing is run and the refusal is
                    // stated plainly. An uncertain match is never treated as a match.
                    AssistantReply(
                        if (speakerVerified == false) SpeakerGate.REJECTION_MESSAGE
                        else SpeakerGate.UNVERIFIED_MESSAGE,
                    )
                } else {
                    action(parsed.command, type, onProgress)
                }
            }
        }
        addMessage(reply.text, MessageSender.ASSISTANT, type)
        return reply
    }

    private suspend fun conversational(
        text: String,
        @Suppress("UNUSED_PARAMETER") type: ConversationType,
        onProgress: (String) -> Unit,
    ): AssistantReply {
        responses.respondToKnown(text)?.let { return AssistantReply(it) }
        if (!AssistantPreferences.isWebSearchEnabled(appContext)) {
            return AssistantReply(responses.respondTo(text))
        }
        onProgress("Searching public web results")
        return search(text)
    }

    private suspend fun search(query: String): AssistantReply = try {
        val answer = withContext(Dispatchers.IO) { webSearch.search(query) }
        val composed = WebSearchAnswerComposer.compose(answer)
        if (composed == null) {
            AssistantReply("I couldn't find useful web results for that question. Try rephrasing it.")
        } else {
            AssistantReply(composed.conversationText(), composed.spokenSummary)
        }
    } catch (error: IOException) {
        AssistantReply("I couldn't reach the free web-search service. Check your connection and try again.")
    } catch (error: IllegalArgumentException) {
        AssistantReply(error.message ?: "Please try a shorter web-search question.")
    }

    private suspend fun action(
        command: AssistantCommand,
        type: ConversationType,
        onProgress: (String) -> Unit,
    ): AssistantReply {
        // Anything that needs the user's unlocked screen is reported, never half-performed.
        if (ForegroundCommandPolicy.requiresForeground(command)) {
            return AssistantReply(
                text = foregroundMessage(command),
                needsForeground = true,
                deferred = command,
            )
        }
        return when (command) {
            is AssistantCommand.WebSearch -> {
                if (!AssistantPreferences.isWebSearchEnabled(appContext)) {
                    AssistantReply("Web search is off. You can turn it on in FRIDAY Settings.")
                } else {
                    onProgress("Searching public web results")
                    search(command.query)
                }
            }
            is AssistantCommand.SetReminderAt -> reminder(
                reminderManager.createAt(command.title, command.scheduledAt),
            )
            is AssistantCommand.SetReminder -> reminder(
                reminderManager.createAt(
                    command.title,
                    System.currentTimeMillis() + command.delayMillis,
                ),
            )
            is AssistantCommand.CancelReminder -> {
                val cancelled = withContext(Dispatchers.IO) {
                    reminderManager.cancel(command.reminderId)
                }
                AssistantReply(
                    if (cancelled) {
                        "Cancelled reminder #${command.reminderId}."
                    } else {
                        "There is no pending reminder #${command.reminderId}."
                    },
                )
            }
            is AssistantCommand.CancelReminderByTitle -> reminder(
                reminderManager.cancelByTitle(command.title),
            )
            AssistantCommand.ListReminders -> {
                val pending = withContext(Dispatchers.IO) { reminderManager.pendingReminders() }
                AssistantReply(
                    if (pending.isEmpty()) {
                        "There are no upcoming FRIDAY reminders."
                    } else {
                        "You have ${pending.size} upcoming reminder${if (pending.size == 1) "" else "s"}: " +
                            pending.joinToString("; ") {
                                "${it.title} at ${ReminderManager.speakTime(it.scheduledAt)}"
                            } + "."
                    },
                )
            }
            AssistantCommand.ListFridayAlarms -> {
                val matches = withContext(Dispatchers.IO) { alarmManager.activeMatches() }
                AssistantReply(
                    if (matches.isEmpty()) {
                        "You have no FRIDAY alarms set."
                    } else {
                        "You have ${matches.size} FRIDAY alarm${if (matches.size == 1) "" else "s"}: " +
                            matches.joinToString("; ") { match ->
                                val label = FridayAlarmManager.format(match.hour, match.minute)
                                if (match.count > 1) "$label (${match.count} alarms)" else label
                            } + "."
                    },
                )
            }
            AssistantCommand.Battery -> AssistantReply(battery())
            AssistantCommand.TellTime -> AssistantReply(
                "It is " + java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
                    .format(java.util.Date()) + ".",
            )
            AssistantCommand.TellDate -> AssistantReply(
                "Today is " + java.text.SimpleDateFormat(
                    "EEEE, d MMMM yyyy",
                    java.util.Locale.getDefault(),
                ).format(java.util.Date()) + ".",
            )
            AssistantCommand.Cancel -> AssistantReply("Cancelled.")
            else -> AssistantReply(foregroundMessage(command), needsForeground = true, deferred = command)
        }
    }

    /**
     * Speaks the reminder result exactly as [ReminderManager] reported it. A
     * [ReminderWriteResult.Success] only exists once the row is stored *and* the OS alarm is
     * armed, so this message cannot claim something that did not happen.
     */
    private fun reminder(result: ReminderWriteResult): AssistantReply = when (result) {
        is ReminderWriteResult.Success -> AssistantReply(result.message)
        is ReminderWriteResult.Duplicate -> AssistantReply(result.message)
        is ReminderWriteResult.Failed -> AssistantReply(result.message)
    }

    /**
     * Explains a screen-only action honestly. The wording never claims the action happened.
     */
    private fun foregroundMessage(command: AssistantCommand): String = when (command) {
        is AssistantCommand.SetAlarm ->
            "I can set that alarm, but Android needs your unlocked screen. Tap the FRIDAY shortcut again on the open FRIDAY screen."
        is AssistantCommand.CancelFridayAlarm, AssistantCommand.DeleteAllFridayAlarms ->
            "Deleting alarms needs your confirmation on the FRIDAY screen."
        is AssistantCommand.OpenApp ->
            "Opening ${command.name} needs the FRIDAY screen."
        is AssistantCommand.OpenAppThen ->
            "Opening ${command.name} needs the FRIDAY screen."
        is AssistantCommand.CallContact ->
            "Calling ${command.name} needs the FRIDAY screen and phone permission."
        is AssistantCommand.CallNumber ->
            "Placing the call needs the FRIDAY screen and phone permission."
        is AssistantCommand.MessageContact ->
            "Messaging ${command.name} needs the FRIDAY screen."
        is AssistantCommand.Wifi -> "Android does not allow an app to switch Wi-Fi from the background."
        is AssistantCommand.Bluetooth -> "Android does not allow an app to switch Bluetooth from the background."
        else -> "That action needs the FRIDAY screen. Open FRIDAY and ask again."
    }

    private fun battery(): String {
        val manager = appContext.getSystemService(android.os.BatteryManager::class.java)
        val level = manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level !in 0..100) return "I couldn't read the battery level."
        val status = appContext.registerReceiver(
            null,
            android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
        )?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
        return "Battery is at $level percent${if (charging) " and charging" else ""}."
    }

    private suspend fun addMessage(text: String, sender: MessageSender, type: ConversationType) {
        try {
            repository.addMessage(text, sender, type)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // History is a convenience; a failed write must not lose the spoken answer.
            Log.w(TAG, "Could not store a conversation message.", error)
        }
    }

    /**
     * Records a turn that was spoken by the in-app recognizer so both activation paths share
     * one history, without re-running the command.
     */
    suspend fun recordAssistantReply(text: String, type: ConversationType) {
        addMessage(text, MessageSender.ASSISTANT, type)
    }

    companion object {
        private const val TAG = "FridayCommandRunner"

        /**
         * Whether the speaker check applies to this command. Reads nothing; the decision lives in
         * [SpeakerGate] so the Activity and the shortcut cannot disagree.
         */
        fun isSensitive(command: AssistantCommand): Boolean = SpeakerGate.isSensitive(command)
    }
}
