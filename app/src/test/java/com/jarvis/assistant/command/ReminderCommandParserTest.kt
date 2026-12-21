package com.jarvis.assistant.command

import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reminder sentences the way Android's recognizer actually delivers them, end to end through
 * [CommandParser]. The parser clock is fixed to Monday 8 December 2025, 10:00 Asia/Kolkata so
 * every expected date is deterministic.
 */
class ReminderCommandParserTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val clock = Clock.fixed(
        LocalDateTime.of(2025, 12, 8, 10, 0).atZone(zone).toInstant(),
        zone,
    )

    private fun instantOf(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    /** The parser injects an epoch-millis clock, so adapt the java.time clock here. */
    private fun parser(): CommandParser = CommandParser(
        clock = { clock.millis() },
        timeZone = { TimeZone.getTimeZone(zone) },
    )

    private fun parse(text: String): CommandParseResult = parser().parse(text)

    private fun reminderAt(text: String): AssistantCommand.SetReminderAt {
        val result = parse(text)
        assertTrue("Expected a reminder action for '$text' but got $result", result is CommandParseResult.Action)
        val command = (result as CommandParseResult.Action).command
        assertTrue("Expected SetReminderAt for '$text' but got $command", command is AssistantCommand.SetReminderAt)
        return command as AssistantCommand.SetReminderAt
    }

    private fun clarification(text: String): String {
        val result = parse(text)
        assertTrue("Expected a clarification for '$text' but got $result", result is CommandParseResult.Clarification)
        return (result as CommandParseResult.Clarification).message
    }

    @Test
    fun `the example command extracts title and 5 PM`() {
        val reminder = reminderAt("Friday, set a reminder at 5 PM for TCS exam.")
        assertEquals("tcs exam", reminder.title)
        assertEquals(instantOf(2025, 12, 8, 17, 0), reminder.scheduledAt)
        assertTrue(reminder.whenText.contains("5:00 PM"))
    }

    @Test
    fun `midnight crossing keeps the requested day`() {
        // 00:30 is tomorrow when said at 10:00; 23:30 is still today.
        assertEquals(instantOf(2025, 12, 9, 0, 30), reminderAt("remind me at 12:30 AM to sleep").scheduledAt)
        assertEquals(instantOf(2025, 12, 8, 23, 30), reminderAt("remind me at 11:30 PM to sleep").scheduledAt)
    }

    @Test
    fun `remind me about phrasing keeps only the title`() {
        assertEquals("tcs exam", reminderAt("Remind me at 5 PM about my TCS exam").title)
    }

    @Test
    fun `tomorrow at 8 am to study`() {
        val reminder = reminderAt("Remind me tomorrow at 8 AM to study")
        assertEquals("study", reminder.title)
        assertEquals(instantOf(2025, 12, 9, 8, 0), reminder.scheduledAt)
        assertTrue(reminder.whenText.contains("tomorrow"))
    }

    @Test
    fun `quarter past phrasing with am pm`() {
        val reminder = reminderAt("Remind me at 7:30 PM to call my friend")
        assertEquals("call my friend", reminder.title)
        assertEquals(instantOf(2025, 12, 8, 19, 30), reminder.scheduledAt)
    }

    @Test
    fun `24 hour time is honoured`() {
        assertEquals(instantOf(2025, 12, 8, 19, 30), reminderAt("remind me at 19:30 about dinner").scheduledAt)
    }

    @Test
    fun `tomorrow morning without a title asks what to remember`() {
        val question = clarification("Set a reminder for tomorrow morning")
        assertTrue(question, question.contains("what should I remind you about", ignoreCase = true))
    }

    @Test
    fun `a past time today silently moves to tomorrow`() {
        // 10:00 now and 8 AM today has already passed. A clock time with no day word means the
        // next occurrence, which is tomorrow, so no extra question is needed.
        val command = reminderAt("remind me at 8 AM about standup")
        assertEquals(
            LocalDateTime.of(2025, 12, 9, 8, 0).atZone(zone).toInstant().toEpochMilli(),
            command.scheduledAt,
        )
    }

    @Test
    fun `bare hour with no AM PM is never silently scheduled`() {
        val question = clarification("remind me at 8 about standup")
        assertTrue(question, question.isNotBlank())
    }

    @Test
    fun `a bare 12-hour clock time with no AM PM asks instead of guessing`() {
        // "7:30" with no period word could be morning or evening: clarify, never assume.
        val question = clarification("remind me at 7:30 to complete my assignment")
        assertTrue(question, question.contains("AM", ignoreCase = true) && question.contains("PM", ignoreCase = true))
    }

    @Test
    fun `a 24-hour clock time with no AM PM is used literally`() {
        val reminder = reminderAt("remind me at 18:30 to attend a meeting")
        assertEquals("attend a meeting", reminder.title)
        assertEquals(instantOf(2025, 12, 8, 18, 30), reminder.scheduledAt)
        // A zero-padded 24-hour time is also unambiguous and must not ask about AM/PM.
        val padded = reminderAt("remind me at 09:15 to study")
        assertEquals(instantOf(2025, 12, 9, 9, 15), padded.scheduledAt)
    }

    @Test
    fun `7 30 PM is never interpreted as 7 30 AM`() {
        val reminder = reminderAt("Friday, remind me at 7:30 PM to complete my assignment")
        assertEquals("complete my assignment", reminder.title)
        assertEquals(instantOf(2025, 12, 8, 19, 30), reminder.scheduledAt)
    }

    @Test
    fun `show reminders`() {
        assertEquals(
            AssistantCommand.ListReminders,
            (parse("Show my reminders") as CommandParseResult.Action).command,
        )
        assertEquals(
            AssistantCommand.ListReminders,
            (parse("list reminders") as CommandParseResult.Action).command,
        )
    }

    @Test
    fun `cancel by title is routed to title cancellation, not an alarm`() {
        assertEquals(
            AssistantCommand.CancelReminderByTitle("tcs exam"),
            (parse("Cancel my TCS exam reminder") as CommandParseResult.Action).command,
        )
    }

    @Test
    fun `relative reminders keep working`() {
        val command = (parse("Remind me to take a break in 10 minutes") as CommandParseResult.Action).command
        assertEquals(AssistantCommand.SetReminder("take a break", 600_000L), command)
    }

    @Test
    fun `delete my 8 AM alarm is an alarm deletion, not a reminder`() {
        assertEquals(
            AssistantCommand.CancelFridayAlarm(8, 0),
            (parse("Delete my 8 AM alarm") as CommandParseResult.Action).command,
        )
        assertEquals(
            AssistantCommand.CancelFridayAlarm(21, 30),
            (parse("cancel the alarm at 9:30 PM") as CommandParseResult.Action).command,
        )
    }

    @Test
    fun `delete all alarms maps to FRIDAY-only deletion`() {
        assertEquals(
            AssistantCommand.DeleteAllFridayAlarms,
            (parse("Delete all my alarms") as CommandParseResult.Action).command,
        )
    }

    @Test
    fun `list alarms maps to FRIDAY alarm listing`() {
        assertEquals(
            AssistantCommand.ListFridayAlarms,
            (parse("list my alarms") as CommandParseResult.Action).command,
        )
    }

    @Test
    fun `set another alarm parses the new time`() {
        assertEquals(
            AssistantCommand.SetAlarm(9, 30),
            (parse("Set another alarm for 9:30 AM") as CommandParseResult.Action).command,
        )
    }

    @Test
    fun `tomorrow survives alarm parsing and becomes a day`() {
        val command = (parse("set an alarm for tomorrow at 8 am") as CommandParseResult.Action).command
        assertEquals(AssistantCommand.SetAlarm(8, 0, dayOffset = 1), command)
    }
}
