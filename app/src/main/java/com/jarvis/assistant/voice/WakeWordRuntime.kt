package com.jarvis.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
) {
    /** True when the microphone is open for wake detection and nobody is talking to FRIDAY. */
    val isArmed: Boolean get() = mode == WakeWordMode.WAITING_FOR_WAKE_WORD
}

/**
 * A single, process-wide description of what FRIDAY is doing right now.
 *
 * The orb, the floating shortcut and the status line all read this one flow, which is why they
 * can never disagree (for example a shortcut still spinning after the microphone closed). Every
 * transition is pushed from the code that actually acquires or releases the microphone, not from
 * a UI event, so the displayed state is derived from the real one.
 */
object WakeWordRuntime {
    private val mutableState = MutableStateFlow(WakeWordUiState())
    val state: StateFlow<WakeWordUiState> = mutableState.asStateFlow()

    internal fun update(mode: WakeWordMode, message: String? = null) {
        mutableState.value = WakeWordUiState(mode, message)
    }

    /** Idempotent helper for a mode that may be reported from several places. */
    internal fun updateIfChanged(mode: WakeWordMode, message: String? = null) {
        val current = mutableState.value
        if (current.mode != mode || current.message != message) {
            mutableState.value = WakeWordUiState(mode, message)
        }
    }
}

/**
 * Listening state of the floating shortcut, separate from the wake-word service so the shortcut
 * can show its own animation while the service is paused.
 */
enum class ShortcutMode { HIDDEN, IDLE, LISTENING, PROCESSING, SPEAKING }

data class ShortcutUiState(
    val mode: ShortcutMode = ShortcutMode.HIDDEN,
    /** 0..1 microphone or speech level for the animation. */
    val level: Float = 0f,
    /** Transient status text shown under the bubble, e.g. "Listening…". */
    val caption: String? = null,
)

object ShortcutRuntime {
    private val mutableState = MutableStateFlow(ShortcutUiState())
    val state: StateFlow<ShortcutUiState> = mutableState.asStateFlow()

    internal fun update(
        mode: ShortcutMode,
        level: Float = 0f,
        caption: String? = null,
    ) {
        mutableState.value = ShortcutUiState(mode, level.coerceIn(0f, 1f), caption)
    }

    /** Resets to the idle bubble. Called whenever the interaction ends. */
    internal fun idle() {
        mutableState.value = ShortcutUiState(ShortcutMode.IDLE, 0f, null)
    }

    internal fun hide() {
        mutableState.value = ShortcutUiState(ShortcutMode.HIDDEN, 0f, null)
    }
}
