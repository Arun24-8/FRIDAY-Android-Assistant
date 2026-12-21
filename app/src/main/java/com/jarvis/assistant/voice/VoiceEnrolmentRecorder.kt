package com.jarvis.assistant.voice

import android.content.Context
import android.util.Log
import com.jarvis.assistant.ui.screens.VoiceEnrolment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Records the owner's voice and stores the local speaker profile.
 *
 * This is the missing half of [SpeakerVerifier]: until a profile exists, the owner check is
 * unavailable, so the assistant offers "enrol your voice" and nothing else. The recordings are
 * analysed in memory, reduced to the small numeric template [SpeakerVerifier] keeps, and the
 * audio itself is discarded. Nothing is uploaded.
 *
 * Microphone ownership: enrolment takes [Owner.SHORTCUT] (the highest priority) so background
 * wake detection pauses for its duration and resumes afterwards, through the same
 * [MicrophoneArbiter] as the floating shortcut. There is still exactly one capture loop.
 */
class VoiceEnrolmentRecorder(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutable = MutableStateFlow(VoiceEnrolment())
    val state: StateFlow<VoiceEnrolment> = mutable.asStateFlow()
    private var job: Job? = null

    /** Starts enrolment. A running enrolment is not restarted. */
    fun start() {
        if (job?.isActive == true) return
        mutable.value = VoiceEnrolment(started = true, running = true)
        job = scope.launch { runEnrolment() }
    }

    fun cancel() {
        job?.cancel()
        job = null
        mutable.value = mutable.value.copy(running = false, status = "Cancelled. Your existing profile is unchanged.")
        MicrophoneArbiter.release(Owner.SHORTCUT)
    }

    /** Removes the stored profile, and therefore disables the owner check. */
    fun forget() {
        SpeakerVerifier.forget(context)
        mutable.value = VoiceEnrolment(
            status = "Voice profile removed. FRIDAY answers anyone who says its wake word.",
        )
    }

    private suspend fun runEnrolment() {
        val capture = MicrophoneCapture(context)
        val recordings = mutableListOf<FloatArray>()
        try {
            val permission = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!permission) {
                mutable.value = mutable.value.copy(
                    running = false,
                    status = "Microphone permission is required to enrol your voice.",
                    failed = true,
                )
                return
            }
            if (!MicrophoneArbiter.acquire(Owner.SHORTCUT, "Owner voice enrolment")) {
                mutable.value = mutable.value.copy(
                    running = false,
                    status = "The microphone is busy. Stop the other listening session and try again.",
                    failed = true,
                )
                return
            }
            capture.open()
            var quietSamples = 0
            var noisySamples = 0
            for (sample in 1..SpeakerVerifier.MIN_SAMPLES) {
                mutable.value = mutable.value.copy(
                    running = true,
                    samplesCaptured = sample - 1,
                    prompt = "Sample $sample of ${SpeakerVerifier.MIN_SAMPLES}: say a short sentence " +
                        "naturally, for example “Friday, what time is it?”",
                )
                val pcm = recordSample(capture)
                if (pcm == null) {
                    quietSamples++
                    mutable.value = mutable.value.copy(
                        samplesCaptured = sample - 1,
                        prompt = "That sample was too quiet. Please speak a little louder.",
                    )
                    continue
                }
                val fingerprint = SpeakerVerifier.fingerprint(pcm)
                if (fingerprint == null) {
                    quietSamples++
                    mutable.value = mutable.value.copy(
                        samplesCaptured = sample - 1,
                        prompt = "I could not hear enough speech. Please try that sample again.",
                    )
                    continue
                }
                recordings += fingerprint
                mutable.value = mutable.value.copy(samplesCaptured = sample)
                if (sample < SpeakerVerifier.MIN_SAMPLES) delay(BETWEEN_SAMPLES_MS)
            }

            if (recordings.size < SpeakerVerifier.MIN_SAMPLES) {
                mutable.value = mutable.value.copy(
                    running = false,
                    status = when {
                        noisySamples > 0 -> "Your samples sounded too different. Please enrol again in a quieter room."
                        else -> "I need ${SpeakerVerifier.MIN_SAMPLES} clear samples. " +
                            "Move a little closer to the microphone and try again."
                    },
                    failed = true,
                )
                return
            }

            when (val refusal = SpeakerVerifier.enrol(context, recordings)) {
                null -> mutable.value = mutable.value.copy(
                    running = false,
                    samplesCaptured = recordings.size,
                    status = "Voice profile saved on this device. The owner check is now available " +
                        "in Settings; it applies only when you turn it on.",
                    failed = false,
                )
                else -> mutable.value = mutable.value.copy(
                    running = false,
                    status = refusal,
                    failed = true,
                )
            }
        } catch (error: SecurityException) {
            mutable.value = mutable.value.copy(
                running = false,
                status = "Microphone permission was revoked during enrolment.",
                failed = true,
            )
        } catch (error: Exception) {
            Log.e(TAG, "Voice enrolment failed.", error)
            mutable.value = mutable.value.copy(
                running = false,
                status = "Enrolment could not finish: ${error.message ?: "unknown microphone error"}.",
                failed = true,
            )
        } finally {
            capture.close()
            MicrophoneArbiter.release(Owner.SHORTCUT)
        }
    }

    /**
     * Captures up to [SAMPLE_SECONDS] of 16 kHz mono PCM, stopping early once there is speech
     * *and* a little more than [MIN_SPEECH_SECONDS] of it, so enrolling takes seconds rather
     * than a fixed wait.
     */
    private suspend fun recordSample(capture: MicrophoneCapture): ShortArray? =
        withContext(Dispatchers.Default) {
            val collected = ArrayList<Short>()
            val deadline = System.currentTimeMillis() + SAMPLE_SECONDS * 1_000L
            var speechFrames = 0
            while (System.currentTimeMillis() < deadline) {
                if (!currentCoroutineContext().isActive) return@withContext null
                val block = capture.read() ?: continue
                mutable.value = mutable.value.copy(level = block.level)
                // Speech in a quiet room clears SPEECH_LEVEL; room noise does not.
                if (block.level > SPEECH_LEVEL) speechFrames++
                collected.ensureCapacity(collected.size + block.samples.size)
                block.samples.forEach {
                    collected.add((it * 32_768f).toInt().coerceIn(-32_768, 32_767).toShort())
                }
                if (speechFrames * 100 >= MIN_SPEECH_SECONDS * 1_000) break
            }
            if (speechFrames * 100 < MIN_SPEECH_SECONDS * 1_000) return@withContext null
            ShortArray(collected.size) { collected[it] }
        }

    private companion object {
        const val TAG = "FridayVoiceEnrolment"
        const val SAMPLE_SECONDS = 5
        /**
         * Level above which a 100 ms block counts as speech rather than room noise.
         * [MicrophoneCapture] reports 0..1 mapped from -60..0 dBFS, so 0.33 is about -40 dBFS.
         */
        const val SPEECH_LEVEL = 0.33f
        const val MIN_SPEECH_SECONDS = 1.2f
        const val BETWEEN_SAMPLES_MS = 700L
    }
}
