package com.jarvis.assistant.command

import com.jarvis.assistant.data.repository.LocalResponseProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {
    private val parser = CommandParser()

    private fun action(text: String): AssistantCommand {
        val result = parser.parse(text)
        assertTrue("Expected an action for '$text' but got $result", result is CommandParseResult.Action)
        return (result as CommandParseResult.Action).command
    }

    private fun clarification(text: String): String {
        val result = parser.parse(text)
        assertTrue("Expected clarification for '$text' but got $result", result is CommandParseResult.Clarification)
        return (result as CommandParseResult.Clarification).message
    }

    @Test
    fun `alarm with numeric hour and AM`() {
        assertEquals(AssistantCommand.SetAlarm(8, 0), action("Set alarm for 8 AM"))
    }

    @Test
    fun `alarm accepts spoken words and punctuation`() {
        assertEquals(AssistantCommand.SetAlarm(6, 45), action("Set an alarm for six forty-five AM."))
    }

    @Test
    fun `alarm with PM converts to 24 hour time`() {
        assertEquals(AssistantCommand.SetAlarm(20, 30), action("set alarm for 8 30 pm"))
    }

    @Test
    fun `alarm with 24 hour clock`() {
        assertEquals(AssistantCommand.SetAlarm(20, 30), action("set an alarm for 20:30"))
    }

    @Test
    fun `wake me phrase is treated as an alarm`() {
        assertEquals(AssistantCommand.SetAlarm(7, 15), action("wake me at 7:15 am"))
    }

    @Test
    fun `ambiguous hour without am pm uses that hour`() {
        assertEquals(AssistantCommand.SetAlarm(8, 0), action("Set alarm for 8"))
    }

    @Test
    fun `alarm with o clock and in the morning`() {
        assertEquals(AssistantCommand.SetAlarm(7, 0), action("set alarm for 7 o'clock in the morning"))
    }

    @Test
    fun `call a contact`() {
        assertEquals(AssistantCommand.CallContact("amma"), action("Call Amma"))
    }

    @Test
    fun `call me amma ignores the filler me`() {
        assertEquals(AssistantCommand.CallContact("amma"), action("Call me Amma"))
    }

    @Test
    fun `call to a contact`() {
        assertEquals(AssistantCommand.CallContact("amma"), action("call to amma"))
    }

    @Test
    fun `call me alone asks who`() {
        assertTrue(clarification("call me").contains("Who"))
    }

    @Test
    fun `call mother maps to mom`() {
        assertEquals(AssistantCommand.CallContact("mom"), action("call my mother"))
    }

    @Test
    fun `message with body`() {
        assertEquals(
            AssistantCommand.MessageContact("amma", "I am late"),
            action("send a message to Amma saying I am late"),
        )
    }

    @Test
    fun `message without body`() {
        assertEquals(AssistantCommand.MessageContact("ramu", ""), action("message Ramu"))
    }

    @Test
    fun `invalid hour is rejected`() {
        assertTrue(clarification("Set alarm for 13:00 pm").contains("valid time"))
    }

    @Test
    fun `invalid minutes are rejected`() {
        assertTrue(clarification("Set alarm for 08:75").contains("valid time"))
    }

    @Test
    fun `alarm without time asks for a time`() {
        assertTrue(clarification("Set alarm").contains("time"))
    }

    @Test
    fun `timer with minutes`() {
        assertEquals(AssistantCommand.SetTimer(300), action("Set a timer for five minutes"))
    }

    @Test
    fun `timer with hours and minutes`() {
        assertEquals(AssistantCommand.SetTimer(4200), action("set a timer for one hour and ten minutes"))
    }

    @Test
    fun `timer with seconds`() {
        assertEquals(AssistantCommand.SetTimer(90), action("start timer for 90 seconds"))
    }

    @Test
    fun `timer without duration asks for a duration`() {
        assertTrue(clarification("Set a timer").contains("duration"))
    }

    @Test
    fun `timer with unsupported duration word is rejected`() {
        assertTrue(clarification("Set a timer for half an hour").contains("duration"))
    }

    @Test
    fun `open application`() {
        assertEquals(AssistantCommand.OpenApp("spotify"), action("Open Spotify"))
    }

    @Test
    fun `launch application`() {
        assertEquals(AssistantCommand.OpenApp("whatsapp"), action("launch whatsapp"))
    }

    @Test
    fun `open without name asks for a name`() {
        assertTrue(clarification("open").contains("application"))
    }

    @Test
    fun `wake word prefix is stripped`() {
        assertEquals(AssistantCommand.OpenApp("youtube"), action("hey friday open youtube"))
        assertEquals(AssistantCommand.SetAlarm(8, 0), action("friday set an alarm for 8 am"))
    }

    @Test
    fun `flashlight on and off`() {
        assertEquals(AssistantCommand.Flashlight(true), action("turn on the flashlight"))
        assertEquals(AssistantCommand.Flashlight(false), action("turn off the flashlight"))
    }

    @Test
    fun `volume set`() {
        assertEquals(AssistantCommand.Volume(60), action("set volume to 60"))
        assertTrue(clarification("set volume to 150").contains("0 and 100"))
    }

    @Test
    fun `volume up and mute`() {
        assertEquals(AssistantCommand.VolumeAdjust(true), action("increase volume"))
        assertEquals(AssistantCommand.Mute, action("mute"))
    }

    @Test
    fun `battery time and date`() {
        assertEquals(AssistantCommand.Battery, action("battery level"))
        assertEquals(AssistantCommand.TellTime, action("what is the time"))
        assertEquals(AssistantCommand.TellDate, action("what's the date"))
    }

    @Test
    fun `list apps and settings`() {
        assertEquals(AssistantCommand.ListApps, action("list my apps"))
        assertEquals(AssistantCommand.OpenSettings("wifi"), action("open wifi settings"))
    }

    @Test
    fun `web search`() {
        assertEquals(AssistantCommand.WebSearch("weather today"), action("search for weather today"))
    }

    @Test
    fun `relative reminder supports minutes and hours`() {
        assertEquals(
            AssistantCommand.SetReminder("take a break", 10 * 60_000L),
            action("Remind me to take a break in 10 minutes"),
        )
        assertEquals(
            AssistantCommand.SetReminder("call mom", 2 * 60 * 60_000L),
            action("set a reminder to call mom in two hours"),
        )
    }

    @Test
    fun `reminder list and cancellation commands parse`() {
        assertEquals(AssistantCommand.ListReminders, action("list my reminders"))
        assertEquals(AssistantCommand.CancelReminder(42), action("cancel reminder 42"))
    }

    @Test
    fun `incomplete reminder asks for a time instead of becoming a conversation`() {
        assertTrue(clarification("remind me to drink water").contains("when", ignoreCase = true))
    }

    @Test
    fun `open with article`() {
        assertEquals(AssistantCommand.OpenApp("messages"), action("open the messages"))
    }

    @Test
    fun `power commands explain the Android restriction`() {
        assertTrue(clarification("turn off my phone").contains("power"))
        assertTrue(clarification("reboot").contains("power"))
        assertTrue(clarification("mute the phone").contains("Do Not Disturb"))
    }

    @Test
    fun `message with whatsapp suffix and stray filler`() {
        assertEquals(
            AssistantCommand.MessageContact("amma", "hello"),
            action("send a message i to amma in whatsapp saying hello"),
        )
    }

    @Test
    fun `message recipient is cleaned of filler words`() {
        assertEquals(
            AssistantCommand.MessageContact("ramu", ""),
            action("send a message to my ramu in whatsapp"),
        )
    }

    @Test
    fun `call recipient is cleaned`() {
        assertEquals(AssistantCommand.CallContact("amma"), action("call to my amma"))
    }

    @Test
    fun `open and send compound runs both actions`() {
        val result = parser.parse("open whatsapp and send a message to amma saying I am late")
        assertTrue(result is CommandParseResult.Action)
        val command = (result as CommandParseResult.Action).command
        assertTrue(command is AssistantCommand.OpenAppThen)
        command as AssistantCommand.OpenAppThen
        assertEquals("whatsapp", command.name)
        assertTrue(command.then is AssistantCommand.MessageContact)
    }

    @Test
    fun `ordinary conversation stays conversational`() {
        assertEquals(CommandParseResult.Conversation, parser.parse("How are you"))
    }

    @Test
    fun `command is parsed before conversational fallback`() {
        val processor = CommandProcessor(LocalResponseProvider())
        assertTrue(processor.parse("Set a timer for two minutes") is CommandParseResult.Action)
        assertFalse(processor.conversationalResponse("How are you").contains("I heard you say"))
    }
}
