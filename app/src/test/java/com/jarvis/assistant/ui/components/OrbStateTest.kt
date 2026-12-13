package com.jarvis.assistant.ui.components

import com.jarvis.assistant.ui.viewmodel.AssistantStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The orb must have exactly one visual state per assistant state, so the animation can never
 * keep pulsing after listening or speaking has ended (the "closed / inactive" requirement).
 */
class OrbStateTest {

    @Test
    fun `every assistant status maps to a distinct orb state`() {
        assertEquals(OrbState.IDLE, AssistantStatus.READY.toOrbState())
        assertEquals(OrbState.LISTENING, AssistantStatus.LISTENING.toOrbState())
        assertEquals(OrbState.PROCESSING, AssistantStatus.PROCESSING.toOrbState())
        assertEquals(OrbState.SPEAKING, AssistantStatus.SPEAKING.toOrbState())
    }

    @Test
    fun `returning to ready returns the orb to idle`() {
        // This is the transition that stops the listening/speaking animation.
        assertEquals(OrbState.IDLE, AssistantStatus.READY.toOrbState())
    }

    @Test
    fun `idle is not an animated listening state`() {
        assertNotEquals(OrbState.LISTENING, AssistantStatus.READY.toOrbState())
        assertNotEquals(OrbState.SPEAKING, AssistantStatus.READY.toOrbState())
    }

    @Test
    fun `all orb states are covered by the mapping`() {
        val mapped = AssistantStatus.entries.map { it.toOrbState() }.toSet()
        assertEquals(OrbState.entries.toSet(), mapped)
    }
}
