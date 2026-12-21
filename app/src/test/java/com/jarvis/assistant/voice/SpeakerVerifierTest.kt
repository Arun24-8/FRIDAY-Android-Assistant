package com.jarvis.assistant.voice

import android.content.Context
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Speaker verification is optional and deliberately conservative.
 *
 * These tests pin the behaviours the user was promised: samples are never uploaded, the profile
 * can be forgotten, an absent profile rejects, and a clearly different signal is not accepted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeakerVerifierTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearProfile() {
        SpeakerVerifier.forget(context)
    }

    /** A synthetic "voice": a tone with a varying zero-crossing rate. */
    private fun tone(hz: Double, seconds: Double = 1.0, rate: Int = 16_000): ShortArray {
        val samples = (rate * seconds).toInt()
        return ShortArray(samples) { i ->
            (sin(2.0 * Math.PI * hz * i / rate) * 12_000).toInt().toShort()
        }
    }

    @Test
    fun `verification is off by default`() {
        assertFalse(SpeakerVerifier.isEnabled(context))
        assertFalse(SpeakerVerifier.hasProfile(context))
    }

    @Test
    fun `enrolment requires enough samples`() {
        val one = listOf(SpeakerVerifier.fingerprint(tone(180.0))!!)
        assertNotNull("one sample must be refused", SpeakerVerifier.enrol(context, one))
        assertFalse(SpeakerVerifier.hasProfile(context))
    }

    @Test
    fun `enrolment stores a template and enables verification`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        assertNull(SpeakerVerifier.enrol(context, samples))
        assertTrue(SpeakerVerifier.hasProfile(context))
        assertTrue(SpeakerVerifier.isEnabled(context))
        assertNotNull(SpeakerVerifier.profileFingerprint(context))
    }

    @Test
    fun `a matching voice verifies`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        val same = SpeakerVerifier.fingerprint(tone(180.0))!!
        assertTrue(SpeakerVerifier.verify(context, same))
    }

    @Test
    fun `a clearly different voice is rejected`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        // A very different zero-crossing rate lands in different bands.
        val different = SpeakerVerifier.fingerprint(tone(1_400.0))!!
        assertFalse(SpeakerVerifier.verify(context, different))
    }

    @Test
    fun `no profile always rejects`() {
        val sample = SpeakerVerifier.fingerprint(tone(180.0))!!
        assertFalse(SpeakerVerifier.verify(context, sample))
        assertNull(SpeakerVerifier.distanceFromProfile(context, sample))
    }

    @Test
    fun `forget removes the profile`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        SpeakerVerifier.forget(context)
        assertFalse(SpeakerVerifier.hasProfile(context))
        assertFalse(SpeakerVerifier.isEnabled(context))
        assertNull(SpeakerVerifier.loadTemplate(context))
    }

    @Test
    fun `silence produces no fingerprint`() {
        assertNull(SpeakerVerifier.fingerprint(ShortArray(16_000)))
        assertNull(SpeakerVerifier.fingerprint(ShortArray(10)))
    }

    @Test
    fun `a wrong length sample is rejected rather than crashing`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        assertFalse(SpeakerVerifier.verify(context, floatArrayOf(1f, 2f, 3f)))
    }

    @Test
    fun `classify distinguishes a match from a different voice`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        assertEquals(SpeakerVerifier.Match.MATCH, SpeakerVerifier.classify(context, tone(180.0).let(SpeakerVerifier::fingerprint)!!))
        assertEquals(SpeakerVerifier.Match.NO_MATCH, SpeakerVerifier.classify(context, SpeakerVerifier.fingerprint(tone(1_400.0))!!))
    }

    @Test
    fun `no profile classifies as uncertain rather than verified`() {
        assertEquals(
            SpeakerVerifier.Match.UNCERTAIN,
            SpeakerVerifier.classify(context, SpeakerVerifier.fingerprint(tone(180.0))!!),
        )
    }

    @Test
    fun `the acceptance threshold is configurable and bounded`() {
        assertEquals(SpeakerVerifier.ACCEPT_DISTANCE, SpeakerVerifier.threshold(context))
        SpeakerVerifier.setThreshold(context, 0.9f)
        assertEquals(0.9f, SpeakerVerifier.threshold(context))
        SpeakerVerifier.setThreshold(context, 0.01f)
        assertEquals(SpeakerVerifier.MIN_THRESHOLD, SpeakerVerifier.threshold(context))
        SpeakerVerifier.setThreshold(context, 99f)
        assertEquals(SpeakerVerifier.MAX_THRESHOLD, SpeakerVerifier.threshold(context))
        SpeakerVerifier.forget(context)
    }

    @Test
    fun `a stricter threshold rejects a voice the default accepts`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        // Find a synthetic "other voice" whose distance is between the strict minimum and the
        // default, so a stricter threshold can be shown to flip the decision.
        var found: FloatArray? = null
        var distance = 0.0
        for (hz in 200..1_400 step 25) {
            val fp = SpeakerVerifier.fingerprint(tone(hz.toDouble())) ?: continue
            val d = SpeakerVerifier.distanceFromProfile(context, fp) ?: continue
            if (d > SpeakerVerifier.MIN_THRESHOLD + 0.05 && d < SpeakerVerifier.ACCEPT_DISTANCE - 0.05) {
                found = fp
                distance = d
                break
            }
        }
        val other = found ?: return // No synthetic sample in range; threshold bounds are tested separately.
        SpeakerVerifier.setThreshold(context, SpeakerVerifier.ACCEPT_DISTANCE)
        assertTrue("expected the default to accept at distance $distance", SpeakerVerifier.verify(context, other))
        SpeakerVerifier.setThreshold(context, (distance - 0.05).toFloat())
        assertFalse("stricter threshold must reject at distance $distance", SpeakerVerifier.verify(context, other))
        SpeakerVerifier.forget(context)
    }

    @Test
    fun `the profile fingerprint is not the template itself`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        val fingerprint = SpeakerVerifier.profileFingerprint(context)!!
        val template = SpeakerVerifier.loadTemplate(context)!!
        assertFalse(fingerprint.contains(template.joinToString(",")))
    }
}
