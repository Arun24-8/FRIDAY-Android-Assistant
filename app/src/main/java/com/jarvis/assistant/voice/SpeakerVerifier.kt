package com.jarvis.assistant.voice

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import java.security.MessageDigest
import kotlin.math.sqrt

/**
 * On-device, optional "is this the owner speaking?" check.
 *
 * ## What this is and is not
 *
 * This is **not** a speaker-identification model. No neural speaker-embedding model ships with
 * FRIDAY, and downloading one is not something this project does silently. What is here is a
 * conservative acoustic fingerprint: short-term spectral statistics taken from several
 * enrolment recordings and compared with a bounded z-score distance.
 *
 * Consequences that are stated plainly rather than hidden:
 * - It can reject a clearly different voice (another adult, a child) at a wide threshold.
 * - It **cannot** reliably reject an imitation, a close family member, or a replayed
 *   recording of the owner. A recorded replay is almost indistinguishable by design.
 * - It is therefore a *soft* gate for low-risk, in-app conveniences only. It never unlocks the
 *   device, never authorises a payment, and never replaces the Android lock screen.
 *
 * A false accept is handled by keeping [SENSITIVE_COMMANDS] behind the device unlock, which is
 * the real security boundary. A false reject is handled by [isEnabled] being off by default and
 * by the manual "continue without verification" path in the UI.
 */
object SpeakerVerifier {

    private const val PREFERENCES = "friday_speaker_profile"
    private const val KEY_TEMPLATE = "template"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_THRESHOLD = "accept_distance"

    /** Feature-vector length: log-energy in N bands. */
    const val BANDS = 12

    /**
     * Default distance below which the voice is accepted. Chosen to be permissive: a false
     * reject is much more likely than a false accept at this width, and this check is never
     * the only barrier for sensitive actions.
     */
    const val ACCEPT_DISTANCE = 1.35f

    /** Range the user-configurable confidence threshold may be set to. */
    const val MIN_THRESHOLD = 0.60f
    const val MAX_THRESHOLD = 2.50f

    /** Current acceptance distance: the stored setting, or [ACCEPT_DISTANCE] when unset. */
    fun threshold(context: Context): Float =
        preferences(context).getFloat(KEY_THRESHOLD, ACCEPT_DISTANCE)
            .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)

    fun setThreshold(context: Context, distance: Float) {
        preferences(context).edit { putFloat(KEY_THRESHOLD, distance.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)) }
    }

    /** True when a distance is close enough to the profile to be accepted at that threshold. */
    fun isMatch(distance: Double, threshold: Float = ACCEPT_DISTANCE): Boolean =
        distance.isFinite() && distance <= threshold.toDouble()

    /**
     * A three-way outcome so callers can distinguish a clear match, a clear mismatch and an
     * uncertain result instead of collapsing "cannot tell" into "rejected".
     */
    enum class Match { MATCH, NO_MATCH, UNCERTAIN }

    /**
     * 1. Soft gate. Allowed for convenience; a wrong acceptance is contained because nothing
     * here can change the device, spend money, or read messages.
     */
    val LOW_RISK_COMMANDS = setOf("Battery", "TellTime", "TellDate", "ListReminders")

    /**
     * 2. Needs the device unlocked. These already require a foreground Activity, which Android
     * only shows after the lock screen has been passed, so they are protected by the platform
     * rather than by this fingerprint.
     */
    val SENSITIVE_COMMANDS = setOf(
        "CallNumber", "CallContact", "MessageContact",
        "DeleteAllFridayAlarms", "CancelFridayAlarm",
        "SetAlarm", "SetReminderAt", "SetReminder",
    )

    fun isEnabled(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, false) &&
        preferences(context).contains(KEY_TEMPLATE)

    fun hasProfile(context: Context): Boolean = preferences(context).contains(KEY_TEMPLATE)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit { putBoolean(KEY_ENABLED, enabled && hasProfile(context)) }
    }

    /**
     * Stores the mean feature vector of the enrolment recordings. The audio itself is never
     * written to disk; only this small numeric template is kept, and it is not reversible into
     * a recording.
     *
     * @return null on success, or a message explaining why enrolment was refused.
     */
    fun enrol(context: Context, recordings: List<FloatArray>): String? {
        if (recordings.size < MIN_SAMPLES) {
            return "I need at least $MIN_SAMPLES samples of your voice to build a profile."
        }
        val usable = recordings.filter { it.size == BANDS && it.all { v -> v.isFinite() } }
        if (usable.size < MIN_SAMPLES) return "The voice samples were too short or too noisy."
        // Reject recordings that disagree wildly: that usually means the microphone picked up
        // noise rather than a voice, and enrolling would make every future check fail.
        val mean = average(usable)
        val spread = sqrt(usable.sumOf { squaredDistance(it, mean) } / usable.size)
        if (spread > MAX_ENROLMENT_SPREAD) {
            return "Your samples sounded too different from each other. Please enrol again in a quieter room."
        }
        val encoded = Base64.encodeToString(mean.joinToString(",") { it.toString() }.toByteArray(), Base64.NO_WRAP)
        preferences(context).edit {
            putString(KEY_TEMPLATE, encoded)
            putBoolean(KEY_ENABLED, true)
        }
        return null
    }

    /** Removes the enrolled profile and disables verification. */
    fun forget(context: Context) {
        preferences(context).edit { clear() }
    }

    /**
     * @return true only when a stored profile exists and the sample is within the configured
     *   acceptance distance. Any doubt (no profile, wrong length, not finite) is a rejection.
     */
    fun verify(context: Context, sample: FloatArray): Boolean =
        classify(context, sample) == Match.MATCH

    /**
     * Compares a sample with the profile and says how sure the result is.
     *
     * - A distance at or below the threshold is a [Match.MATCH].
     * - A distance a little above it (within [UNCERTAIN_MARGIN]) is [Match.UNCERTAIN]: the
     *   audio may be a different voice, or the same voice at a very different distance or
     *   volume. Callers treat uncertain as *not verified* and say so rather than guessing.
     * - Anything further away is [Match.NO_MATCH].
     */
    fun classify(context: Context, sample: FloatArray): Match {
        val template = loadTemplate(context) ?: return Match.UNCERTAIN
        if (sample.size != BANDS || sample.any { !it.isFinite() }) return Match.UNCERTAIN
        val limit = threshold(context).toDouble()
        val d = distance(sample, template)
        return when {
            d <= limit -> Match.MATCH
            d <= limit * UNCERTAIN_MARGIN -> Match.UNCERTAIN
            else -> Match.NO_MATCH
        }
    }

    /** A distance up to this multiple of the threshold is reported as uncertain, not rejected. */
    private const val UNCERTAIN_MARGIN = 1.25

    /** Distance between a sample and the stored template, for diagnostics and tests. */
    fun distanceFromProfile(context: Context, sample: FloatArray): Double? {
        val template = loadTemplate(context) ?: return null
        if (sample.size != BANDS) return null
        return distance(sample, template)
    }

    fun loadTemplate(context: Context): FloatArray? {
        val encoded = preferences(context).getString(KEY_TEMPLATE, null) ?: return null
        return try {
            val text = String(Base64.decode(encoded, Base64.NO_WRAP))
            val values = text.split(',').map { it.toFloat() }.toFloatArray()
            values.takeIf { it.size == BANDS && it.all { v -> v.isFinite() } }
        } catch (error: IllegalArgumentException) {
            null
        }
    }

    /**
     * Extracts a fixed-length spectral fingerprint from 16-bit mono PCM.
     *
     * The signal is split into overlapping frames. Each frame is assigned to a band by its
     * zero-crossing rate (a cheap spectral-centroid proxy) and contributes its log-energy to that
     * band. The per-band means are then centred by subtracting the overall mean.
     *
     * The centring removes loudness and microphone gain, which also means the vector describes
     * speaking style and articulation rather than pitch alone. It is a weak descriptor: good
     * enough to tell two clearly different voices apart, not good enough to resist imitation.
     *
     * @return null when there is too little audio or the input is effectively silent.
     */
    fun fingerprint(pcm: ShortArray, sampleRate: Int = 16_000): FloatArray? {
        if (pcm.isEmpty()) return null
        val frame = (sampleRate * 0.025f).toInt().coerceAtLeast(64)
        if (pcm.size < frame * 4) return null
        val hop = frame / 2
        val sums = DoubleArray(BANDS)
        val counts = IntArray(BANDS)
        var frameStart = 0
        var energy = 0.0
        while (frameStart + frame <= pcm.size) {
            // Zero-crossing rate is a crude spectral centroid proxy: fricatives have many
            // crossings, vowels few. Combined with band energy it gives a speaking-style cue.
            var crossings = 0
            var previous = pcm[frameStart]
            for (i in 0 until frame) {
                val sample = pcm[frameStart + i]
                if ((sample >= 0) != (previous >= 0)) crossings++
                previous = sample
                energy += sample.toDouble() * sample
            }
            val band = ((crossings.toFloat() / frame) * BANDS).toInt().coerceIn(0, BANDS - 1)
            counts[band]++
            var localEnergy = 0.0
            var i = 0
            while (i < frame) {
                val v = pcm[frameStart + i].toDouble() / 32_768.0
                localEnergy += v * v
                i += 8
            }
            // Each band accumulates the log-energy of the frames that fell into it.
            sums[band] += kotlin.math.ln(localEnergy + 1e-9)
            frameStart += hop
        }
        if (energy <= 1.0) return null // effectively silence
        val features = FloatArray(BANDS) { index ->
            if (counts[index] == 0) 0f else (sums[index] / counts[index]).toFloat()
        }
        val mean = features.average().toFloat()
        // Centre the vector: loudness and microphone gain no longer dominate the distance.
        return FloatArray(BANDS) { features[it] - mean }
    }

    /** Stable, non-reversible identifier of the template, never the template itself. */
    fun profileFingerprint(context: Context): String? {
        val template = loadTemplate(context) ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(template.joinToString(",").toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun distance(a: FloatArray, b: FloatArray): Double =
        sqrt(squaredDistance(a, b))

    private fun squaredDistance(a: FloatArray, b: FloatArray): Double {
        var total = 0.0
        for (i in a.indices) {
            val d = (a[i] - b[i]).toDouble()
            total += d * d
        }
        return total
    }

    private fun average(items: List<FloatArray>): FloatArray =
        FloatArray(BANDS) { band -> items.sumOf { it[band].toDouble() }.toFloat() / items.size }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    const val MIN_SAMPLES = 3
    private const val MAX_ENROLMENT_SPREAD = 2.5
}
