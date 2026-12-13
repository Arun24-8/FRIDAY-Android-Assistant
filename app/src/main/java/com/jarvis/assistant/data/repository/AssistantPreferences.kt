package com.jarvis.assistant.data.repository

import android.content.Context
import androidx.core.content.edit

object AssistantPreferences {
    const val FILE_NAME = "friday_preferences"
    const val WEB_SEARCH_ENABLED = "web_search_enabled"
    const val SPEECH_RATE = "speech_rate"
    const val WAKE_WORD_REQUESTED = "wake_word_requested"

    fun isWebSearchEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(WEB_SEARCH_ENABLED, true)

    fun setWebSearchEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(WEB_SEARCH_ENABLED, enabled) }
    }

    fun speechRate(context: Context): Float =
        context.applicationContext
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getFloat(SPEECH_RATE, DEFAULT_SPEECH_RATE)

    fun setSpeechRate(context: Context, rate: Float) {
        context.applicationContext
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit { putFloat(SPEECH_RATE, rate.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE)) }
    }

    fun isWakeWordRequested(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(WAKE_WORD_REQUESTED, false)

    fun setWakeWordRequested(context: Context, requested: Boolean) {
        context.applicationContext
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(WAKE_WORD_REQUESTED, requested) }
    }

    const val DEFAULT_SPEECH_RATE = 1f
    const val MIN_SPEECH_RATE = 0.75f
    const val MAX_SPEECH_RATE = 1.35f

    /**
     * sherpa-onnx keyword trigger threshold, read when the detector is built.
     * Kept here so [com.jarvis.assistant.voice.WakeWordService] has one place to look; the
     * user-facing choice lives in [com.jarvis.assistant.voice.WakeWordSensitivityStore].
     */
    fun wakeWordThreshold(context: Context): Float =
        com.jarvis.assistant.voice.WakeWordSensitivityStore.sensitivity(context).threshold
}
