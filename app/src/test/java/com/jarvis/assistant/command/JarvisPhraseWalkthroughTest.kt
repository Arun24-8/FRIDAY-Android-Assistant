package com.jarvis.assistant.command

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phrases JARVIS receives from speech recognition, end to end through the parser. */
class JarvisPhraseWalkthroughTest {
    private val parser = CommandParser()

    private fun describe(text: String): String = when (val r = parser.parse(text)) {
        is CommandParseResult.Action -> "ACTION ${r.command}"
        is CommandParseResult.Clarification -> "CLARIFY ${r.message}"
        CommandParseResult.Conversation -> "CONVERSATION"
    }

    @Test
    fun walkthroughPhrases() {
        val phrases = listOf(
            "Set alarm for 8 AM",
            "set alarm for 8",
            "Set an alarm for 8 pm",
            "Set a timer for five minutes",
            "Call Amma",
            "Send a message to Amma saying I am late",
            "Open Messages",
            "How are you",
        )
        phrases.forEach { println("$it  =>  ${describe(it)}") }
        assertEquals("ACTION SetAlarm(hour=8, minute=0, dayOffset=null)", describe("Set alarm for 8 AM"))
        assertTrue(describe("Call Amma").startsWith("ACTION CallContact"))
    }
}
