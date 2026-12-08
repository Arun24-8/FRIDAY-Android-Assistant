package com.jarvis.assistant.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchTest {
    @Test
    fun `parser extracts result snippets and unwraps official redirect links`() {
        val html = """
            <div class="result">
              <a class="result__a" href="https://example.com/solar">Solar energy</a>
              <a class="result__snippet">Solar energy comes from sunlight.</a>
            </div>
            <div class="result">
              <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fscience.example%2Fclimate&amp;rut=abc">Climate science</a>
              <a class="result__snippet">Researchers report updated climate data.</a>
            </div>
            <div class="result">
              <a class="result__a" href="javascript:alert(1)">Unsafe result</a>
              <a class="result__snippet">This result must be discarded.</a>
            </div>
        """.trimIndent()

        val results = DuckDuckGoHtmlParser.parse(html)

        assertEquals(2, results.size)
        assertEquals("Solar energy", results[0].title)
        assertEquals("https://example.com/solar", results[0].url)
        assertEquals("https://science.example/climate", results[1].url)
    }

    @Test
    fun `parser normalizes snippets and limits the number of sources`() {
        val html = (1..4).joinToString("") { index ->
            """
                <div class="result">
                  <a class="result__a" href="https://example.com/$index">  Result   $index </a>
                  <a class="result__snippet"> Useful   detail $index </a>
                </div>
            """.trimIndent()
        }

        val results = DuckDuckGoHtmlParser.parse(html, maxResults = 2)

        assertEquals(2, results.size)
        assertEquals("Useful detail 1", results.first().snippet)
    }

    @Test
    fun `answer contains only extracted snippets and opens with source links`() {
        val answer = WebSearchAnswerComposer.compose(
            listOf(
                WebSearchResult(
                    title = "Example",
                    snippet = "Published figures report 42 units.",
                    url = "https://example.com/report",
                ),
            ),
        )!!

        assertEquals("Published figures report 42 units.", answer.summary)
        assertTrue(answer.conversationText().contains("Source: Example | https://example.com/report"))
        assertFalse(answer.spokenSummary.contains("https://"))
    }

    @Test
    fun `empty search results do not produce an invented answer`() {
        assertNull(WebSearchAnswerComposer.compose(emptyList()))
        assertNull(
            WebSearchAnswerComposer.compose(
                listOf(WebSearchResult("A title", "", "https://example.com")),
            ),
        )
    }
}
