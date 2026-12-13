package com.jarvis.assistant.command

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression guard for reminder sentences that carry no time. Such a sentence must ask for the
 * missing time, never silently fall through to ordinary conversation (which would answer as if
 * the user had made small talk and no reminder would exist).
 */
class ReminderMissingTimeTest {
    private val parser = CommandParser()

    @Test
    fun `remind me to drink water asks for a time`() {
        val result = parser.parse("remind me to drink water")
        assertTrue("got: $result", result is CommandParseResult.Clarification)
        assertTrue("got: $result", (result as CommandParseResult.Clarification).message.contains("when", ignoreCase = true))
    }
}
