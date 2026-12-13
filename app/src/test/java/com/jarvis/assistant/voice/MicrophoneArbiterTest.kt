package com.jarvis.assistant.voice

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The microphone is one device shared by three callers: background wake detection, the floating
 * shortcut, and Android's own foreground recognizer used by Tap & Speak.
 *
 * These tests pin the hand-off rules, because getting them wrong is exactly how a phone ends up
 * with a silent capture loop: two live `AudioRecord` instances where the second returns nothing.
 */
class MicrophoneArbiterTest {

    @After
    fun releaseEverything() {
        MicrophoneArbiter.release(Owner.SHORTCUT)
        MicrophoneArbiter.release(Owner.WAKE_WORD)
        MicrophoneArbiter.resumeAfterForegroundRecognition()
    }

    @Test
    fun `an idle arbiter grants the microphone`() {
        assertEquals(Owner.NONE, MicrophoneArbiter.status().owner)
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD, "test"))
        assertEquals(Owner.WAKE_WORD, MicrophoneArbiter.status().owner)
    }

    @Test
    fun `acquiring the same owner twice is idempotent`() {
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD))
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD))
        assertEquals(Owner.WAKE_WORD, MicrophoneArbiter.status().owner)
    }

    @Test
    fun `the shortcut preempts background wake detection`() {
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD))
        assertTrue(MicrophoneArbiter.acquire(Owner.SHORTCUT, "tapped"))
        val status = MicrophoneArbiter.status()
        assertEquals(Owner.SHORTCUT, status.owner)
        // Paused, not stopped: the service and its preference stay intact.
        assertTrue("wake-word detection must be reported as paused", status.wakeWordPaused)
    }

    @Test
    fun `background detection cannot take the microphone from the shortcut`() {
        assertTrue(MicrophoneArbiter.acquire(Owner.SHORTCUT))
        assertFalse(
            "background detection must wait rather than open a second AudioRecord",
            MicrophoneArbiter.acquire(Owner.WAKE_WORD),
        )
        assertEquals(Owner.SHORTCUT, MicrophoneArbiter.status().owner)
    }

    @Test
    fun `releasing the shortcut hands the microphone back cleanly`() {
        MicrophoneArbiter.acquire(Owner.SHORTCUT)
        MicrophoneArbiter.release(Owner.SHORTCUT)
        val status = MicrophoneArbiter.status()
        assertEquals(Owner.NONE, status.owner)
        assertFalse("with nobody holding it, detection is not paused", status.wakeWordPaused)
        assertNull(status.reason)
        assertTrue("background detection may acquire again", MicrophoneArbiter.acquire(Owner.WAKE_WORD))
    }

    @Test
    fun `releasing an owner that does not hold the microphone changes nothing`() {
        MicrophoneArbiter.acquire(Owner.SHORTCUT)
        MicrophoneArbiter.release(Owner.WAKE_WORD)
        assertEquals(Owner.SHORTCUT, MicrophoneArbiter.status().owner)
    }

    @Test
    fun `foreground recognition pauses everything and restores afterwards`() {
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD))
        assertTrue(MicrophoneArbiter.pauseForForegroundRecognition())
        val paused = MicrophoneArbiter.status()
        assertEquals(Owner.NONE, paused.owner)
        assertTrue(paused.wakeWordPaused)

        MicrophoneArbiter.resumeAfterForegroundRecognition()
        assertFalse(MicrophoneArbiter.status().wakeWordPaused)
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD))
    }

    @Test
    fun `pause for foreground recognition reports nothing to do when idle`() {
        assertFalse(MicrophoneArbiter.pauseForForegroundRecognition())
    }

    @Test
    fun `resume does not steal the microphone from an active owner`() {
        MicrophoneArbiter.acquire(Owner.SHORTCUT)
        MicrophoneArbiter.resumeAfterForegroundRecognition()
        assertEquals(
            "a late resume must not clear an active shortcut session",
            Owner.SHORTCUT,
            MicrophoneArbiter.status().owner,
        )
    }

    @Test
    fun `observers see every transition`() {
        val seen = mutableListOf<Owner>()
        val stop = MicrophoneArbiter.observe { seen += it.owner }
        MicrophoneArbiter.acquire(Owner.WAKE_WORD)
        MicrophoneArbiter.acquire(Owner.SHORTCUT)
        MicrophoneArbiter.release(Owner.SHORTCUT)
        stop()
        MicrophoneArbiter.acquire(Owner.WAKE_WORD)
        assertEquals(
            listOf(Owner.NONE, Owner.WAKE_WORD, Owner.SHORTCUT, Owner.NONE),
            seen,
        )
    }

    @Test
    fun `a holder is told when it loses the microphone`() {
        val notifications = mutableListOf<Owner>()
        MicrophoneArbiter.onPreempted(Owner.WAKE_WORD) { notifications += it }
        MicrophoneArbiter.acquire(Owner.WAKE_WORD)
        MicrophoneArbiter.acquire(Owner.SHORTCUT)
        assertEquals(listOf(Owner.SHORTCUT), notifications)
    }

    @Test
    fun `acquiring does not report wake word as paused for the wake word owner itself`() {
        // Regression: the service's arbiter observer saw Owner.WAKE_WORD while starting its own
        // capture and cancelled the loop it had just started. Detection died within ~20 ms on
        // the vivo I2304. The status must never look "paused" to the owner that holds it.
        assertTrue(MicrophoneArbiter.acquire(Owner.WAKE_WORD))
        val status = MicrophoneArbiter.status()
        assertEquals(Owner.WAKE_WORD, status.owner)
        assertFalse(
            "the wake-word owner must not see itself as paused",
            status.wakeWordPaused,
        )
    }

    @Test
    fun `only a different owner produces a preemption notification`() {
        val notifications = mutableListOf<Owner>()
        MicrophoneArbiter.onPreempted(Owner.WAKE_WORD) { notifications += it }
        // Re-acquiring the same owner (e.g. the loop restarting itself) must be silent.
        MicrophoneArbiter.acquire(Owner.WAKE_WORD)
        MicrophoneArbiter.acquire(Owner.WAKE_WORD)
        assertTrue("same-owner re-acquire must not notify", notifications.isEmpty())
    }
}
