package com.jarvis.assistant.command

import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alarms and reminders must never be confused.
 *
 * "Wake me up at 6 AM" and "set an alarm for 7 AM" are alarms; "remind me at 11 AM about my
 * exam" is a reminder. The two grammars are separate, so these tests pin which one wins.
 */
class AlarmVersusReminderTest {
    private fun parserAt(hour: Int, minute: Int): CommandParser {
        val zone = ZoneId.of("Asia/Kolkata")
        val now = LocalDateTime.of(2025, 12, 8, hour, minute).atZone(zone).toInstant().toEpochMilli()
        return CommandParser(clock = { now }, timeZone = { TimeZone.getTimeZone(zone) })
    }

    private fun command(text: String, atHour: Int = 10, atMinute: Int = 0): AssistantCommand {
        val result = parserAt(atHour, atMinute).parse("friday $text")
        return (result as CommandParseResult.Action).command
    }

    @Test
    fun `wake me up is an alarm, never a reminder`() {
        assertEquals(AssistantCommand.SetAlarm(6, 0), command("wake me up at 6 AM"))
        assertEquals(AssistantCommand.SetAlarm(6, 0), command("wake me at 6 am"))
    }

    @Test
    fun `set an alarm is an alarm`() {
        assertEquals(AssistantCommand.SetAlarm(7, 0), command("set an alarm for 7 AM"))
    }

    @Test
    fun `remind me about is a reminder`() {
        val result = command("remind me at 11 AM about my exam", 10, 0)
        assertEquals(AssistantCommand.SetReminderAt::class, result::class)
    }

    @Test
    fun `remind me tomorrow to study is a reminder request that asks for a time`() {
        // No clock time was given, so FRIDAY must ask rather than invent one.
        val result = parserAt(10, 0).parse("friday remind me tomorrow to study")
        assertTrue("got: $result", result is CommandParseResult.Clarification)
    }

    @Test
    fun `remind me tomorrow at 8 to study is a reminder`() {
        val result = command("remind me tomorrow at 8 AM to study", 10, 0)
        assertEquals(AssistantCommand.SetReminderAt::class, result::class)
    }
}
