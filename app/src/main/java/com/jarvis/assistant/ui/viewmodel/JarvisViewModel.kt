package com.jarvis.assistant.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.voice.SpeechOutputController
import com.jarvis.assistant.voice.SpeechRecognitionController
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
    private val responseProvider: LocalResponseProvider,
) : ViewModel(), SpeechRecognitionController.Listener, SpeechOutputController.Listener {
    val messages: StateFlow<List<ConversationMessage>> = repository.messages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    private val _status = MutableStateFlow(AssistantStatus.READY)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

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
            repository.addMessage(text, MessageSender.USER)
            val response = responseProvider.respondTo(text)
            repository.addMessage(response, MessageSender.ASSISTANT)
            _status.value = AssistantStatus.SPEAKING
            speechOutput.speak(response)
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
}
