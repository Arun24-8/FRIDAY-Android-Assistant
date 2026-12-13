package com.jarvis.assistant.reminder

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The exact date/time rules from the feature request, with a fixed local clock.
 *
 * A requested clock time that has already passed today rolls to **tomorrow**, because the user
 * named a time of day and not a date. No reminder is ever scheduled in the past.
 */
class ReminderSchedulingRulesTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun resolveAt(
        phrase: String,
        hour: Int,
        minute: Int = 0,
    ): ReminderTimeResult {
        val now = LocalDateTime.of(2025, 12, 8, hour, minute).atZone(zone).toInstant().toEpochMilli()
        return ReminderTimeParser.resolve(phrase, now, TimeZone.getTimeZone(zone))
    }

    private fun resolvedAt(phrase: String, hour: Int, minute: Int = 0): LocalDateTime {
        val result = resolveAt(phrase, hour, minute)
        assertTrue("expected a resolved time for '$phrase' but got $result", result is ReminderTimeResult.Resolved)
        return LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli((result as ReminderTimeResult.Resolved).epochMillis),
            zone,
        )
    }

    @Test
    fun `a time later today stays today`() {
        // 10:00 now, "11 AM" is still ahead.
        assertEquals(LocalDateTime.of(2025, 12, 8, 11, 0), resolvedAt("at 11 AM", 10, 0))
    }

    @Test
    fun `a time earlier today moves to tomorrow`() {
        // 12:00 now, 11 AM has passed.
        assertEquals(LocalDateTime.of(2025, 12, 9, 11, 0), resolvedAt("at 11 AM", 12, 0))
    }

    @Test
    fun `a late-evening request moves to tomorrow morning`() {
        // 23:30 now.
        assertEquals(LocalDateTime.of(2025, 12, 9, 11, 0), resolvedAt("at 11 AM", 23, 30))
    }

    @Test
    fun `minutes are honoured`() {
        assertEquals(LocalDateTime.of(2025, 12, 8, 11, 30), resolvedAt("at 11:30 AM", 10, 0))
        assertEquals(LocalDateTime.of(2025, 12, 9, 11, 30), resolvedAt("at 11:30 AM", 12, 0))
    }

    @Test
    fun `24 hour format is honoured`() {
        assertEquals(LocalDateTime.of(2025, 12, 8, 23, 0), resolvedAt("at 23:00", 10, 0))
        assertEquals(LocalDateTime.of(2025, 12, 9, 23, 0), resolvedAt("at 23:00", 23, 30))
    }

    @Test
    fun `noon and midnight are distinct`() {
        assertEquals(LocalDateTime.of(2025, 12, 8, 12, 0), resolvedAt("at 12 PM", 10, 0))
        assertEquals(LocalDateTime.of(2025, 12, 9, 0, 0), resolvedAt("at 12 AM", 10, 0))
    }

    @Test
    fun `a time never resolves into the past`() {
        for (hour in 0..23) {
            val result = resolveAt("at ${hour.coerceIn(1, 12)} PM", hour, 45)
            if (result is ReminderTimeResult.Resolved) {
                val now = LocalDateTime.of(2025, 12, 8, hour, 45).atZone(zone).toInstant().toEpochMilli()
                assertTrue("resolved time must be in the future", result.epochMillis > now)
            }
        }
    }

    @Test
    fun `an explicit tomorrow is respected`() {
        assertEquals(LocalDateTime.of(2025, 12, 9, 8, 0), resolvedAt("tomorrow at 8 AM", 23, 30))
    }

    @Test
    fun `an explicit today that has passed asks instead of guessing`() {
        val result = resolveAt("today at 8 AM", 12, 0)
        assertTrue("got: $result", result is ReminderTimeResult.NeedsClarification)
    }
}
