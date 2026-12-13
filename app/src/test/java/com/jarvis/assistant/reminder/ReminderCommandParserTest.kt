package com.jarvis.assistant.reminder

import com.jarvis.assistant.command.AssistantCommand
import com.jarvis.assistant.command.CommandParseResult
import com.jarvis.assistant.command.CommandParser
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end parsing of the reminder sentences from the feature request. A fixed clock
 * (Monday 8 December 2025, 10:00 Asia/Kolkata) keeps every expected date deterministic.
 *
 * [ReminderCommandParser] takes `nowMillis`/`TimeZone` suppliers, so these tests inject the
 * fixed instant instead of reading the machine clock.
 */
class ReminderCommandParserTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2025, 12, 8, 10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun parser(): CommandParser = CommandParser(clock = { now }, timeZone = { java.util.TimeZone.getTimeZone(zone) })

    private fun action(text: String): AssistantCommand {
        val result = parser().parse("friday $text")
        assertTrue("Expected an action for '$text' but got $result", result is CommandParseResult.Action)
        return (result as CommandParseResult.Action).command
    }

    private fun clarification(text: String): String {
        val result = parser().parse("friday $text")
        assertTrue("Expected a clarification for '$text' but got $result", result is CommandParseResult.Clarification)
        return (result as CommandParseResult.Clarification).message
    }

    @Test
    fun `the reference sentence extracts title and time`() {
        val command = action("set a reminder at 5 PM for TCS exam")
        assertTrue(command is AssistantCommand.SetReminderAt)
        command as AssistantCommand.SetReminderAt
        assertEquals("tcs exam", command.title)
        assertEquals(
            LocalDateTime.of(2025, 12, 8, 17, 0).atZone(zone).toInstant().toEpochMilli(),
            command.scheduledAt,
        )
        assertTrue(command.whenText.contains("5:00 PM"))
    }

    @Test
    fun `remind me about my X`() {
        val command = action("remind me at 5 PM about my TCS exam") as AssistantCommand.SetReminderAt
        assertEquals("tcs exam", command.title)
    }

    @Test
    fun `tomorrow keeps the title separate from the time`() {
        val command = action("remind me tomorrow at 8 AM to study") as AssistantCommand.SetReminderAt
        assertEquals("study", command.title)
        assertEquals(
            LocalDateTime.of(2025, 12, 9, 8, 0).atZone(zone).toInstant().toEpochMilli(),
            command.scheduledAt,
        )
    }

    @Test
    fun `half past seven in the evening`() {
        val command = action("remind me at 7:30 PM to call my friend") as AssistantCommand.SetReminderAt
        assertEquals("call my friend", command.title)
        assertEquals(
            LocalDateTime.of(2025, 12, 8, 19, 30).atZone(zone).toInstant().toEpochMilli(),
            command.scheduledAt,
        )
    }

    @Test
    fun `a day with no clock time asks rather than guessing`() {
        // "tomorrow morning" names a day and a period but no hour: it must be clarified.
        val result = parser().parse("friday set a reminder for tomorrow morning")
        assertTrue(
            "expected a clarification but got $result",
            result is CommandParseResult.Clarification,
        )
        assertTrue(clarification("set a reminder for tomorrow morning").contains("what should I remind you about"))
        val tickets = clarification("remind me tomorrow to book tickets")
        assertTrue("got: $tickets", tickets.contains("What time"))
    }

    @Test
    fun `a passed time with no day word resolves to tomorrow`() {
        val command = action("remind me at 8 AM about breakfast") as AssistantCommand.SetReminderAt
        assertEquals(
            LocalDateTime.of(2025, 12, 9, 8, 0).atZone(zone).toInstant().toEpochMilli(),
            command.scheduledAt,
        )
        assertEquals("breakfast", command.title)
    }

    @Test
    fun `relative durations still work`() {
        assertEquals(
            AssistantCommand.SetReminder("take a break", 600_000L),
            action("remind me to take a break in 10 minutes"),
        )
        assertEquals(
            AssistantCommand.SetReminder("call mom", 25 * 60_000L),
            action("set a reminder to call mom in twenty five minutes"),
        )
    }

    @Test
    fun `listing reminders`() {
        assertEquals(AssistantCommand.ListReminders, action("show my reminders"))
        assertEquals(AssistantCommand.ListReminders, action("list reminders"))
    }

    @Test
    fun `cancelling by title`() {
        assertEquals(
            AssistantCommand.CancelReminderByTitle("tcs exam"),
            action("cancel my TCS exam reminder"),
        )
    }

    @Test
    fun `cancelling by number`() {
        assertEquals(AssistantCommand.CancelReminder(4L), action("cancel reminder 4"))
    }

    @Test
    fun `missing time asks for a time`() {
        // The plain "remind me to drink water" path now lives in ReminderCommandParserTest;
        // here the reminder request must never fall through to a plain conversation.
        val result = parser().parse("friday remind me to drink water")
        assertTrue("expected a clarification, got $result", result is CommandParseResult.Clarification)
    }
}
