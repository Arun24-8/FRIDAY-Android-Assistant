package com.jarvis.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class SpeechRecognitionController(
    context: Context,
    private val listener: Listener,
    private val onDeviceOnly: Boolean = false,
) {
    interface Listener {
        fun onListeningStarted()
        fun onFinalResult(text: String)
        fun onFailure(message: String)

        /** Microphone level in dB while listening, for live UI feedback. */
        fun onInputLevel(rmsdB: Float) = Unit
    }

    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var isOnDevice = false
    private var cancellationRequested = false

    fun start() {
        cancellationRequested = false
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            listener.onFailure("No speech recognition service is available on this device.")
            return
        }

        try {
            destroyRecognizer()
            val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
            if (onDeviceOnly && !onDeviceAvailable) {
                listener.onFailure(
                    "Offline command recognition is unavailable. Install an on-device speech service, then try again.",
                )
                return
            }
            isOnDevice = onDeviceAvailable
            recognizer = if (isOnDevice) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }.also { it.setRecognitionListener(recognitionListener) }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            recognizer?.startListening(intent)
        } catch (error: RuntimeException) {
            destroyRecognizer()
            val message = if (error is SecurityException) {
                "Microphone permission is required. Allow microphone access and try again."
            } else {
                "Could not start speech recognition. Check that a speech service is installed and try again."
            }
            listener.onFailure(message)
        }
    }

    fun stop() {
        if (recognizer != null) {
            cancellationRequested = true
            recognizer?.cancel()
        }
    }

    fun destroy() {
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        recognizer?.destroy()
        recognizer = null
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = listener.onListeningStarted()
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = listener.onInputLevel(rmsdB)
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_CLIENT && cancellationRequested) {
                cancellationRequested = false
                return
            }
            listener.onFailure(errorMessage(error))
        }

        override fun onResults(results: Bundle?) {
            cancellationRequested = false
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
            if (text.isNullOrEmpty()) {
                listener.onFailure("I didn't catch that. Please try again.")
            } else {
                listener.onFinalResult(text)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    fun recognitionModeDescription(): String =
        if (isOnDevice) "On-device speech recognition" else "Recognition may use your device's network service"

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "There was a problem recording audio."
        SpeechRecognizer.ERROR_CLIENT -> "Speech recognition was interrupted."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "The speech recognition service could not connect. Check your connection and try again."
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "I didn't catch that. Please try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognition is busy. Please try again."
        SpeechRecognizer.ERROR_SERVER -> "The speech recognition service encountered an error."
        else -> "Speech recognition failed. Please try again."
    }
}
