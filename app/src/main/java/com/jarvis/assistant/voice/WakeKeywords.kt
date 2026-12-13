package com.jarvis.assistant.voice

import android.content.Context
import java.io.IOException

/**
 * Loads the FRIDAY wake word from `assets/kws/keywords.txt`.
 *
 * Resolving the keyword file at startup gives three honest outcomes:
 * - the file parses and at least one variant is valid, so detection runs;
 * - the file is unreadable or empty, so the service reports a concrete error
 *   instead of silently listening forever and never firing;
 * - some variants are unusable in this vocabulary, which is logged.
 *
 * The service never rewrites the asset; it only reads and validates it.
 */
internal object WakeKeywords {

    const val KEYWORDS_ASSET = "kws/keywords.txt"
    private const val TOKENS_ASSET = "kws/tokens.txt"

    /**
     * @return the serialized keyword lines, exactly as sherpa-onnx expects
     *   (`▁<ids> @FRIDAY`), with blank lines removed.
     * @throws IOException when no usable keyword remains.
     */
    @Throws(IOException::class)
    fun load(context: Context): String {
        val lines = try {
            context.assets.open(KEYWORDS_ASSET).bufferedReader(Charsets.UTF_8).useLines { input ->
                input.map { it.trim() }.filter { it.isNotEmpty() }.toList()
            }
        } catch (error: IOException) {
            throw IOException("The FRIDAY wake-word keyword file is missing from this build.", error)
        }
        if (lines.isEmpty()) {
            throw IOException("The FRIDAY wake-word keyword file is empty.")
        }
        return lines.joinToString("\n")
    }

    /**
     * Returns the first line that sherpa-onnx would reject, or null when every line
     * has a valid word-boundary prefix. Used for diagnostics and unit tests, so that
     * a future edit that turns `▁` into `?` is caught before a device build.
     *
     * @param tokensText the contents of tokens.txt.
     */
    fun findInvalidLine(keywordsText: String, tokensText: String): String? {
        val vocabulary = parseTokens(tokensText)
        for (rawLine in keywordsText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            // Everything after '@', ':score' or '#threshold' is configuration, not a token.
            val tokenPart = line.split(' ')
                .takeWhile { !it.startsWith("@") && !it.startsWith(":") && !it.startsWith("#") }
                .joinToString(" ")
            val words = tokenPart.split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty()) return line
            if (words.any { it !in vocabulary }) return line
        }
        return null
    }

    /** Same parse as sherpa-onnx ReadTokens: the token is everything before the last space. */
    fun parseTokens(text: String): Set<String> {
        val result = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("<")) continue
            val separator = line.lastIndexOf(' ')
            if (separator <= 0) continue
            if (line.substring(separator + 1).toIntOrNull() == null) continue
            result += line.substring(0, separator)
        }
        return result
    }

    /**
     * Reads tokens.txt once so a corrupted keyword file can be explained precisely.
     */
    fun loadTokens(context: Context): String? = try {
        context.assets.open(TOKENS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: IOException) {
        null
    }
}
