package com.jarvis.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WakeWordMode {
    OFF,
    STARTING,
    WAITING_FOR_WAKE_WORD,
    COMMAND_LISTENING,
    PROCESSING,
    SPEAKING,
    ERROR,
}

data class WakeWordUiState(
    val mode: WakeWordMode = WakeWordMode.OFF,
    val message: String? = null,
)

object WakeWordRuntime {
    private val mutableState = MutableStateFlow(WakeWordUiState())
    val state = mutableState.asStateFlow()

    internal fun update(mode: WakeWordMode, message: String? = null) {
        mutableState.value = WakeWordUiState(mode, message)
    }
}
