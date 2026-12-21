package com.jarvis.assistant.command

import com.jarvis.assistant.reminder.ReminderTimeParser
import com.jarvis.assistant.reminder.ReminderTimeResult
import java.util.Locale
import java.util.TimeZone

/**
 * Parses reminder sentences that carry an absolute time, a title, or both.
 *
 * Supported shapes (all the same wake word "Friday" prefix is stripped earlier):
 * - remind me at 5 PM about my TCS exam
 * - set a reminder at 5 PM for TCS exam
 * - remind me tomorrow at 8 AM to study
 * - set a reminder for tomorrow morning
 * - remind me at 7:30 PM to call my friend
 * - remind me to take a break in 10 minutes
 * - show my reminders / list reminders
 * - cancel my TCS exam reminder / cancel reminder 3
 *
 * The parser never invents a date: ambiguous times produce a clarification, and a
 * relative duration stays a relative duration so it survives scheduling delays.
 */
class ReminderCommandParser(
    private val clock: () -> Long = System::currentTimeMillis,
    private val timeZone: () -> TimeZone = { TimeZone.getDefault() },
) {

    /** Result of a reminder sentence, mirroring the existing CommandParseResult shapes. */
    fun parse(text: String): CommandParseResult? {
        val lower = text.lowercase(Locale.ROOT).trim()

        alarmManagement(lower)?.let { return it }

        if (Regex("^(?:list|show|what are|read|see) (?:me )?(?:my |all )?(?:reminders|reminder list)$")
                .matches(lower) ||
            Regex("^(?:do i have any|any) reminders(?: (?:set|scheduled))?$").matches(lower)
        ) {
            return CommandParseResult.Action(AssistantCommand.ListReminders)
        }

        // "cancel my TCS exam reminder", "delete the TCS exam reminder".
        // Note the trailing "reminder" only: "delete my 8 AM alarm" is an alarm, not a reminder.
        Regex(
            "^(?:cancel|delete|remove|clear|stop)(?: (?:the|my|a|an))?(?: reminder)?(?: " +
                "(?:called|named|about|for))? (.+?) reminder$",
        ).matchEntire(lower)?.let { match ->
            val title = match.groupValues[1].trim()
            if (title.isNotEmpty() && title != "all") {
                return CommandParseResult.Action(AssistantCommand.CancelReminderByTitle(title))
            }
        }
        Regex("^(?:cancel|delete|remove|clear)(?: (?:the|my|all))? reminders$").matchEntire(lower)
            ?.let {
                return CommandParseResult.Clarification(
                    "Which reminder should I cancel? Say, for example, “cancel my TCS exam reminder”.",
                )
            }
        Regex("^(?:cancel|delete|remove)(?: (?:my|the))? reminder " +
            "(?:number )?(\\d+)$").matchEntire(lower)?.let { match ->
            val id = match.groupValues[1].toLongOrNull()
                ?: return CommandParseResult.Clarification("The reminder number must be a number.")
            return CommandParseResult.Action(AssistantCommand.CancelReminder(id))
        }

        // Must look like a reminder request before going further.
        // "for" is accepted as a lead-in because people say "remind me for 5 pm about X" and
        // "for 5 PM set a reminder" is rare enough that the ambiguity is not a concern.
        val request = Regex(
            "^(?:remind me|set (?:a |an )?reminder|create (?:a |an )?reminder|" +
                "make (?:a |an )?reminder|add (?:a |an )?reminder|schedule (?:a |an )?reminder)" +
                "(?: to| that| about| for| at| on)?(?: (.+))?$",
        ).matchEntire(lower) ?: return null
        val body = request.groupValues[1].trim()
        if (body.isEmpty()) {
            return CommandParseResult.Clarification(
                "What should I remind you about, and when? For example, “remind me at 5 PM about my exam”.",
            )
        }

        relativeReminder(body)?.let { return it }

        // Resolve the time from the raw body FIRST. Cleaning the title strips punctuation such
        // as the colon in "7:30", so cleaning before parsing would destroy the time.
        val timePart = extractTimePhrase(body)
        val resolution = timePart?.let { ReminderTimeParser.resolve(it, clock(), timeZone()) }

        // A day mentioned with no clock time, or no time at all, must be clarified.
        if (timePart == null) {
            val known = cleanTitle(body)
            return CommandParseResult.Clarification(
                if (ReminderTimeParser.mentionsDay(body)) {
                    "What time tomorrow should I remind you about \"$known\"?"
                } else {
                    "When should I remind you about \"$known\"? What time, for example \"at 5 PM\"."
                },
            )
        }

        val title = cleanTitle(removePhrase(body, timePart))
        if (title.isBlank()) {
            // "Set a reminder for tomorrow morning" names a time but nothing to remember.
            return CommandParseResult.Clarification(
                missingTitleQuestion(timePart),
            )
        }

        // A day word with no clock time ("remind me tomorrow morning") must be clarified with
        // the time the user actually gave, never resolved as a bare hour.
        if (resolution is ReminderTimeResult.NeedsClarification &&
            ReminderTimeParser.mentionsDay(timePart)
        ) {
            val known = cleanTitle(removePhrase(body, timePart))
            return CommandParseResult.Clarification(
                if (known.isBlank()) {
                    "What time should I remind you about ${timePart.trim()}?"
                } else {
                    "What time should I remind you about \"$known\" ${timePart.trim()}?"
                },
            )
        }

        // Never guess between AM and PM: "remind me at 8 about standup" must be clarified.
        if (isAmbiguousBareHour(timePart)) {
            val hour = Regex("\\d{1,2}").find(timePart)?.value ?: "8"
            val minute = Regex("\\d{1,2}[:.](\\d{2})").find(timePart)
                ?.groupValues?.get(1)?.let { ":$it" }
                ?: ":00"
            return CommandParseResult.Clarification(
                "You want a reminder for \"$title\" at $hour$minute. Is that " +
                    "${bareHourLabel(timePart, "AM")} or ${bareHourLabel(timePart, "PM")}?",
            )
        }

        return when (val resolved = resolution!!) {
            is ReminderTimeResult.Resolved -> CommandParseResult.Action(
                AssistantCommand.SetReminderAt(
                    title = title,
                    scheduledAt = resolved.epochMillis,
                    whenText = resolved.description,
                ),
            )
            is ReminderTimeResult.NeedsClarification -> CommandParseResult.Clarification(
                resolved.question + " I'll keep \"$title\" ready.",
            )

            is ReminderTimeResult.Invalid -> CommandParseResult.Clarification(
                resolved.message + " I did not set \"$title\".",
            )
        }
    }

    /** "remind me to take a break in 10 minutes" keeps the original relative behavior. */
    private fun relativeReminder(body: String): CommandParseResult? {
        val match = Regex(
            "^(.+?) in ([a-z0-9 -]+?) (seconds?|minutes?|hours?|days?)$",
        ).matchEntire(body) ?: return null
        val title = cleanTitle(match.groupValues[1])
        val quantity = numberPhrase(match.groupValues[2].trim()) ?: return null
        if (title.isBlank()) return CommandParseResult.Clarification("What should I remind you about?")
        if (quantity == 0L) return CommandParseResult.Clarification("A reminder time must be greater than zero.")
        val unitMillis = when {
            match.groupValues[3].startsWith("second") -> 1_000L
            match.groupValues[3].startsWith("minute") -> 60_000L
            match.groupValues[3].startsWith("hour") -> 3_600_000L
            else -> 86_400_000L
        }
        return CommandParseResult.Action(
            AssistantCommand.SetReminder(title, quantity * unitMillis),
        )
    }

    /**
     * Finds the substring that states the time. Everything else is the title.
     *
     * A pattern matches only when it actually contains a clock or day expression, so the
     * title "exam tomorrow" is not mistaken for a time and the time is not left in the title.
     */
    private fun extractTimePhrase(body: String): String? {
        // Canonicalise clock punctuation and spacing first: "19:30" and "5 pm" must survive
        // the punctuation stripping and the space-tolerant patterns below.
        val clockNormalized = body
            .replace(Regex("\\bo'?\\s?clock\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("(\\d{1,2})\\s*[:.]\\s*(\\d{2})"), "$1:$2")
            .replace(Regex("(\\d)\\s+(am|pm|a\\.m\\.?|p\\.m\\.?)\\b", RegexOption.IGNORE_CASE), "$1 $2")
            .replace(Regex("\\s+"), " ")
        clockPattern.forEach { pattern ->
            pattern.find(clockNormalized)?.let { match ->
                // Absorb a trailing connector ("about my", "for the") so it cannot leak into
                // the title: "at 5 pm about my TCS exam" must yield the title "tcs exam".
                val phrase = match.value.trim()
                val after = clockNormalized.substring(match.range.last + 1)
                val connector = Regex(" ?\\b(?:about|for|regarding|on)\\b(?: ?\\bmy\\b)?", RegexOption.IGNORE_CASE)
                val absorbed = connector.find(after)?.takeIf { it.range.first == 0 }?.value.orEmpty()
                if (phrase.isNotEmpty()) return (phrase + absorbed).trim()
            }
        }
        // 2. Day word plus a part-of-day word: "tomorrow morning".
        Regex("(?:(?:today|tomorrow|tonight|(?:on )?(?:mon|tues|wednes|thurs|fri|satur|sun)day) )?" +
            "(?:in the |at )?(?:morning|afternoon|evening|night)\\b", RegexOption.IGNORE_CASE)
            .find(clockNormalized)?.let { return it.value.trim() }

        // 3. Day word alone: "remind me tomorrow to call mom".
        Regex("\\b(?:today|tomorrow|tonight|(?:on )?(?:mon|tues|wednes|thurs|fri|satur|sun)day)\\b",
            RegexOption.IGNORE_CASE).find(clockNormalized)?.let { return it.value.trim() }

        // 4. "morning" / "evening" with no other time: "remind me in the evening".
        Regex("\\b(?:in the )?(?:morning|afternoon|evening|night)\\b", RegexOption.IGNORE_CASE)
            .find(clockNormalized)?.let { return it.value.trim() }
        return null
    }

    /**
     * Most specific first, so "tomorrow at 8 am" wins over a bare "8".
     *
     * No lookaround and no character class like `[\w:]` is used anywhere here. Android's ICU
     * regex engine threw `PatternSyntaxException: Incorrect Unicode property` for those and
     * crashed FRIDAY at startup on a real device, even though the JVM unit tests accepted the
     * same pattern. Plain `\b` boundaries and ordinary groups behave identically on both.
     */
    private val clockPattern = listOf(
        // today at 8:30 am / 5:30 pm / at 7:30 / 19:30
        Regex("\\b(?:today |tomorrow |tonight )*(?:on )?(?:at |by )?\\d{1,2}[:.]\\d{2}" +
            "(?: ?(?:a\\.?m\\.?|p\\.?m\\.?))?(?!\\d)", RegexOption.IGNORE_CASE),
        // at 5 pm / 5 p.m. / tomorrow 5 pm
        Regex("\\b(?:today |tomorrow |tonight )*(?:at |by )?\\d{1,2} ?" +
            "(?:a\\.?m\\.?|p\\.?m\\.?)(?!\\d)", RegexOption.IGNORE_CASE),
        // at five pm / at six thirty pm / quarter past five pm / half past five pm
        Regex("\\b(?:today |tomorrow |tonight )*(?:at |by )?(?:quarter |half )?(?:past |to )?" +
            "[a-z]+(?: [a-z]+)? ?(?:a\\.?m\\.?|p\\.?m\\.?)(?!\\d)", RegexOption.IGNORE_CASE),
        // tomorrow morning / tomorrow in the evening
        Regex("\\b(?:today |tomorrow |tonight )+(?:in the |at )?" +
            "(?:morning|afternoon|evening|night)\\b", RegexOption.IGNORE_CASE),
        // tomorrow at 8 / tonight at 8 / at 8 o'clock
        Regex("\\b(?:today |tomorrow |tonight )+(?:at |by )?\\d{1,2}" +
            "(?:[:.]\\d{2})?(?: o'?clock)?(?!\\d)", RegexOption.IGNORE_CASE),
        // at 13:00 / 20:30 (already covered above, kept for bodies without "at")
        Regex("\\b(?:at |by )\\d{1,2}[:.]\\d{2}(?!\\d)", RegexOption.IGNORE_CASE),
        // at 8
        Regex("\\bat \\d{1,2}(?!\\d)", RegexOption.IGNORE_CASE),
    )

    /** "5 AM" / "5 PM" for the clarification question. */
    private fun bareHourLabel(phrase: String, suffix: String): String {
        val hour = Regex("\\d{1,2}").find(phrase)?.value ?: return suffix
        return "$hour $suffix"
    }

    /**
     * A clock time without AM/PM is genuinely ambiguous when its hour is 1..12:
     * "at 8" and "at 7:30" could each be morning or evening. Without a period word, a 24-hour
     * reading ("17:30", "07:30") or an hour above 12, the parser asks instead of guessing.
     *
     * A day word ("tomorrow at 7:30") does not resolve AM/PM, so it does not make the time
     * unambiguous.
     */
    private fun isAmbiguousBareHour(phrase: String): Boolean {
        val lower = phrase.lowercase(Locale.ROOT)
        if (Regex("\\b(?:am|pm|a\\.?m|p\\.?m|morning|afternoon|evening|night|noon|midnight)\\b")
                .containsMatchIn(lower)
        ) {
            return false
        }
        // A 24-hour reading is unambiguous: an hour above 12 ("17:30") or a zero-padded
        // hour ("07:30", the conventional 24-hour form).
        Regex("\\b(\\d{2})[:.](\\d{2})\\b").find(lower)?.let { match ->
            val hourText = match.groupValues[1]
            val hour = hourText.toIntOrNull()
            if (hour != null && (hour >= 13 || hourText.startsWith("0"))) return false
        }
        val hour = Regex("\\d{1,2}").find(lower)?.value?.toIntOrNull()
        return hour != null && hour in 1..12
    }

    /** Strips leading/trailing connectors that are grammar, not content. */
    fun cleanTitle(raw: String): String {
        var title = raw.lowercase(Locale.ROOT)
            // Keep clock punctuation so "19:30" does not become "19 30".
            .replace(Regex("(\\d)\\s*[:.]\\s*(\\d)"), "$1:$2")
            .replace(Regex("[^a-z0-9 :]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        // Grammar words that can never start a reminder title. "my" is excluded here because
        // it is usually part of the title ("my tcs exam"); it is removed only when it follows
        // a connector that the time phrase left behind, handled below.
        val leading = listOf("about", "for", "to", "that", "regarding")
        val trailing = listOf("at", "on", "by", "for", "in", "to")
        // A leading possessive is grammar in "for my TCS exam", but "my" in the middle of a
        // title is content, so only the first word is considered.
        title = title.removePrefix("my ").removePrefix("the ").trim()
        var changed = true
        while (changed) {
            changed = false
            for (word in leading) {
                if (title == word) return ""
                if (title.startsWith("$word ")) {
                    title = title.removePrefix("$word ").trim()
                    changed = true
                }
            }
            for (word in trailing) {
                if (title.endsWith(" $word")) {
                    title = title.removeSuffix(" $word").trim()
                    changed = true
                }
            }
        }
        return title
    }

    private fun removePhrase(body: String, phrase: String): String {
        // Prefer the normalised form used by [extractTimePhrase], then the raw form.
        val normalizedPhrase = phrase.replace(Regex("(\\d)\\s*[:.]\\s*(\\d)"), "$1:$2")
        val normalizedBody = body.replace(Regex("(\\d)\\s*[:.]\\s*(\\d)"), "$1:$2")
        val index = normalizedBody.indexOf(normalizedPhrase, ignoreCase = true)
        if (index >= 0) {
            return normalizedBody.removeRange(index, index + normalizedPhrase.length)
        }
        val rawIndex = body.indexOf(phrase, ignoreCase = true)
        if (rawIndex < 0) return body
        return body.removeRange(rawIndex, rawIndex + phrase.length)
    }

    /** Speaks back the time the user gave when the title is missing. */
    private fun missingTitleQuestion(timePart: String): String =
        "Sure — what should I remind you about at ${timePart.trim().ifBlank { "that time" }}?"

    /**
     * Alarm commands that do not create an alarm. Kept here as well as in [CommandParser] so
     * the reminder grammar and the alarm grammar can never disagree about a sentence such as
     * "delete my 8 AM alarm" (an alarm) versus "cancel my exam reminder" (a reminder).
     */
    private fun alarmManagement(lower: String): CommandParseResult? {
        Regex("^(?:list|show|read|see) (?:me )?(?:my |all )?(?:friday )?alarms$")
            .matchEntire(lower)?.let {
                return CommandParseResult.Action(AssistantCommand.ListFridayAlarms)
            }
        Regex("^(?:delete|remove|cancel|clear) all(?: of)?(?: (?:my|the))?(?: friday)? alarms$")
            .matchEntire(lower)?.let {
                return CommandParseResult.Action(AssistantCommand.DeleteAllFridayAlarms)
            }
        Regex("^(?:delete|remove|cancel|clear|turn off|switch off|stop)\\s+(?:(?:the|my)\\s+)?(.+?)\\s+alarm$")
            .matchEntire(lower)?.let { match ->
                val timeText = match.groupValues[1]
                    .replace(Regex("\\b(?:the|my|friday)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (timeText.isNotEmpty()) return cancelAlarmAt(timeText)
            }
        Regex(
            "^(?:delete|remove|cancel|clear|turn off|switch off|stop)\\s+(?:(?:the|my)\\s+)?" +
                "(?:friday\\s+)?alarm\\s+(?:that\\s+|which\\s+)?(?:is\\s+)?(?:set\\s+)?(?:for|at)\\s+(.+)$",
        ).matchEntire(lower)?.let { match ->
            return cancelAlarmAt(match.groupValues[1].trim())
        }
        return null
    }

    /** "8 am" / "9:30 pm" -> exact hour and minute; ambiguous input is rejected. */
    private fun cancelAlarmAt(raw: String): CommandParseResult? {
        val normalized = raw.replace(Regex(" o'?clock"), "")
            .replace(Regex("(?:a\\.?m\\.?|in the morning)$"), "am")
            .replace(Regex("(?:p\\.?m\\.?|in the evening|at night|in the afternoon)$"), "pm")
            .trim()
        val match = Regex("^(.+?)(?: ?(am|pm))?$").matchEntire(normalized) ?: return null
        val time = match.groupValues[1]
        val period = match.groupValues[2]
        var hour: Int
        val minute: Int
        if (':' in time) {
            val numeric = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(time) ?: return null
            hour = numeric.groupValues[1].toInt()
            minute = numeric.groupValues[2].toInt()
        } else {
            val words = time.split(' ').filter { it.isNotBlank() }
            hour = words.firstOrNull()?.let { spokenAlarmNumber(it) } ?: return null
            minute = when (words.size) {
                0, 1 -> 0
                2 -> spokenAlarmNumber(words[1]) ?: return null
                else -> return null
            }
        }
        if (minute !in 0..59) return null
        if (period.isNotEmpty()) {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (period == "pm") 12 else 0
        } else if (hour !in 0..23) {
            return null
        }
        return CommandParseResult.Action(AssistantCommand.CancelFridayAlarm(hour, minute))
    }

    private fun spokenAlarmNumber(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        val words = mapOf(
            "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
            "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
            "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
            "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        )
        return words[raw]
    }

    /** Extracts the number word in a duration phrase. */
    private fun numberPhrase(raw: String): Long? {
        raw.toLongOrNull()?.let { return it.takeIf { value -> value >= 0 } }
        val words = raw.replace('-', ' ').split(' ').filter { it.isNotBlank() }
        if (words == listOf("an") || words == listOf("a")) return 1L
        if (words.isEmpty()) return null
        val small = listOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
            "seventeen", "eighteen", "nineteen",
        )
        val tens = mapOf(
            "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
            "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
        )
        if (words.size == 1) {
            val index = small.indexOf(words[0])
            if (index >= 0) return index.toLong()
            return tens[words[0]]?.toLong()
        }
        if (words.size == 2) {
            val base = tens[words[0]] ?: return null
            val unit = small.indexOf(words[1])
            return if (unit in 1..9) (base + unit).toLong() else null
        }
        return null
    }
}
