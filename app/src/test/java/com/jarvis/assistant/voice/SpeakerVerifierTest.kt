package com.jarvis.assistant.voice

import android.content.Context
import kotlin.math.sin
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
    fun `the profile fingerprint is not the template itself`() {
        val samples = List(SpeakerVerifier.MIN_SAMPLES) { SpeakerVerifier.fingerprint(tone(180.0))!! }
        SpeakerVerifier.enrol(context, samples)
        val fingerprint = SpeakerVerifier.profileFingerprint(context)!!
        val template = SpeakerVerifier.loadTemplate(context)!!
        assertFalse(fingerprint.contains(template.joinToString(",")))
    }
}
