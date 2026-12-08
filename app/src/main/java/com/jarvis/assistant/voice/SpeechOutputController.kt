package com.jarvis.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class SpeechOutputController(
    context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onFinished()
        fun onFailure(message: String)
    }

    private var initialized = false
    private var initializationComplete = false
    private var pendingText: String? = null
    private var engine: TextToSpeech? = null
    private var speechRate = 1f

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            initializationComplete = true
            initialized = status == TextToSpeech.SUCCESS
            if (!initialized) {
                listener.onFailure("Text-to-speech could not be initialized.")
            } else {
                val languageStatus = engine?.setLanguage(Locale.getDefault())
                if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
                    languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    initialized = false
                    listener.onFailure("The device does not have a voice for your language.")
                } else {
                    engine?.setSpeechRate(speechRate)
                    listener.onReady()
                    pendingText?.let { text ->
                        pendingText = null
                        speak(text)
                    }
                }
            }
        }
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = listener.onFinished()
            @Suppress("OVERRIDE_DEPRECATION")
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) =
                listener.onFailure("Text-to-speech could not speak this response.")
        })
    }

    fun speak(text: String) {
        if (!initializationComplete) {
            pendingText = text
            return
        }
        if (!initialized) {
            listener.onFailure("Text-to-speech is unavailable on this device.")
            return
        }
        engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-${System.nanoTime()}")
    }

    fun stop() {
        pendingText = null
        engine?.stop()
    }

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.75f, 1.35f)
        if (initialized) engine?.setSpeechRate(speechRate)
    }

    fun shutdown() {
        pendingText = null
        engine?.stop()
        engine?.shutdown()
        engine = null
    }
}
