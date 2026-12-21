package com.jarvis.assistant.voice

import android.content.Context
import android.util.Log
import com.jarvis.assistant.ui.screens.VoiceTestResult
import com.jarvis.assistant.ui.screens.VoiceTestSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Records a few short samples of the user's own voice and runs the **same** offline keyword
 * spotter the background service uses.
 *
 * This exists because "does it understand my accent?" cannot be answered by reading the model
 * card, and must not be answered by asserting it. The test produces evidence on the user's own
 * phone, with their own voice, and reports which pronunciation spelling matched - or that none
 * did.
 *
 * Privacy: audio is analysed in memory in 100 ms blocks and is never written to disk, never
 * logged and never uploaded. Only the pass/fail result and the matched spelling are kept.
 *
 * Microphone ownership: the test takes [Owner.SHORTCUT] (the highest priority) so background
 * wake detection pauses for its duration and resumes afterwards, using the same arbiter as the
 * floating shortcut. There is still exactly one capture loop in the process.
 */
class VoiceTestRecorder(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableState = MutableStateFlow(VoiceTestSettings())
    val state: StateFlow<VoiceTestSettings> = mutableState.asStateFlow()
    private var job: Job? = null

    /** Starts the test. Safe to call when a test is already running (it is ignored). */
    fun start() {
        if (job?.isActive == true) return
        mutableState.value = VoiceTestSettings(running = true, results = emptyList())
        job = scope.launch { runTest() }
    }

    fun cancel() {
        job?.cancel()
        job = null
        mutableState.value = mutableState.value.copy(running = false)
        MicrophoneArbiter.release(Owner.SHORTCUT)
    }

    private suspend fun runTest() {
        val capture = MicrophoneCapture(context)
        try {
            if (!MicrophoneArbiter.acquire(Owner.SHORTCUT, "Wake-word voice test")) {
                mutableState.value = mutableState.value.copy(
                    running = false,
                    prompt = "The microphone is busy. Stop the other listening session and try again.",
                )
                return
            }
            val spotter = withContext(Dispatchers.Default) { WakeWordEngine.create(context) }
            capture.open()
            val results = mutableListOf<VoiceTestResult>()
            var silentSamples = 0
            for (sample in 1..TOTAL_SAMPLES) {
                mutableState.value = mutableState.value.copy(
                    running = true,
                    samplesCaptured = sample - 1,
                    prompt = "Say \u201CFRIDAY\u201D naturally \u2014 sample $sample of $TOTAL_SAMPLES",
                    results = results.toList(),
                )
                val result = captureOne(spotter, capture, sample)
                if (!result.detected && result.peakLevel < SPEECH_LEVEL) silentSamples++
                results += result
                mutableState.value = mutableState.value.copy(
                    samplesCaptured = sample,
                    results = results.toList(),
                )
                if (sample < TOTAL_SAMPLES) delay(BETWEEN_SAMPLES_MS)
            }
            val recognised = results.count { it.detected }
            mutableState.value = mutableState.value.copy(
                running = false,
                prompt = when {
                    // "Failed" because the microphone produced no audio is a different failure
                    // from "failed" because the word was not matched: say which, never claim success.
                    results.any { it.microphoneFailed } ->
                        "The microphone did not return any audio. Check that another app is not " +
                            "using it, that FRIDAY has microphone permission, and try again."
                    silentSamples == results.size ->
                        "The microphone did not pick up any speech: every sample was silent. " +
                            "Check that FRIDAY may use the microphone, that nothing is muting it, " +
                            "and that you are close enough, then run the test again."
                    recognised == results.size ->
                        "All $recognised samples were recognised. Wake-word detection works for your voice."
                    recognised > 0 ->
                        "$recognised of ${results.size} samples were recognised. The misses are usually " +
                            "distance or background noise; try again in a quieter room."
                    else ->
                        "Speech was heard, but none of the samples were recognised as FRIDAY. Try " +
                            "speaking slightly slower and closer. If it still fails, the packaged " +
                            "model does not match your pronunciation; the Voice Owner Check is a " +
                            "separate feature and still works."
                },
            )
        } catch (error: SecurityException) {
            mutableState.value = mutableState.value.copy(
                running = false,
                prompt = "Microphone permission is required for the voice test.",
            )
        } catch (error: Exception) {
            Log.e(TAG, "Voice test failed.", error)
            mutableState.value = mutableState.value.copy(
                running = false,
                prompt = "The voice test could not finish. Please try again.",
            )
        } finally {
            capture.close()
            MicrophoneArbiter.release(Owner.SHORTCUT)
        }
    }

    /**
     * Records up to [SAMPLE_SECONDS] and reports the first match.
     *
     * The same decode loop as [WakeWordService]: 100 ms blocks in, `decode` while `isReady`.
     */
    private suspend fun captureOne(
        spotter: com.k2fsa.sherpa.onnx.KeywordSpotter,
        capture: MicrophoneCapture,
        sample: Int,
    ): VoiceTestResult = withContext(Dispatchers.Default) {
        val stream = spotter.createStream()
        val deadline = System.currentTimeMillis() + SAMPLE_SECONDS * 1_000L
        var elapsedSeconds = 0f
        var peak = 0f
        var readFailures = 0
        var blocksRead = 0
        try {
            while (System.currentTimeMillis() < deadline) {
                if (!currentCoroutineContext().isActive) break
                val block = capture.read()
                if (block == null) {
                    readFailures++
                    // A dead AudioRecord returns null immediately; retry briefly, then say
                    // so instead of spinning for the whole sample window.
                    if (readFailures > MAX_READ_FAILURES) break
                    delay(50)
                    continue
                }
                readFailures = 0
                blocksRead++
                elapsedSeconds += 0.1f
                peak = maxOf(peak, block.level)
                mutableState.value = mutableState.value.copy(level = block.level)
                stream.acceptWaveform(block.samples, sampleRate = MicrophoneCapture.SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val result = spotter.getResult(stream)
                    val keyword = result.keyword
                    if (keyword.isNotBlank() && WakeWordKeywords.isAccepted(keyword)) {
                        return@withContext VoiceTestResult(
                            sample = sample,
                            detected = true,
                            variant = WakeWordKeywords.displayName(keyword),
                            latencySeconds = result.timestamps.lastOrNull() ?: elapsedSeconds,
                            peakLevel = peak,
                        )
                    }
                }
            }
            VoiceTestResult(
                sample = sample,
                detected = false,
                variant = null,
                latencySeconds = null,
                peakLevel = peak,
                microphoneFailed = blocksRead == 0,
            )
        } finally {
            runCatching { stream.release() }
        }
    }

    private companion object {
        const val TAG = "FridayVoiceTest"
        const val TOTAL_SAMPLES = 3
        const val SAMPLE_SECONDS = 4
        const val BETWEEN_SAMPLES_MS = 700L
        /** Consecutive null reads (about 1.5 s) after which the recorder is treated as dead. */
        const val MAX_READ_FAILURES = 30
        /**
         * Level above which 100 ms counts as speech rather than room noise.
         * [com.jarvis.assistant.voice.MicrophoneCapture] reports 0..1 mapped from -60..0 dBFS,
         * so 0.25 is about -45 dBFS: a clearly audible voice in a room, above typical silence.
         */
        const val SPEECH_LEVEL = 0.25f
    }
}
