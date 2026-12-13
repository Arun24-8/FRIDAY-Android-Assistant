package com.jarvis.assistant.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the wake-word asset against the exact defect that made FRIDAY stop waking up.
 *
 * ## The bug
 *
 * `keywords.txt` used to contain numeric ids (`▁55 58 367 @FRIDAY`). sherpa-onnx parses a
 * keyword line by looking up each space-separated word in `tokens.txt` as a token **string**,
 * so it searched for tokens literally named `▁55`, `58` and `367`, found none, logged
 * `Cannot find ID for token 367`, and kept zero keywords. With no keyword loaded the spotter can
 * never return a result, whatever the threshold or the microphone is doing.
 *
 * ## What these tests enforce
 *
 * 1. Every line is made of token strings that exist in `tokens.txt`.
 * 2. Every line starts with the word-boundary marker as a real `▁` attached to its first token.
 * 3. `keywords.txt` is byte-identical to what [WakeWordKeywords] derives, so the asset and the
 *    code cannot drift again.
 * 4. No line contains a bare number, which is the shape that caused the outage.
 */
class WakeWordKeywordsAssetTest {

    private val assets: File = File("src/main/assets/kws")
    private val tokensFile = File(assets, "tokens.txt")
    private val keywordsFile = File(assets, "keywords.txt")

    private fun vocabulary(): Map<String, Int> = tokensFile.readLines(Charsets.UTF_8)
        .mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("<")) return@mapNotNull null
            val split = trimmed.lastIndexOf(' ')
            if (split <= 0) return@mapNotNull null
            val id = trimmed.substring(split + 1).toIntOrNull() ?: return@mapNotNull null
            trimmed.substring(0, split) to id
        }
        .toMap()

    @Test
    fun `asset files are present`() {
        assertTrue("tokens.txt is missing from assets/kws", tokensFile.isFile)
        assertTrue("keywords.txt is missing from assets/kws", keywordsFile.isFile)
    }

    @Test
    fun `the vocabulary contains the tokens FRIDAY is spelled with`() {
        val vocabulary = vocabulary()
        // 500 model outputs minus the three special tokens (<blk>, <sos/eos>, <unk>) that
        // espeak/sherpa add implicitly and that never appear in a keyword line.
        assertEquals("the packaged vocabulary must have 497 regular tokens", 497, vocabulary.size)
        assertEquals(55, vocabulary["\u2581F"])
        assertEquals(58, vocabulary["RI"])
        assertEquals(367, vocabulary["DAY"])
        assertEquals(137, vocabulary["RY"])
        assertEquals(24, vocabulary["R"])
        assertEquals(36, vocabulary["I"])
        assertEquals(11, vocabulary["D"])
        assertEquals(10, vocabulary["E"])
    }

    @Test
    fun `every keyword word exists in the vocabulary`() {
        val vocabulary = vocabulary()
        val lines = keywordsFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertTrue("keywords.txt must not be empty", lines.isNotEmpty())
        for (line in lines) {
            val words = WakeWordKeywords.tokenWords(line)
            assertTrue("a keyword line needs at least one token: [$line]", words.isNotEmpty())
            for (word in words) {
                assertTrue(
                    "token '$word' in [$line] is not in tokens.txt, which makes sherpa drop the " +
                        "keyword - this is the bug that broke wake detection",
                    vocabulary.containsKey(word),
                )
            }
        }
    }

    @Test
    fun `no keyword line uses numeric token ids`() {
        val lines = keywordsFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        for (line in lines) {
            for (word in WakeWordKeywords.tokenWords(line)) {
                assertTrue(
                    "keyword [$line] contains the bare number '$word'. sherpa-onnx looks tokens up " +
                        "by string, so numeric ids silently produce zero keywords.",
                    word.toIntOrNull() == null,
                )
            }
        }
    }

    @Test
    fun `every line begins with the word boundary marker as real UTF-8`() {
        val bytes = keywordsFile.readBytes()
        // A BOM or a "?" replacement means the file was re-encoded by a tool.
        assertTrue(
            "keywords.txt must not start with a UTF-8 BOM",
            !(bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()),
        )
        val text = keywordsFile.readText(Charsets.UTF_8)
        assertTrue(
            "keywords.txt contains '?' or the literal \\u2581, which means the marker was mangled",
            !text.contains("\\u2581") && !text.contains("?\u2581"),
        )
        for (line in text.lines().filter { it.isNotBlank() }) {
            assertTrue(
                "line [$line] must start with the word-boundary marker \u2581",
                line.startsWith(WakeWordKeywords.WORD_START),
            )
            // The marker must be attached to the token, not separated by a space.
            val firstWord = line.trim().split(' ').first()
            assertTrue(
                "line [$line] must attach \u2581 to its first token, not stand alone",
                firstWord.length > 1,
            )
        }
    }

    @Test
    fun `keywords file matches the code exactly`() {
        val expected = WakeWordKeywords.EXPECTED_LINES
        val actual = keywordsFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertEquals(
            "keywords.txt and WakeWordKeywords have drifted apart. Re-run " +
                "assets/kws/build_keywords.py and update WakeWordKeywords together.",
            expected,
            actual,
        )
    }

    @Test
    fun `tokens txt is clean UTF-8 with LF endings`() {
        val bytes = tokensFile.readBytes()
        assertTrue(
            "tokens.txt must not have a BOM",
            !(bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()),
        )
        assertTrue(
            "tokens.txt must use LF line endings; a stray CR becomes part of the token name",
            bytes.none { it == '\r'.code.toByte() },
        )
    }

    @Test
    fun `keywords txt is clean UTF-8 with LF endings`() {
        val bytes = keywordsFile.readBytes()
        assertTrue(
            "keywords.txt must use LF line endings",
            bytes.none { it == '\r'.code.toByte() },
        )
        assertTrue(
            "keywords.txt must end with a newline so the last keyword is parsed",
            bytes.lastOrNull() == '\n'.code.toByte(),
        )
    }

    @Test
    fun `the standard spelling is first and matches the BPE model output`() {
        // sherpa-onnx-cli text2token --bpe-model bpe.model produces "▁F RI DAY" for FRIDAY.
        assertEquals("\u2581F RI DAY @FRIDAY", WakeWordKeywords.EXPECTED_LINES.first())
    }

    @Test
    fun `no line carries a loosening suffix`() {
        // The removed "F R AI DAY :1.5 #0.30" lines both spelled the wrong word *and* loosened the
        // gate. No line may set a score or threshold: the service controls both.
        for (line in WakeWordKeywords.EXPECTED_LINES) {
            assertTrue("line [$line] must not set a score", !line.contains(" :"))
            assertTrue("line [$line] must not set a threshold", !line.contains(" #"))
        }
    }

    @Test
    fun `gitattributes keeps the wake assets byte-exact`() {
        // Without this, a Windows checkout with core.autocrlf=true converts keywords.txt to
        // CRLF and the wake word silently stops working again - the exact class of bug that
        // caused this outage. The attribute file lives at the repository root.
        val attributes = listOf(File(".gitattributes"), File("../.gitattributes"))
            .firstOrNull { it.isFile }
            ?: return // Not a git checkout (for example a source archive): nothing to check.
        val rule = attributes.readText(Charsets.UTF_8)
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("app/src/main/assets/kws/") }
        assertTrue(
            ".gitattributes must pin app/src/main/assets/kws/** so Git performs no EOL conversion; " +
                "found: $rule",
            rule != null && (rule.endsWith("-text") || rule.contains("eol=lf")),
        )
    }

    @Test
    fun `tokenWords ignores configuration words`() {
        assertEquals(
            listOf("\u2581F", "RI", "DAY"),
            WakeWordKeywords.tokenWords("\u2581F RI DAY @FRIDAY :1.5 #0.25"),
        )
    }

    @Test
    fun `invalid line detection reports the old numeric format`() {
        val tokensText = tokensFile.readText(Charsets.UTF_8)
        assertNull(
            "the current file must be valid",
            WakeKeywords.findInvalidLine(keywordsFile.readText(Charsets.UTF_8), tokensText),
        )
        // The exact regression: a numeric line is invalid in this engine.
        val broken = "\u258155 58 367 @FRIDAY"
        assertEquals(broken, WakeKeywords.findInvalidLine(broken, tokensText))
    }
}
