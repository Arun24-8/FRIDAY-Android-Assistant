package com.jarvis.assistant.voice

/**
 * The FRIDAY wake phrase and the pronunciation variants the packaged KWS model can express.
 *
 * ## The format that actually works
 *
 * sherpa-onnx does **not** accept numeric token ids in `keywords.txt`. It splits each line on
 * whitespace and looks every word up in `tokens.txt` as a token *string*. The previous
 * revision shipped `▁55 58 367 @FRIDAY`, so sherpa looked for tokens literally named `▁55`,
 * `58` and `367`, found none, logged `Cannot find ID for token 367`, and kept **zero**
 * keywords. A spotter with no keywords can never report a result, which is why FRIDAY never
 * woke. The correct line is the BPE spelling sherpa itself produces:
 *
 * `▁F RI DAY @FRIDAY`
 *
 * Every entry below is the SAME wake word, FRIDAY. Variants differ only in how the middle of
 * the word is spelled; a keyword line does not teach the acoustic model an accent, it changes
 * which token path the decoder is allowed to match. See `assets/kws/README.md`.
 */
object WakeWordKeywords {

    /** The only wake phrase FRIDAY responds to. */
    const val TRIGGER = "FRIDAY"

    /** BPE word-boundary marker (U+2581) that starts a word. */
    const val WORD_START = "\u2581"

    /** Label appended to every keyword line; sherpa reports it as the decoded keyword. */
    const val PHRASE = "@$TRIGGER"

    /** One pronunciation variant: the token strings of one keywords.txt line. */
    data class Variant(val pieces: List<String>) {
        /** `▁F RI DAY @FRIDAY` */
        fun line(): String = pieces.joinToString(" ") + " " + PHRASE

        /** Readable spelling for logs and UI copy: `F RI DAY`. */
        fun label(): String = pieces.joinToString(" ") { it.removePrefix(WORD_START) }
    }

    /**
     * Pronunciation variants, most standard first.
     *
     * - `F RI DAY`  the model's own BPE spelling of FRIDAY ("fr-ai-day")
     * - `F RY DAY`  r-coloured vowel ("fry-day", "frriday", "fridai" spoken quickly)
     * - `F R I DAY` enunciated consonants, common in careful Indian English
     * - `F RI D E`  clipped final vowel ("friday")
     * - `▁FE R A Y DAY` the "Fraiday"/"Freday" vowel, very common in Indian English
     *
     * All five decode to the same word. None of them is a second trigger phrase.
     */
    val VARIANT_RULES: List<Variant> = listOf(
        Variant(listOf(WORD_START + "F", "RI", "DAY")),
        Variant(listOf(WORD_START + "F", "RY", "DAY")),
        Variant(listOf(WORD_START + "F", "R", "I", "DAY")),
        Variant(listOf(WORD_START + "F", "RI", "D", "E")),
        Variant(listOf(WORD_START + "FE", "R", "A", "Y", "DAY")),
    )

    /** The variants as readable text, for diagnostics and UI copy. */
    val VARIANTS: List<String> = VARIANT_RULES.map(Variant::label)

    /** The exact lines `keywords.txt` must contain. */
    val EXPECTED_LINES: List<String> = VARIANT_RULES.map(Variant::line)

    /** Number of keyword paths the spotter must keep alive for these variants. */
    val VARIANT_COUNT: Int get() = VARIANT_RULES.size

    /**
     * A triggered keyword is accepted only when it decodes to FRIDAY.
     *
     * With `@FRIDAY` sherpa reports the label; without it, the joined token text. Both are
     * reduced to their letters before comparison, so a token boundary or punctuation cannot
     * change the answer, but a different phrase cannot be smuggled in.
     *
     * The spelling variants (fridai, fryday, fraiday) are keywords.txt *paths*, not accepted
     * text: whatever path fires, sherpa's decoded label is `FRIDAY`.
     */
    fun isAccepted(decodedKeyword: String): Boolean {
        val raw = decodedKeyword.trim()
        if (raw.isEmpty()) return false
        val label = raw.substringAfter('@', "").trim()
        val candidate = if (label.isNotEmpty()) label else raw
        return normalizeText(candidate) == TRIGGER
    }

    /** Logging helper: the readable part of a decoded keyword, with markers removed. */
    fun displayName(raw: String): String = raw.trim()
        .replace(WORD_START, "")
        .replace("@", " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * Splits a keyword line into its token words and configuration, exactly as sherpa does:
     * words starting with `:`, `#` or `@` are settings, everything else is a token.
     */
    fun tokenWords(line: String): List<String> = line.trim()
        .split(' ')
        .filter { it.isNotEmpty() }
        .takeWhile { !it.startsWith("@") && !it.startsWith(":") && !it.startsWith("#") }

    private fun normalizeText(raw: String): String = raw.trim()
        .replace(WORD_START, "")
        .replace("@", "")
        .replace(Regex("[^A-Za-z0-9]"), "")
        .uppercase()
}
