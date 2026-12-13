package com.jarvis.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wake word must remain exactly FRIDAY.
 *
 * These tests pin the contract that guards against false activation: whatever a keyword line
 * looks like, only FRIDAY is accepted, and the pronunciation variants are all FRIDAY.
 */
class WakeWordKeywordsTest {

    @Test
    fun `plain friday is accepted`() {
        assertTrue(WakeWordKeywords.isAccepted("FRIDAY"))
        assertTrue(WakeWordKeywords.isAccepted("friday"))
        assertTrue(WakeWordKeywords.isAccepted("Friday."))
    }

    @Test
    fun `sherpa markers are stripped before comparing`() {
        // The label form configured after "@" in keywords.txt.
        assertTrue(WakeWordKeywords.isAccepted("@FRIDAY"))
        // A decoded keyword carrying the word-boundary marker in front of the label.
        assertTrue(WakeWordKeywords.isAccepted("\u2581FRIDAY @FRIDAY"))
        // A decoded keyword consisting of token text only.
        assertTrue(WakeWordKeywords.isAccepted("\u2581F RI DAY"))
    }

    @Test
    fun `alternative wake phrases are rejected`() {
        listOf(
            "hey friday",
            "hello friday",
            "okay friday",
            "ok friday",
            "friday friday",
            "saturday",
            "fry day",
            "",
        ).forEach { phrase ->
            assertFalse("'$phrase' must not activate FRIDAY", WakeWordKeywords.isAccepted(phrase))
        }
    }

    @Test
    fun `every pronunciation variant is the same word friday`() {
        WakeWordKeywords.VARIANTS.forEach { variant ->
            val letters = variant.replace(" ", "")
            assertTrue("'$variant' should spell F R I/Y D A Y", letters.startsWith("F"))
            assertTrue("'$variant' should end with DAY", letters.endsWith("DAY") || letters.endsWith("DE"))
        }
    }

    @Test
    fun `the standard pronunciation is first so it stays the primary keyword`() {
        assertEquals("F RI DAY", WakeWordKeywords.VARIANTS.first())
    }

    @Test
    fun `variants are distinct token sequences`() {
        assertEquals(WakeWordKeywords.VARIANTS.size, WakeWordKeywords.VARIANTS.distinct().size)
        assertTrue(WakeWordKeywords.VARIANTS.size >= 3)
        assertNotEquals(
            WakeWordKeywords.EXPECTED_LINES.first(),
            WakeWordKeywords.EXPECTED_LINES.last(),
        )
    }
}
