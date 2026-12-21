package com.jarvis.assistant.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlin.math.sqrt

/**
 * The one place FRIDAY opens the microphone.
 *
 * ## Why this exists
 *
 * Background wake-word detection and the floating shortcut both need the microphone, but
 * Android gives a process a single input device: two live `AudioRecord` instances make the
 * second one fail or return silence, and on vivo both can end up delivering nothing. FRIDAY
 * therefore never runs two capture loops. [MicrophoneArbiter] decides which *mode* owns the
 * microphone, and every capture loop is created by this file so the rules cannot be bypassed.
 *
 * Modes, in priority order:
 * 1. [Owner.SHORTCUT] — the user tapped the floating shortcut. Highest priority: it is a
 *    direct, immediate request. Wake-word detection is paused (not stopped) while the shortcut
 *    holds the microphone, and resumes afterwards.
 * 2. [Owner.WAKE_WORD] — continuous background detection.
 *
 * Tap & Speak inside the Activity uses Android's `SpeechRecognizer`, which owns the device
 * itself; the app pauses whatever it holds before starting it (see
 * [com.jarvis.assistant.MainActivity] and [MicrophoneArbiter.pauseForForegroundRecognition]).
 */
enum class Owner {
    NONE,
    WAKE_WORD,
    SHORTCUT,
}

/** State reported to the UI so it never has to guess whether the microphone is in use. */
data class MicrophoneStatus(
    val owner: Owner = Owner.NONE,
    val wakeWordPaused: Boolean = false,
    val reason: String? = null,
)

/**
 * A process-wide, thread-safe arbiter for the single microphone.
 *
 * It deliberately holds no Android objects: the service asks it for permission to capture, and
 * receives a callback when another owner takes the device away.
 */
object MicrophoneArbiter {

    private val lock = Any()
    private var current: Owner = Owner.NONE
    private var wakeWordPaused = false
    private var reason: String? = null
    private val preempted = mutableListOf<(Owner) -> Unit>()
    private val observers = mutableListOf<(MicrophoneStatus) -> Unit>()

    fun status(): MicrophoneStatus = synchronized(lock) {
        MicrophoneStatus(current, wakeWordPaused, reason)
    }

    /** Registers a listener for status changes. Returns a removal handle. */
    fun observe(listener: (MicrophoneStatus) -> Unit): () -> Unit {
        synchronized(lock) { observers += listener }
        listener(status())
        return { synchronized(lock) { observers.remove(listener) } }
    }

    /** Registers a callback invoked when [owner] loses the microphone to a higher priority. */
    fun onPreempted(owner: Owner, callback: (Owner) -> Unit) {
        synchronized(lock) {
            preempted += { newOwner -> if (newOwner != owner) callback(newOwner) }
        }
    }

    /**
     * @return true when [owner] may open the microphone now. A lower priority owner is refused
     *   and its own capture loop should keep its state without capturing.
     */
    fun acquire(owner: Owner, why: String? = null): Boolean = synchronized(lock) {
        if (current == owner) return@synchronized true
        val allowed = when {
            current == Owner.NONE -> true
            // The shortcut always wins over background detection.
            owner == Owner.SHORTCUT -> true
            // Background detection never wins over an active shortcut.
            current == Owner.SHORTCUT -> false
            else -> false
        }
        if (!allowed) return@synchronized false
        val previous = current
        current = owner
        // Background detection is paused, not stopped: its service, notification and preference
        // stay intact so it resumes as soon as the shortcut releases the device.
        wakeWordPaused = owner == Owner.SHORTCUT
        reason = why
        notifyLocked()
        if (previous != Owner.NONE && previous != owner) {
            preempted.toList().forEach { it(owner) }
        }
        true
    }

    /** Releases the microphone if [owner] holds it. Idempotent. */
    fun release(owner: Owner) = synchronized(lock) {
        if (current != owner) return@synchronized
        current = Owner.NONE
        wakeWordPaused = false
        reason = null
        notifyLocked()
    }

    /**
     * Called before Android's own `SpeechRecognizer` starts (Tap & Speak), which takes the
     * device outside this process's control. Everything is released first so the recognizer is
     * not fighting a live `AudioRecord`.
     */
    fun pauseForForegroundRecognition(): Boolean = synchronized(lock) {
        val previous = current
        if (previous == Owner.NONE) return@synchronized false
        current = Owner.NONE
        wakeWordPaused = true
        reason = "Foreground speech recognition"
        notifyLocked()
        preempted.toList().forEach { it(Owner.NONE) }
        true
    }

    /** Restores wake-word capture after foreground recognition ends. */
    fun resumeAfterForegroundRecognition() = synchronized(lock) {
        if (current != Owner.NONE) return@synchronized
        wakeWordPaused = false
        reason = null
        notifyLocked()
    }

    private fun notifyLocked() {
        val snapshot = MicrophoneStatus(current, wakeWordPaused, reason)
        observers.toList().forEach { runCatching { it(snapshot) } }
    }
}

/** A short block of mono 16-bit audio, normalised to -1..1. */
class AudioBlock(val samples: FloatArray, val level: Float)

/**
 * Opens the microphone once and hands out 100 ms blocks.
 *
 * Configuration notes, each of which has been the reason wake detection failed on a real phone:
 *
 * - **16 kHz mono, PCM 16-bit**: the rate the model was trained on. Feeding 44.1 kHz audio
 *   makes every feature wrong and no keyword can match.
 * - **Buffer of at least 2× the minimum**: a buffer equal to the minimum overflows when the
 *   encoder takes a moment on a slow device, and `read()` then returns stale or dropped audio.
 * - **`MIC` source first, `VOICE_RECOGNITION` as the fallback**: `VOICE_RECOGNITION` goes
 *   through the vendor DSP on vivo and can gate the stream until speech is detected, which
 *   starves a keyword spotter that needs continuous audio. Some devices refuse `MIC` while
 *   another app holds the device, hence the fallback.
 * - **No audio focus request**: capturing for detection must not pause the user's music.
 */
class MicrophoneCapture(private val context: Context) {

    private var recorder: AudioRecord? = null
    private val buffer = ShortArray(SAMPLE_RATE / 10) // 100 ms

    var sourceDescription: String = "uninitialised"
        private set

    /**
     * @throws IllegalStateException when the microphone cannot be opened.
     * @throws SecurityException when RECORD_AUDIO was revoked.
     */
    @SuppressLint("MissingPermission")
    fun open() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("Microphone permission was revoked.")
        }
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minimum <= 0) {
            throw IllegalStateException("This device could not initialise microphone audio.")
        }
        // Four blocks of headroom: the encoder can stall for a frame without dropping audio.
        val bufferSize = maxOf(minimum * 4, SAMPLE_RATE)

        var built: AudioRecord? = null
        var source = MediaRecorder.AudioSource.MIC
        try {
            built = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()
        } catch (permissionError: SecurityException) {
            throw permissionError
        } catch (first: Exception) {
            Log.w(TAG, "MIC source unavailable (${first.message}); trying VOICE_RECOGNITION.")
            source = MediaRecorder.AudioSource.VOICE_RECOGNITION
            built = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()
        }
        if (built.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { built.release() }
            throw IllegalStateException("This device could not initialise microphone audio.")
        }
        built.startRecording()
        recorder = built
        sourceDescription = when (source) {
            MediaRecorder.AudioSource.MIC -> "MIC"
            else -> "VOICE_RECOGNITION"
        }
        Log.i(TAG, "Microphone open: source=$sourceDescription rate=$SAMPLE_RATE buffer=$bufferSize")
    }

    /** Blocks for up to 100 ms. Returns null on a read error or when the recorder is gone. */
    fun read(): AudioBlock? {
        val current = recorder ?: return null
        val count = current.read(buffer, 0, buffer.size)
        if (count <= 0) return null
        val samples = FloatArray(count) { buffer[it] / 32768.0f }
        var sum = 0.0
        for (sample in samples) sum += sample * sample
        val rms = sqrt(sum / count).toFloat()
        // RMS is a 0..1 linear amplitude. Convert it to dBFS (-60..0) and map that range
        // to 0..1 so quiet speech (about -30 dBFS) lands mid-scale instead of clamping to 1
        // (the previous rms*20 formula saturated on any voice louder than -40 dBFS).
        val dbfs = 20f * kotlin.math.log10(rms.coerceAtLeast(1e-4f))
        val level = ((dbfs + 60f) / 60f).coerceIn(0f, 1f)
        return AudioBlock(samples, level)
    }

    fun close() {
        val current = recorder ?: return
        recorder = null
        runCatching {
            if (current.recordingState == AudioRecord.RECORDSTATE_RECORDING) current.stop()
        }
        runCatching { current.release() }
        Log.i(TAG, "Microphone released.")
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val TAG = "FridayMicrophone"
    }
}

/**
 * Builds the keyword spotter. Kept in one place so the wake-word service and the in-app
 * recognition test use a byte-identical engine configuration - a test that used different
 * settings could pass while the real service failed.
 */
object WakeWordEngine {

    private const val MODEL_DIRECTORY = "kws"
    private const val ENCODER = "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    private const val DECODER = "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    private const val JOINER = "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"

    fun create(
        context: Context,
        threshold: Float = com.jarvis.assistant.data.repository.AssistantPreferences
            .wakeWordThreshold(context),
    ): KeywordSpotter {
        val assets = context.assets
        val modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "$MODEL_DIRECTORY/$ENCODER",
                decoder = "$MODEL_DIRECTORY/$DECODER",
                joiner = "$MODEL_DIRECTORY/$JOINER",
            ),
            tokens = "$MODEL_DIRECTORY/tokens.txt",
            numThreads = 2,
            provider = "cpu",
            modelType = "zipformer2",
        )
        return KeywordSpotter(
            assetManager = assets,
            config = KeywordSpotterConfig(
                featConfig = FeatureConfig(
                    sampleRate = MicrophoneCapture.SAMPLE_RATE,
                    featureDim = 80,
                ),
                modelConfig = modelConfig,
                keywordsFile = "$MODEL_DIRECTORY/keywords.txt",
                // One live path per pronunciation variant, plus headroom for the decoder's own
                // partial hypotheses. Too few paths silently drops a variant as soon as another
                // begins to score, which reads to the user as an intermittent miss.
                maxActivePaths = maxOf(4, WakeWordKeywords.VARIANT_COUNT + 3),
                keywordsScore = 1.5f,
                keywordsThreshold = threshold,
                // sherpa-onnx's own default. 1 made a variant miss whenever the speaker paused
                // slightly between "Fri" and "day".
                numTrailingBlanks = 2,
            ),
        )
    }
}
