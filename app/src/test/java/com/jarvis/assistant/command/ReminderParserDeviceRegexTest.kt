package com.jarvis.assistant.command

import android.content.Context
import com.jarvis.assistant.reminder.ReminderTimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Parses the reminder sentences using **Android's** regex engine.
 *
 * The plain JVM tests run on the JDK's regex implementation, which accepts constructs that
 * Android's ICU engine rejects. A pattern such as `[\w:]` threw
 * `PatternSyntaxException: Incorrect Unicode property` on a vivo device and crashed FRIDAY at
 * startup while every JVM test passed. Running the parser under Robolectric catches that.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderParserDeviceRegexTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val phrases = listOf(
        "friday set a reminder at 5 PM for TCS exam",
        "friday remind me at 5 PM about my TCS exam",
        "friday remind me tomorrow at 8 AM to study",
        "friday remind me at 7:30 PM to call my friend",
        "friday set a reminder for tomorrow morning",
        "friday remind me at 19:30 about dinner",
        "friday remind me at 8 about standup",
        "friday remind me at 8 o'clock in the morning",
        "friday remind me at half past five pm",
        "friday remind me at 20:30 about dinner",
        "friday show my reminders",
        "friday cancel my TCS exam reminder",
        "friday set alarm for 8 AM",
        "friday set another alarm for 9:30 AM",
        "friday delete my 8 AM alarm",
        "friday cancel the alarm at 9:30 PM",
        "friday delete all my alarms",
        "friday list my alarms",
        "friday remind me to drink water",
    )

    @Test
    fun `constructing the parser works on Android`() {
        // This is the exact construction that crashed on the device.
        assertTrue(CommandParser() is CommandParser)
    }

    @Test
    fun `every reminder phrase parses without a regex exception`() {
        val parser = CommandParser()
        for (phrase in phrases) {
            // Any PatternSyntaxException propagates and fails the test with the phrase name.
            val result = parser.parse(phrase)
            assertTrue("'$phrase' produced $result", result is CommandParseResult.Action ||
                result is CommandParseResult.Clarification ||
                result is CommandParseResult.Conversation)
        }
    }

    @Test
    fun `the reference sentence still resolves the title and time`() {
        // Fixed clock: Monday 8 December 2025, 10:00 Asia/Kolkata, so "5 PM" is still ahead and
        // the expected instant does not depend on when this test happens to run.
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val now = java.time.LocalDateTime.of(2025, 12, 8, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val parser = CommandParser(clock = { now }, timeZone = { java.util.TimeZone.getTimeZone(zone) })
        val result = parser.parse("friday set a reminder at 5 PM for TCS exam")
        assertTrue("got: $result", result is CommandParseResult.Action)
        val command = (result as CommandParseResult.Action).command
        assertTrue("got: $command", command is AssistantCommand.SetReminderAt)
        assertEquals("tcs exam", (command as AssistantCommand.SetReminderAt).title)
        assertEquals(
            java.time.LocalDateTime.of(2025, 12, 8, 17, 0).atZone(zone).toInstant().toEpochMilli(),
            command.scheduledAt,
        )
    }

    @Test
    fun `time parsing itself is safe on Android`() {
        for (phrase in listOf("at 5 pm", "19:30", "tomorrow morning", "at 8", "half past five pm")) {
            ReminderTimeParser.resolve(phrase)
        }
    }

    /**
     * The exact sentence spoken into FRIDAY on the vivo I2304. It reached the web-search
     * fallback instead of creating a reminder, which is what this test pins down.
     */
    @Test
    fun `the sentence spoken on the device creates a reminder, not a search`() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val now = java.time.LocalDateTime.of(2025, 12, 8, 22, 0).atZone(zone).toInstant().toEpochMilli()
        val parser = CommandParser(clock = { now }, timeZone = { java.util.TimeZone.getTimeZone(zone) })

        for (spoken in listOf(
            "remind me at 11:30 PM about TCS exam",
            "remind me for 11:30 PM about TCS exam",
            "remind me to study at 11:30 PM",
            "remind me at 11:30 PM for TCS exam",
        )) {
            val result = parser.parse(spoken)
            assertTrue("'$spoken' fell through to $result", result is CommandParseResult.Action)
            val command = (result as CommandParseResult.Action).command
            assertTrue("'$spoken' produced $command", command is AssistantCommand.SetReminderAt)
        }
    }

    @Test
    fun `the wake word gate does not throw on Android`() {
        assertTrue(com.jarvis.assistant.voice.WakeWordKeywords.isAccepted("@FRIDAY"))
        assertTrue(!com.jarvis.assistant.voice.WakeWordKeywords.isAccepted("hey friday"))
    }
}
