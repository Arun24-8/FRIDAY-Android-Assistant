package com.jarvis.assistant.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.command.AssistantCommand
import com.jarvis.assistant.command.CommandOutcome
import com.jarvis.assistant.command.CommandParseResult
import com.jarvis.assistant.command.CommandProcessor
import com.jarvis.assistant.command.PendingCommand
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.MessageSender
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
) : ViewModel(), SpeechRecognitionController.Listener, SpeechOutputController.Listener {
    private val appContext = context.applicationContext

    val messages: StateFlow<List<ConversationMessage>> = repository.messages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    private val _status = MutableStateFlow(AssistantStatus.READY)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val wakeWordState: StateFlow<WakeWordUiState> = WakeWordRuntime.state

    private val _pendingAction = MutableStateFlow<PendingCommand?>(null)
    val pendingAction: StateFlow<PendingCommand?> = _pendingAction.asStateFlow()
    private var nextActionId = 0L

    private val speechRecognition = SpeechRecognitionController(context, this)
    private val speechOutput = SpeechOutputController(context, this)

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

    fun startBackgroundWakeWordListening() {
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
        try {
            WakeWordService.stop(appContext)
        } catch (error: RuntimeException) {
            val message = error.message ?: "Android could not stop background listening."
            _notice.value = message
        }
    }

    fun clearConversation() {
        viewModelScope.launch { repository.clearConversation() }
    }

    override fun onListeningStarted() {
        _status.value = AssistantStatus.LISTENING
        _notice.value = speechRecognition.recognitionModeDescription()
    }

    override fun onFinalResult(text: String) {
        _status.value = AssistantStatus.PROCESSING
        _notice.value = null
        viewModelScope.launch {
            try {
                repository.addMessage(text, MessageSender.USER)
                val response = when (val parsed = commandProcessor.parse(text)) {
                    is CommandParseResult.Action -> {
                        queueAction(parsed.command)
                        return@launch
                    }
                    is CommandParseResult.Clarification -> parsed.message
                    CommandParseResult.Conversation -> commandProcessor.conversationalResponse(text)
                }
                reply(response)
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
    private fun queueAction(command: AssistantCommand) {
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
            AssistantCommand.Cancel -> "Cancelling…"
        }
        _notice.value = label
        _pendingAction.value = PendingCommand(++nextActionId, command)
    }

    /** Claims a queued action. Returns null if this action already ran. */
    fun claimPendingAction(id: Long): AssistantCommand? {
        val pending = _pendingAction.value
        if (pending?.id != id) return null
        _pendingAction.value = null
        return pending.command
    }

    fun completeAction(command: AssistantCommand, outcome: CommandOutcome) {
        Log.i("JarvisViewModel", "Action outcome: ${outcome.message}")
        // The status text must never be left on "Looking up…" when another app (dialer,
        // Clock, Messages) takes the foreground and the user comes back to JARVIS.
        _notice.value = null
        viewModelScope.launch {
            if (outcome is CommandOutcome.HandedOff) {
                _status.value = AssistantStatus.READY
                repository.addMessage(outcome.message, MessageSender.ASSISTANT)
                speechOutput.speak(outcome.message)
            } else {
                reply(outcome.message)
            }
        }
    }

    /** Must be called from a coroutine; saves and speaks the response exactly once. */
    private suspend fun reply(response: String) {
        repository.addMessage(response, MessageSender.ASSISTANT)
        _status.value = AssistantStatus.SPEAKING
        speechOutput.speak(response)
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
}
