package com.jarvis.assistant.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.command.AssistantCommand
import com.jarvis.assistant.command.CommandOutcome
import com.jarvis.assistant.command.CommandParseResult
import com.jarvis.assistant.command.CommandProcessor
import com.jarvis.assistant.data.repository.AssistantPreferences
import com.jarvis.assistant.command.PendingCommand
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.RecentConversation
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.search.WebSearchAnswerComposer
import com.jarvis.assistant.search.WebSearchClient
import com.jarvis.assistant.reminder.ReminderManager
import com.jarvis.assistant.reminder.displayText
import com.jarvis.assistant.voice.SpeechOutputController
import com.jarvis.assistant.voice.SpeechRecognitionController
import com.jarvis.assistant.voice.WakeWordRuntime
import com.jarvis.assistant.voice.WakeWordMode
import com.jarvis.assistant.voice.WakeWordService
import com.jarvis.assistant.voice.WakeWordUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class AssistantStatus {
    READY,
    LISTENING,
    PROCESSING,
    SPEAKING,
}

class JarvisViewModel(
    context: Context,
    private val repository: ConversationRepository,
    private val commandProcessor: CommandProcessor,
    private val webSearchClient: WebSearchClient,
    private val reminderManager: ReminderManager,
) : ViewModel(), SpeechRecognitionController.Listener, SpeechOutputController.Listener {
    private val appContext = context.applicationContext

    val messages: StateFlow<List<ConversationMessage>> = repository.tapAndSpeakMessages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )
    val tapAndSpeakConversations = repository.observeConversations(ConversationType.TAP_AND_SPEAK)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val wakeWordConversations = repository.observeConversations(ConversationType.WAKE_WORD)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val recentConversations: StateFlow<List<RecentConversation>> =
        repository.observeRecentConversations(RECENT_CONVERSATION_LIMIT)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val selectedHistoryId = MutableStateFlow<Long?>(null)
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedHistoryMessages: StateFlow<List<ConversationMessage>> =
        selectedHistoryId.flatMapLatest { id ->
            id?.let(repository::observeConversationMessages) ?: flowOf(emptyList())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _status = MutableStateFlow(AssistantStatus.READY)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _webSearchEnabled =
        MutableStateFlow(AssistantPreferences.isWebSearchEnabled(appContext))
    val webSearchEnabled: StateFlow<Boolean> = _webSearchEnabled.asStateFlow()

    private val _speechRate = MutableStateFlow(AssistantPreferences.speechRate(appContext))
    val speechRate: StateFlow<Float> = _speechRate.asStateFlow()

    val wakeWordState: StateFlow<WakeWordUiState> = WakeWordRuntime.state
    private val _wakeWordRequested =
        MutableStateFlow(AssistantPreferences.isWakeWordRequested(appContext))
    val wakeWordRequested: StateFlow<Boolean> = _wakeWordRequested.asStateFlow()

    private val _pendingAction = MutableStateFlow<PendingCommand?>(null)
    val pendingAction: StateFlow<PendingCommand?> = _pendingAction.asStateFlow()
    private var nextActionId = 0L

    private val speechRecognition = SpeechRecognitionController(context, this)
    private val speechOutput = SpeechOutputController(context, this)

    init {
        speechOutput.setSpeechRate(_speechRate.value)
    }

    fun startListening() {
        _notice.value = null
        _status.value = AssistantStatus.LISTENING
        speechRecognition.start()
    }

    fun stopListening() {
        speechRecognition.stop()
        _status.value = AssistantStatus.READY
    }

    fun stopSpeaking() {
        speechOutput.stop()
        _status.value = AssistantStatus.READY
    }

    fun addNotice(message: String) {
        _notice.value = message
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        AssistantPreferences.setWebSearchEnabled(appContext, enabled)
        _webSearchEnabled.value = enabled
    }

    fun setSpeechRate(rate: Float) {
        val normalized = rate.coerceIn(
            AssistantPreferences.MIN_SPEECH_RATE,
            AssistantPreferences.MAX_SPEECH_RATE,
        )
        AssistantPreferences.setSpeechRate(appContext, normalized)
        _speechRate.value = normalized
        speechOutput.setSpeechRate(normalized)
    }

    fun startBackgroundWakeWordListening() {
        AssistantPreferences.setWakeWordRequested(appContext, true)
        _wakeWordRequested.value = true
        _notice.value = null
        WakeWordRuntime.update(
            WakeWordMode.STARTING,
            "Starting the foreground listening service.",
        )
        try {
            WakeWordService.start(appContext)
        } catch (error: RuntimeException) {
            val message = error.message ?: "Android could not start background listening."
            WakeWordRuntime.update(WakeWordMode.ERROR, message)
            _notice.value = message
        }
    }

    fun stopBackgroundWakeWordListening() {
        AssistantPreferences.setWakeWordRequested(appContext, false)
        _wakeWordRequested.value = false
        try {
            WakeWordService.stop(appContext)
        } catch (error: RuntimeException) {
            val message = error.message ?: "Android could not stop background listening."
            _notice.value = message
        }
    }

    fun refreshWakeWordRequested() {
        _wakeWordRequested.value = AssistantPreferences.isWakeWordRequested(appContext)
    }

    fun startNewConversation() {
        viewModelScope.launch { repository.startNewConversation(ConversationType.TAP_AND_SPEAK) }
    }

    fun selectHistoryConversation(conversationId: Long?) {
        selectedHistoryId.value = conversationId
    }

    fun deleteConversation(conversationId: Long) {
        viewModelScope.launch { repository.deleteConversation(conversationId) }
    }

    fun clearHistory(type: ConversationType) {
        selectedHistoryId.value = null
        viewModelScope.launch { repository.clearHistory(type) }
    }

    override fun onListeningStarted() {
        _status.value = AssistantStatus.LISTENING
        _notice.value = speechRecognition.recognitionModeDescription()
    }

    override fun onFinalResult(text: String) {
        processRecognizedText(text, ConversationType.TAP_AND_SPEAK)
    }

    fun submitText(
        text: String,
        type: ConversationType = ConversationType.TAP_AND_SPEAK,
    ) {
        processRecognizedText(text, type)
    }

    private fun processRecognizedText(text: String, type: ConversationType) {
        if (text.isBlank()) return
        _status.value = AssistantStatus.PROCESSING
        _notice.value = null
        viewModelScope.launch {
            try {
                repository.addMessage(text, MessageSender.USER, type)
                val response = when (val parsed = commandProcessor.parse(text)) {
                    is CommandParseResult.Action -> {
                        when (val command = parsed.command) {
                            is AssistantCommand.WebSearch -> {
                                searchAndReply(command.query, type)
                                return@launch
                            }
                            is AssistantCommand.SetReminder,
                            is AssistantCommand.CancelReminder,
                            AssistantCommand.ListReminders -> {
                                processReminder(command, type)
                                return@launch
                            }
                            else -> Unit
                        }
                        queueAction(parsed.command, type)
                        return@launch
                    }
                    is CommandParseResult.Clarification -> parsed.message
                    CommandParseResult.Conversation -> {
                        commandProcessor.knownConversationalResponse(text)
                            ?: if (_webSearchEnabled.value) {
                            searchAndReply(text, type)
                                return@launch
                            } else {
                                commandProcessor.conversationalResponse(text)
                            }
                    }
                }
                reply(response, type = type)
            } catch (error: Exception) {
                Log.e("JarvisViewModel", "Could not process recognized command", error)
                _status.value = AssistantStatus.READY
                _notice.value = "I couldn't process that command. Please try again."
            }
        }
    }

    /**
     * Stores an action for the resumed screen to start. The action stays in the ViewModel
     * across configuration changes, but its single result is persisted once, so rotation
     * cannot execute it or add its response twice.
     */
    private fun queueAction(command: AssistantCommand, type: ConversationType) {
        val label = when (command) {
            is AssistantCommand.SetAlarm -> "Setting the alarm…"
            is AssistantCommand.SetTimer -> "Starting the timer…"
            is AssistantCommand.OpenApp -> "Opening ${command.name}…"
            is AssistantCommand.OpenAppThen -> "Opening ${command.name}…"
            is AssistantCommand.CallContact -> "Looking up ${command.name}…"
            is AssistantCommand.CallNumber -> "Placing the call…"
            is AssistantCommand.MessageContact -> "Preparing a message to ${command.name}…"

            is AssistantCommand.Wifi -> "Switching Wi-Fi…"
            is AssistantCommand.Bluetooth -> "Opening Bluetooth…"
            is AssistantCommand.Flashlight -> "Switching the flashlight…"
            is AssistantCommand.Volume -> "Changing the volume…"
            is AssistantCommand.VolumeAdjust -> "Changing the volume…"
            AssistantCommand.Mute -> "Muting…"
            AssistantCommand.Unmute -> "Unmuting…"
            AssistantCommand.Battery -> "Checking the battery…"
            AssistantCommand.TellTime -> "Checking the time…"
            AssistantCommand.TellDate -> "Checking the date…"
            AssistantCommand.ListApps -> "Reading your apps…"
            is AssistantCommand.OpenSettings -> "Opening settings…"
            is AssistantCommand.WebSearch -> "Searching…"
            is AssistantCommand.SetReminder -> "Scheduling reminder…"
            is AssistantCommand.CancelReminder -> "Cancelling reminder…"
            AssistantCommand.ListReminders -> "Checking reminders…"
            AssistantCommand.Cancel -> "Cancelling…"
        }
        _notice.value = label
        _pendingAction.value = PendingCommand(++nextActionId, command, type)
    }

    /** Claims a queued action. Returns null if this action already ran. */
    fun claimPendingAction(id: Long): PendingCommand? {
        val pending = _pendingAction.value
        if (pending?.id != id) return null
        _pendingAction.value = null
        return pending
    }

    fun completeAction(pending: PendingCommand, outcome: CommandOutcome) {
        val command = pending.command
        Log.i("JarvisViewModel", "Action outcome: ${outcome.message}")
        // The status text must never be left on "Looking up…" when another app (dialer,
        // Clock, Messages) takes the foreground and the user comes back to JARVIS.
        _notice.value = null
        viewModelScope.launch {
            if (outcome is CommandOutcome.HandedOff) {
                _status.value = AssistantStatus.READY
                repository.addMessage(
                    outcome.message,
                    MessageSender.ASSISTANT,
                    pending.conversationType,
                )
                speechOutput.speak(outcome.message)
            } else {
                reply(outcome.message, type = pending.conversationType)
            }
        }
    }

    /** Must be called from a coroutine; saves and speaks the response exactly once. */
    private suspend fun reply(
        response: String,
        spokenText: String = response,
        type: ConversationType = ConversationType.TAP_AND_SPEAK,
    ) {
        _notice.value = null
        repository.addMessage(response, MessageSender.ASSISTANT, type)
        _status.value = AssistantStatus.SPEAKING
        speechOutput.speak(spokenText)
    }

    private suspend fun searchAndReply(query: String, type: ConversationType) {
        if (!_webSearchEnabled.value) {
            reply("Web search is off. You can turn it on in FRIDAY Settings.", type = type)
            return
        }

        _notice.value = "Searching public web results…"
        try {
            val results = webSearchClient.search(query)
            val answer = WebSearchAnswerComposer.compose(results)
            if (answer == null) {
                reply(
                    "I couldn't find useful web results for that question. Try rephrasing it.",
                    type = type,
                )
            } else {
                reply(answer.conversationText(), answer.spokenSummary, type)
            }
        } catch (error: IOException) {
            reply(
                "I couldn't reach the free web-search service. Check your connection and try again.",
                type = type,
            )
        } catch (error: IllegalArgumentException) {
            reply(error.message ?: "Please try a shorter web-search question.", type = type)
        }
    }

    private suspend fun processReminder(command: AssistantCommand, type: ConversationType) {
        try {
            val response = when (command) {
                is AssistantCommand.SetReminder -> {
                    val reminder = withContext(Dispatchers.IO) {
                        reminderManager.create(command.title, command.delayMillis)
                    }
                    "${reminder.displayText()} is scheduled. Android may delay the notification to save battery."
                }
                is AssistantCommand.CancelReminder -> {
                    val cancelled = withContext(Dispatchers.IO) {
                        reminderManager.cancel(command.reminderId)
                    }
                    if (cancelled) {
                        "Cancelled reminder #${command.reminderId}."
                    } else {
                        "There is no pending reminder #${command.reminderId}."
                    }
                }
                AssistantCommand.ListReminders -> {
                    val reminders = withContext(Dispatchers.IO) { reminderManager.pendingReminders() }
                    if (reminders.isEmpty()) {
                        "There are no pending FRIDAY reminders."
                    } else {
                        reminders.joinToString(separator = "\n") { it.displayText() }
                    }
                }
                else -> return
            }
            reply(response, type = type)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            Log.w("JarvisViewModel", "Reminder request was not completed.", error)
            reply(error.message ?: "FRIDAY could not complete the reminder request.", type = type)
        } catch (error: Exception) {
            Log.e("JarvisViewModel", "Reminder request failed.", error)
            reply("FRIDAY could not complete the reminder request. No success was recorded.", type = type)
        }
    }

    override fun onFailure(message: String) {
        _status.value = AssistantStatus.READY
        _notice.value = message
    }

    override fun onReady() = Unit

    override fun onFinished() {
        _status.value = AssistantStatus.READY
    }

    override fun onCleared() {
        speechRecognition.destroy()
        speechOutput.shutdown()
        super.onCleared()
    }

    private companion object {
        const val RECENT_CONVERSATION_LIMIT = 3
    }
}
