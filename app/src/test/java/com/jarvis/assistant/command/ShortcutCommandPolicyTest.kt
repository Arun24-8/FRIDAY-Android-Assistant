package com.jarvis.assistant.command

import com.jarvis.assistant.voice.ForegroundCommandPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The floating shortcut and background wake-word share [AssistantCommandRunner].
 *
 * These tests pin the split between "safe to complete with no screen" and "needs the Activity",
 * because getting it wrong would let a background command claim something it did not do, or
 * silently launch another app over whatever the user was doing.
 */
class ShortcutCommandPolicyTest {

    @Test
    fun `reminders are completed without the screen`() {
        val command = AssistantCommand.SetReminderAt("TCS exam", 0L, "5 PM")
        assertFalse(ForegroundCommandPolicy.requiresForeground(command))
    }

    @Test
    fun `alarms defer to the screen because they launch the Clock app`() {
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.SetAlarm(8, 0)))
    }

    @Test
    fun `opening another app defers to the screen`() {
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.OpenApp("whatsapp")))
    }

    @Test
    fun `calls and messages defer to the screen`() {
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.CallContact("amma")))
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.MessageContact("amma", "hi")))
    }

    @Test
    fun `device toggles defer to the screen`() {
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.Wifi(true)))
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.Bluetooth(true)))
        assertTrue(ForegroundCommandPolicy.requiresForeground(AssistantCommand.Flashlight(true)))
    }

    @Test
    fun `read-only answers are completed without the screen`() {
        assertFalse(ForegroundCommandPolicy.requiresForeground(AssistantCommand.Battery))
        assertFalse(ForegroundCommandPolicy.requiresForeground(AssistantCommand.TellTime))
        assertFalse(ForegroundCommandPolicy.requiresForeground(AssistantCommand.TellDate))
        assertFalse(ForegroundCommandPolicy.requiresForeground(AssistantCommand.ListReminders))
    }

    @Test
    fun `a reminder request never becomes a web search`() {
        // The parser is the real check: "set a reminder..." must yield an action, not Conversation.
        val parser = CommandParser(clock = { 0L })
        val parsed = parser.parse("set a reminder at 5 pm for my TCS exam")
        assertTrue("a reminder command must parse as an action", parsed is CommandParseResult.Action)
        val command = (parsed as CommandParseResult.Action).command
        assertTrue(
            "a reminder command must not fall through to a web search",
            command !is AssistantCommand.WebSearch,
        )
    }

    @Test
    fun `the speaker gate protects destructive and person-affecting commands only`() {
        assertTrue(com.jarvis.assistant.voice.SpeakerGate.isSensitive(AssistantCommand.SetAlarm(8, 0)))
        assertTrue(com.jarvis.assistant.voice.SpeakerGate.isSensitive(AssistantCommand.DeleteAllFridayAlarms))
        assertTrue(com.jarvis.assistant.voice.SpeakerGate.isSensitive(AssistantCommand.CallContact("amma")))
        assertFalse(com.jarvis.assistant.voice.SpeakerGate.isSensitive(AssistantCommand.Battery))
        assertFalse(com.jarvis.assistant.voice.SpeakerGate.isSensitive(AssistantCommand.TellTime))
    }

    @Test
    fun `every sensitive name matches a real command class`() {
        // A typo here would silently disable the owner check for a whole command type.
        val commandNames = listOf(
            AssistantCommand.SetAlarm(1, 1),
            AssistantCommand.CancelFridayAlarm(1, 1),
            AssistantCommand.DeleteAllFridayAlarms,
            AssistantCommand.SetReminder("study", 60_000L),
            AssistantCommand.SetReminderAt("study", 0L, "8 PM"),
            AssistantCommand.CancelReminder(1L),
            AssistantCommand.CancelReminderByTitle("study"),
            AssistantCommand.CallContact("a"),
            AssistantCommand.CallNumber("+100"),
            AssistantCommand.MessageContact("a", "b"),
            AssistantCommand.SetTimer(60),
            AssistantCommand.OpenApp("chrome"),
            AssistantCommand.OpenAppThen("chrome", AssistantCommand.Battery),
            AssistantCommand.OpenSettings("wifi"),
            AssistantCommand.Wifi(true),
            AssistantCommand.Bluetooth(true),
        ).mapNotNull { it::class.simpleName }

        com.jarvis.assistant.voice.SpeakerGate.SENSITIVE.forEach { name ->
            assertTrue("SpeakerGate.SENSITIVE contains '$name', which is not a command class", name in commandNames)
        }
    }
}
