package com.jarvis.assistant.search

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

data class WebSearchResult(
    val title: String,
    val snippet: String,
    val url: String,
)

data class WebSearchAnswer(
    val summary: String,
    val sources: List<WebSearchResult>,
) {
    val spokenSummary: String
        get() = "Here are the main points I found. $summary"

    fun conversationText(): String = buildString {
        append(summary)
        append("\n\nSources:")
        sources.forEach { source ->
            append("\nSource: ")
            append(source.title)
            append(" | ")
            append(source.url)
        }
    }
}

fun interface WebSearchClient {
    suspend fun search(query: String): List<WebSearchResult>
}

class DuckDuckGoSearchClient : WebSearchClient {
    override suspend fun search(query: String): List<WebSearchResult> =
        withContext(Dispatchers.IO) {
            val normalizedQuery = query.trim()
            if (normalizedQuery.isEmpty()) return@withContext emptyList()
            if (normalizedQuery.length > MAX_QUERY_LENGTH) {
                throw IOException("That search is too long. Please try a shorter question.")
            }

            val encodedQuery = URLEncoder.encode(normalizedQuery, Charsets.UTF_8.name())
            val connection = URL("$SEARCH_URL?q=$encodedQuery").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
                connection.readTimeout = READ_TIMEOUT_MILLIS
                connection.instanceFollowRedirects = true
                connection.useCaches = false
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "text/html")
                connection.setRequestProperty("User-Agent", USER_AGENT)

                val status = connection.responseCode
                if (status !in 200..299) {
                    throw IOException("The free web-search service returned HTTP $status.")
                }

                val html = connection.inputStream.use(::readLimited)
                val document = Jsoup.parse(html, SEARCH_BASE_URL)
                if (document.selectFirst(".anomaly-modal, input[name=captcha]") != null) {
                    throw IOException("The web-search service is temporarily unavailable. Try again later.")
                }
                DuckDuckGoHtmlParser.parse(html)
            } finally {
                connection.disconnect()
            }
        }

    private fun readLimited(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var totalBytes = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            totalBytes += count
            if (totalBytes > MAX_RESPONSE_BYTES) {
                throw IOException("The web-search response was unexpectedly large.")
            }
            output.write(buffer, 0, count)
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    private companion object {
        const val MAX_QUERY_LENGTH = 250
        const val MAX_RESPONSE_BYTES = 1_000_000
        const val CONNECT_TIMEOUT_MILLIS = 10_000
        const val READ_TIMEOUT_MILLIS = 15_000
        const val SEARCH_BASE_URL = "https://html.duckduckgo.com/"
        const val SEARCH_URL = "${SEARCH_BASE_URL}html/"
        const val USER_AGENT = "FRIDAY-Android-Assistant/1.3"
    }
}

object DuckDuckGoHtmlParser {
    fun parse(html: String, maxResults: Int = 5): List<WebSearchResult> {
        if (maxResults <= 0) return emptyList()
        val document = Jsoup.parse(html, "https://html.duckduckgo.com/")
        return document.select(".result")
            .mapNotNull { result ->
                val link = result.selectFirst("a.result__a") ?: return@mapNotNull null
                val title = normalizeText(link.text(), MAX_TITLE_LENGTH)
                val snippet = normalizeText(
                    result.selectFirst(".result__snippet")?.text().orEmpty(),
                    MAX_SNIPPET_LENGTH,
                )
                val url = sourceUrl(link.absUrl("href")) ?: return@mapNotNull null
                if (title.isBlank() || snippet.isBlank()) return@mapNotNull null
                WebSearchResult(title, snippet, url)
            }
            .distinctBy(WebSearchResult::url)
            .take(maxResults)
    }

    private fun sourceUrl(href: String): String? {
        if (href.isBlank()) return null
        val linkUri = try {
            URI(href)
        } catch (_: java.net.URISyntaxException) {
            return null
        }
        val target = if (isDuckDuckGoHost(linkUri.host) && linkUri.path == "/l/") {
            val encodedTarget = linkUri.rawQuery
                ?.split('&')
                ?.firstOrNull { it.startsWith("uddg=") }
                ?.substringAfter('=')
                ?: return null
            try {
                URLDecoder.decode(encodedTarget, Charsets.UTF_8.name())
            } catch (_: IllegalArgumentException) {
                return null
            }
        } else {
            href
        }
        val targetUri = try {
            URI(target)
        } catch (_: java.net.URISyntaxException) {
            return null
        }
        if (!targetUri.scheme.equals("https", ignoreCase = true) ||
            targetUri.host.isNullOrBlank() ||
            targetUri.userInfo != null ||
            (targetUri.port != -1 && targetUri.port != 443)
        ) {
            return null
        }
        return targetUri.toASCIIString()
    }

    private fun isDuckDuckGoHost(host: String?): Boolean =
        host.equals("duckduckgo.com", ignoreCase = true) ||
            host?.endsWith(".duckduckgo.com", ignoreCase = true) == true

    private fun normalizeText(text: String, maxLength: Int): String =
        text.replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLength)

    private const val MAX_TITLE_LENGTH = 140
    private const val MAX_SNIPPET_LENGTH = 360
}

object WebSearchAnswerComposer {
    fun compose(results: List<WebSearchResult>): WebSearchAnswer? {
        val selected = results
            .filter { it.title.isNotBlank() && it.snippet.isNotBlank() && it.url.isNotBlank() }
            .distinctBy(WebSearchResult::url)
            .take(MAX_SOURCES)
        if (selected.isEmpty()) return null

        return WebSearchAnswer(
            summary = selected.joinToString(" ") { it.snippet.trim() },
            sources = selected,
        )
    }

    private const val MAX_SOURCES = 3
}
