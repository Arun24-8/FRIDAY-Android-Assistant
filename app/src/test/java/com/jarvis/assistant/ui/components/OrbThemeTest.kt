package com.jarvis.assistant.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The orb palette contract: the waiting orb is blue, every activated state is pink, and the
 * blue-to-pink transition is a real colour blend rather than a hard cut.
 *
 * The renderer itself is one shared function, so both the main orb and the floating shortcut
 * paint from the same palette; these tests pin that palette.
 */
class OrbThemeTest {

    @Test
    fun `only the idle state is blue and every active state is pink`() {
        assertEquals(OrbTheme.BLUE, OrbState.IDLE.theme())
        assertEquals(OrbTheme.PINK, OrbState.LISTENING.theme())
        assertEquals(OrbTheme.PINK, OrbState.PROCESSING.theme())
        assertEquals(OrbTheme.PINK, OrbState.SPEAKING.theme())
    }

    @Test
    fun `blue and pink palettes are distinct shades`() {
        assertNotEquals(OrbColors.primary(OrbTheme.BLUE), OrbColors.primary(OrbTheme.PINK))
        assertNotEquals(OrbColors.accent(OrbTheme.BLUE), OrbColors.accent(OrbTheme.PINK))
        assertNotEquals(OrbColors.core(OrbTheme.BLUE), OrbColors.core(OrbTheme.PINK))
    }

    @Test
    fun `blue palette is blue and cyan while pink is magenta and violet`() {
        // Blue primary has more blue than red; pink primary has more red than blue.
        val blue = OrbColors.primary(OrbTheme.BLUE)
        val pink = OrbColors.primary(OrbTheme.PINK)
        assertTrue("blue primary should be blue-dominant", blue.blue > blue.red)
        assertTrue("pink primary should be red-dominant", pink.red > pink.blue)
    }

    @Test
    fun `the waiting orb is visibly lit, not dark`() {
        assertTrue(OrbColors.brightness(OrbTheme.BLUE, OrbMotion.IDLE, 0f) >= 0.46f)
        // Active states are brighter than the waiting state at the same level.
        assertTrue(
            OrbColors.brightness(OrbTheme.PINK, OrbMotion.LISTENING, 0f) >
                OrbColors.brightness(OrbTheme.BLUE, OrbMotion.IDLE, 0f),
        )
    }

    @Test
    fun `the colour mix is a continuous blend from blue to pink`() {
        val start = lerp(
            OrbColors.primary(OrbTheme.BLUE),
            OrbColors.primary(OrbTheme.PINK),
            0f,
        )
        val mid = lerp(
            OrbColors.primary(OrbTheme.BLUE),
            OrbColors.primary(OrbTheme.PINK),
            0.5f,
        )
        val end = lerp(
            OrbColors.primary(OrbTheme.BLUE),
            OrbColors.primary(OrbTheme.PINK),
            1f,
        )
        assertEquals(OrbColors.primary(OrbTheme.BLUE), start)
        assertEquals(OrbColors.primary(OrbTheme.PINK), end)
        assertNotEquals(start, mid)
        assertNotEquals(end, mid)
    }

    @Test
    fun `float lerp clamps the fraction`() {
        assertEquals(10f, lerp(10f, 20f, -1f), 0.0001f)
        assertEquals(20f, lerp(10f, 20f, 5f), 0.0001f)
        assertEquals(15f, lerp(10f, 20f, 0.5f), 0.0001f)
    }

    @Test
    fun `the breathing clock stays in range`() {
        for (t in 0..200) {
            val b = breathAt(t.toFloat())
            assertTrue("breath out of range at t=$t: $b", b in 0f..1f)
        }
    }
}
