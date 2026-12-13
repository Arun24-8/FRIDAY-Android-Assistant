package com.jarvis.assistant.reminder

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixed "now": Monday 8 December 2025, 10:00 in a fixed zone, so these tests do not
 * depend on the machine's timezone or the day they run.
 */
class ReminderTimeParserTest {
    private val zoneTime = TimeZone.getTimeZone("Asia/Kolkata")
    private val now: Long = at(2025, Calendar.DECEMBER, 8, 10, 0)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(zoneTime).apply {
            clear()
            set(year, month, day, hour, minute, 0)
        }.timeInMillis

    private fun resolved(phrase: String): Long {
        val result = ReminderTimeParser.resolve(phrase, now, zoneTime)
        assertTrue("Expected a resolved time for '$phrase' but got $result", result is ReminderTimeResult.Resolved)
        return (result as ReminderTimeResult.Resolved).epochMillis
    }

    private fun question(phrase: String): String {
        val result = ReminderTimeParser.resolve(phrase, now, zoneTime)
        assertTrue("Expected a question for '$phrase' but got $result", result is ReminderTimeResult.NeedsClarification)
        return (result as ReminderTimeResult.NeedsClarification).question
    }

    @Test
    fun `12 hour pm converts to 24 hour`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 0), resolved("at 5 pm"))
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 30), resolved("at 5:30 pm"))
        assertEquals(at(2025, Calendar.DECEMBER, 8, 19, 30), resolved("at 7:30 pm"))
    }

    @Test
    fun `12 hour am converts to 24 hour and noon and midnight are correct`() {
        assertEquals(at(2025, Calendar.DECEMBER, 9, 8, 0), resolved("tomorrow at 8 am"))
        assertEquals(at(2025, Calendar.DECEMBER, 9, 0, 0), resolved("tomorrow at 12 am"))
        assertEquals(at(2025, Calendar.DECEMBER, 9, 12, 0), resolved("tomorrow at 12 pm"))
    }

    @Test
    fun `24 hour time is used literally`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 19, 30), resolved("at 19:30"))
        assertEquals(at(2025, Calendar.DECEMBER, 8, 20, 0), resolved("at 20:00"))
    }

    @Test
    fun `tomorrow shifts the date`() {
        assertEquals(at(2025, Calendar.DECEMBER, 9, 8, 0), resolved("tomorrow at 8 am"))
        assertEquals(at(2025, Calendar.DECEMBER, 10, 8, 0), resolved("day after tomorrow at 8 am"))
    }

    @Test
    fun `spoken hours and minutes`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 18, 45), resolved("at six forty five pm"))
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 30), resolved("at half past five pm"))
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 45), resolved("at quarter to six pm"))
        assertEquals(at(2025, Calendar.DECEMBER, 8, 17, 15), resolved("at quarter past five pm"))
    }

    @Test
    fun `morning and evening words decide AM and PM`() {
        assertEquals(at(2025, Calendar.DECEMBER, 8, 19, 0), resolved("at 7 in the evening"))
        assertEquals(at(2025, Calendar.DECEMBER, 9, 7, 0), resolved("tomorrow at 7 in the morning"))
    }

    @Test
    fun `a past bare hour without AM PM rolls to tomorrow`() {
        // 10:00 now, so "at 8" means 8 tomorrow morning.
        assertEquals(at(2025, Calendar.DECEMBER, 9, 8, 0), resolved("at 8"))
    }

    @Test
    fun `a past time pinned to today asks instead of guessing`() {
        // "today" pins the date, so a passed time is genuinely inconsistent.
        assertTrue(question("today at 8 am").contains("already passed"))
    }

    @Test
    fun `a passed time with no day word moves to tomorrow`() {
        // The user named a clock time, not a date: the next 8 AM is tomorrow.
        assertTrue(
            "expected a resolved time, got ${ReminderTimeParser.resolve("at 8 am", now, zoneTime)}",
            ReminderTimeParser.resolve("at 8 am", now, zoneTime) is ReminderTimeResult.Resolved,
        )
    }

    @Test
    fun `invalid 12 hour values are reported`() {
        assertTrue(ReminderTimeParser.resolve("at 13 pm", now, zoneTime) is ReminderTimeResult.Invalid)
        assertTrue(ReminderTimeParser.resolve("at 8:75 pm", now, zoneTime) is ReminderTimeResult.Invalid)
    }

    @Test
    fun `missing time asks for a time`() {
        assertTrue(question("tomorrow morning").contains("What time"))
        assertTrue(question("").contains("What time"))
    }

    @Test
    fun `named day resolves to the next occurrence`() {
        // Monday 8 December; the next Wednesday is 10 December.
        assertEquals(at(2025, Calendar.DECEMBER, 10, 9, 0), resolved("on wednesday at 9 am"))
    }

    @Test
    fun `description names tomorrow when the reminder is not today`() {
        val tomorrow = ReminderTimeParser.resolve("tomorrow at 8 am", now, zoneTime)
            as ReminderTimeResult.Resolved
        assertTrue(tomorrow.description.startsWith("tomorrow at 8:00"))
    }

    @Test
    fun `mentionsDay and looksLikeTime distinguish the two halves`() {
        assertTrue(ReminderTimeParser.mentionsDay("tomorrow morning"))
        assertTrue(ReminderTimeParser.looksLikeTime("tomorrow at 8 am"))
        assertTrue(!ReminderTimeParser.looksLikeTime("tomorrow morning"))
    }

    @Test
    fun `midnight does not roll a morning time backwards`() {
        val fiveAmNow = at(2025, Calendar.DECEMBER, 8, 0, 5)
        val result = ReminderTimeParser.resolve("at 5 am", fiveAmNow, zoneTime)
        assertEquals(at(2025, Calendar.DECEMBER, 8, 5, 0), (result as ReminderTimeResult.Resolved).epochMillis)
    }
}
