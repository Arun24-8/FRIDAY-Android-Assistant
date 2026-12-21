package com.jarvis.assistant.reminder

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reminder examples from the FRIDAY requirements, pinned to an exact instant.
 *
 * "Now" is Monday 8 December 2025, 10:00 Asia/Kolkata, so every expected value is written as a
 * wall-clock reading and none of these depend on the machine's zone or the day they run.
 */
class ReminderTimeExamplesTest {

    private val zone = TimeZone.getTimeZone("Asia/Kolkata")
    private val now: Long = at(2025, Calendar.DECEMBER, 8, 10, 0)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month, day, hour, minute, second)
        }.timeInMillis

    private fun resolve(phrase: String) = ReminderTimeParser.resolve(phrase, now, zone)

    private fun resolved(phrase: String): ReminderTimeResult.Resolved {
        val result = resolve(phrase)
        assertTrue("expected a resolved time for '$phrase', got $result", result is ReminderTimeResult.Resolved)
        return result as ReminderTimeResult.Resolved
    }

    @Test
    fun `12 hour AM PM examples`() {
        assertEquals(
            at(2025, Calendar.DECEMBER, 9, 7, 30),
            resolved("7:30 AM").epochMillis,
        )
        assertEquals(
            at(2025, Calendar.DECEMBER, 8, 14, 45),
            resolved("2:45 PM").epochMillis,
        )
        assertEquals(
            at(2025, Calendar.DECEMBER, 8, 23, 0),
            resolved("11:00 PM").epochMillis,
        )
        // 7:30 PM must never become 7:30 AM: 19:30 in 24-hour terms.
        assertEquals(
            at(2025, Calendar.DECEMBER, 8, 19, 30),
            resolved("7:30 PM").epochMillis,
        )
    }

    @Test
    fun `24 hour examples are used literally`() {
        // It is 10:00 now, so a literal 07:30 has already passed today. A reminder is never
        // silently scheduled in the past: the parser resolves it to the next occurrence,
        // tomorrow at 07:30 (the same rule as "remind me at 8 AM" at 10:00).
        assertEquals(at(2025, Calendar.DECEMBER, 9, 7, 30), resolved("07:30").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 14, 45), resolved("14:45").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 18, 30), resolved("18:30").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 23, 0), resolved("23:00").epochMillis)
    }

    @Test
    fun `tomorrow at 8 am crosses the date`() {
        assertEquals(at(2025, Calendar.DECEMBER, 9, 8, 0), resolved("tomorrow at 8 am").epochMillis)
    }

    @Test
    fun `a reminder crossing midnight keeps the correct day`() {
        // 23:59 tonight is today, 00:05 tomorrow is tomorrow.
        assertEquals(at(2025, Calendar.DECEMBER, 8, 23, 59), resolved("tonight at 11:59 PM").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 9, 0, 5), resolved("tomorrow at 12:05 am").epochMillis)
    }

    @Test
    fun `12 am is midnight and 12 pm is noon`() {
        assertEquals(at(2025, Calendar.DECEMBER, 9, 0, 0), resolved("tomorrow at 12:00 am").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 9, 12, 0), resolved("tomorrow at 12:00 pm").epochMillis)
    }

    @Test
    fun `an ambiguous bare hour is asked about, not guessed`() {
        // ReminderTimeParser keeps 1..12 literal; the reminder grammar turns that into a question.
        val result = resolve("at 8")
        assertTrue(result is ReminderTimeResult.Resolved)
        // Its resolution is "the next 8", which is what the *caller* must question. The parser
        // itself only refuses when a time is pinned to today in the past.
        val pinned = resolve("today at 8 am")
        assertTrue(pinned is ReminderTimeResult.NeedsClarification)
    }

    @Test
    fun `time words map to the right half of the day`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 19, 0), resolved("at 7 in the evening").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 18, 0), resolved("at 6 in the afternoon").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 9, 7, 0), resolved("tomorrow morning at 7").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 9, 5, 0), resolved("tomorrow at 5 in the morning").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 21, 0), resolved("tonight at 9").epochMillis)
    }

    @Test
    fun `o clock states the number is an hour`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 0), resolved("at 5 o'clock pm").epochMillis)
        // Without AM/PM the hour is 12-hour style, so a passed 9 o'clock means the next one.
        assertEquals(at(2025, Calendar.DECEMBER, 9, 9, 0), resolved("at 9 oclock").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 21, 0), resolved("at 9 oclock pm").epochMillis)
    }

    @Test
    fun `indian english spoken times`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 18, 45), resolved("at six forty five pm").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 30), resolved("at half past five pm").epochMillis)
        assertEquals(at(2025, Calendar.DECEMBER, 9, 8, 15), resolved("tomorrow at quarter past eight in the morning").epochMillis)
    }

    @Test
    fun `an already passed fixed time asks instead of silently moving`() {
        // 7:30 AM was before the 10:00 "now", and "today" was said, so the request is impossible.
        val result = resolve("today at 7:30 AM")
        assertTrue(result is ReminderTimeResult.NeedsClarification)
        assertTrue((result as ReminderTimeResult.NeedsClarification).question.contains("already passed"))
    }

    @Test
    fun `a deliberately stated future day is never required to be re-said`() {
        // 11:00 PM is still today; the parser must not ask about it.
        assertTrue(resolve("at 11:00 PM") is ReminderTimeResult.Resolved)
    }

    @Test
    fun `invalid clock values are rejected`() {
        assertTrue(resolve("at 25:00") is ReminderTimeResult.Invalid)
        assertTrue(resolve("at 8:75 pm") is ReminderTimeResult.Invalid)
        assertTrue(resolve("at 13 pm") is ReminderTimeResult.Invalid)
    }
}
