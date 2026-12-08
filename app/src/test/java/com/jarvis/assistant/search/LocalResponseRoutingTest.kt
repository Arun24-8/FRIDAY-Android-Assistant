package com.jarvis.assistant.search

import com.jarvis.assistant.data.repository.LocalResponseProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalResponseRoutingTest {
    private val responses = LocalResponseProvider()

    @Test
    fun `known greetings and device time stay local`() {
        assertEquals(
            "Hello. What would you like me to do?",
            responses.respondToKnown("Hello!"),
        )
        assertEquals(
            "I'm FRIDAY, your personal assistant.",
            responses.respondToKnown("Who are you?"),
        )
        assertTrue(responses.respondToKnown("what time is it").orEmpty().startsWith("It is "))
    }

    @Test
    fun `general and current information questions are routed to web search`() {
        assertNull(responses.respondToKnown("What is the capital of France?"))
        assertNull(responses.respondToKnown("What is the latest electric vehicle news?"))
        assertNull(responses.respondToKnown("What time did the Apollo mission launch?"))
    }
}
