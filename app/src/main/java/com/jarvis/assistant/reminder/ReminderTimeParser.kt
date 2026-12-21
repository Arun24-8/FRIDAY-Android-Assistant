package com.jarvis.assistant.reminder

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The interpreted result of a spoken date/time phrase. */
sealed class ReminderTimeResult {
    /** An unambiguous absolute moment. */
    data class Resolved(val epochMillis: Long, val description: String) : ReminderTimeResult()

    /** Understood, but not enough detail to schedule without guessing. */
    data class NeedsClarification(val question: String) : ReminderTimeResult()

    /** The words do not describe a valid time. */
    data class Invalid(val message: String) : ReminderTimeResult()
}

/**
 * Resolves spoken dates and times into one absolute instant.
 *
 * Deliberately pure: no Android classes, and the current time and zone are injected, so
 * every rule here is unit-tested on the JVM. Ambiguity is reported, never guessed.
 *
 * Supported: "5 pm", "5:30 pm", "17:30", "8 am", "eight thirty pm", "quarter past five",
 * "half past five", "at 8 in the evening", "tomorrow at 8 am", "on friday at 9 am".
 * "tomorrow morning" asks for an hour; a past time pinned to "today" asks instead of
 * silently moving to another day.
 */
object ReminderTimeParser {

    private const val ASK_TIME =
        "What time should I remind you about that? For example, five PM or 17:30."

    private val DAY_WORD = Regex(
        "\\b(today|tomorrow|tonight|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b",
    )

    private val NAMED_DAYS = mapOf(
        "monday" to Calendar.MONDAY,
        "tuesday" to Calendar.TUESDAY,
        "wednesday" to Calendar.WEDNESDAY,
        "thursday" to Calendar.THURSDAY,
        "friday" to Calendar.FRIDAY,
        "saturday" to Calendar.SATURDAY,
        "sunday" to Calendar.SUNDAY,
    )

    private val SINGLE = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11,
        "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15,
        "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "noon" to 12, "midnight" to 0, "zero" to 0,
    )

    private val TENS = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
    )

    private enum class Period { NONE, AM, PM }

    private enum class DayShift { TODAY, TOMORROW, DAY_AFTER, NAMED_DAY }

    /** A clock reading plus what is known about how it was expressed. */
    private class Clock(
        val hour: Int,
        val minute: Int,
        val invalid: Boolean = false,
        /** True for a 1-12 hour with no AM/PM, which may be rolled to the next day. */
        val ambiguousHalf: Boolean = false,
        /** True when the phrase named a part of the day but no clock time at all. */
        val periodOnly: Boolean = false,
        /**
         * True when the phrase contained a *period word* (am/pm, morning, tonight) but the clock
         * reader ignored it because the clock form already states its own half of the day.
         * "at 5 in the morning" at 10:00 means tomorrow; "today at 8 am" is a real conflict.
         */
        val pinnedToday: Boolean = false,
    )

    private class Hour24(val hour: Int, val ambiguous: Boolean)

    /** True when the phrase names a day but no clock time, e.g. "tomorrow". */
    fun mentionsDay(phrase: String): Boolean = DAY_WORD.containsMatchIn(normalize(phrase))

    /** True when the phrase contains something that can be read as a clock time. */
    fun looksLikeTime(phrase: String): Boolean = resolve(phrase) is ReminderTimeResult.Resolved

    /**
     * @param phrase the words describing when, e.g. "at 5 pm" or "tomorrow at 8".
     * @param nowMillis the current time in milliseconds since the epoch.
     * @param timeZone the zone the user's clock is set to.
     */
    fun resolve(
        phrase: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): ReminderTimeResult {
        val text = normalize(phrase)
        if (text.isBlank()) return ReminderTimeResult.NeedsClarification(ASK_TIME)

        val digitPeriod = when {
            Regex("\\b(am|morning|a\\.m\\.?)\\b").containsMatchIn(text) -> Period.AM
            Regex("\\b(pm|afternoon|evening|night|tonight|p\\.m\\.?)\\b").containsMatchIn(text) -> Period.PM
            else -> Period.NONE
        }

        // A 24-hour reading such as "07:30" or "18:30" states its own half of the day, so it must
        // not be combined with an AM/PM word: "at 5:30 o'clock pm" is 17:30, and "23:00" stays
        // 23:00 whatever else the sentence says.
        val is24h = isTwentyFourHourReading(text)
        val period = if (is24h) Period.NONE else digitPeriod
        val hadPeriod = digitPeriod != Period.NONE

        val clock = readClock(text, period) ?: return ReminderTimeResult.NeedsClarification(ASK_TIME)
        // "Tomorrow morning" names a day and a half of the day but no clock time. It is only a
        // *period-only* phrase when nothing in the sentence could have been read as an hour; a
        // sentence such as "quarter past eight in the morning" does state a time.
        val periodOnly = clock.periodOnly
        if (clock.invalid) {
            return ReminderTimeResult.Invalid(
                if (clock.hour > 12 && hadPeriod) {
                    "With AM or PM the hour must be between 1 and 12."
                } else {
                    "I couldn't read that as a clock time. Please say a time such as eight AM or 20:30."
                },
            )
        }

        val shift = dayShift(text)
        if (periodOnly) {
            val dayText = when (shift) {
                DayShift.TOMORROW -> "tomorrow"
                DayShift.DAY_AFTER -> "the day after tomorrow"
                DayShift.NAMED_DAY -> "that day"
                DayShift.TODAY -> "today"
            }
            return ReminderTimeResult.NeedsClarification(
                "What time $dayText should I remind you about that?",
            )
        }
        val calendar = Calendar.getInstance(timeZone, Locale.ROOT).apply { timeInMillis = nowMillis }
        when (shift) {
            DayShift.TODAY -> Unit
            DayShift.TOMORROW -> calendar.add(Calendar.DAY_OF_YEAR, 1)
            DayShift.DAY_AFTER -> calendar.add(Calendar.DAY_OF_YEAR, 2)
            DayShift.NAMED_DAY -> {
                val target = NAMED_DAYS.entries.firstOrNull { (name, _) ->
                    Regex("\\b$name\\b").containsMatchIn(text)
                }?.value ?: return ReminderTimeResult.Invalid("I couldn't match that day name.")
                // Search forward from tomorrow, so "Friday" said on a Friday means the next one.
                calendar.add(Calendar.DAY_OF_YEAR, 1)
                var guard = 0
                while (calendar.get(Calendar.DAY_OF_WEEK) != target && guard < 7) {
                    calendar.add(Calendar.DAY_OF_YEAR, 1)
                    guard++
                }
            }
        }

        calendar.set(Calendar.HOUR_OF_DAY, clock.hour)
        calendar.set(Calendar.MINUTE, clock.minute)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)

        val saidToday = Regex("\\b(today|tonight)\\b").containsMatchIn(text)
        if (calendar.timeInMillis <= nowMillis) {
            when {
                // "Remind me at 11 AM" said at 12:00 means the next 11 AM, which is tomorrow.
                // An explicit AM/PM (or a 24-hour clock) states the clock time unambiguously, so
                // only the *day* is in question and the next occurrence is always the right one.
                // Asking here was the reported bug: it made a simple reminder take an extra
                // round trip and feel slow.
                //
                // "Tonight" also means *the coming night*, so "tonight at 11:59 PM" said at
                // 23:00 is still today, and said at 00:05 is the coming evening - never a
                // silently wrong day.
                //
                // A literal 24-hour reading ("07:30") is completely stated; "07:30" said at
                // 10:00 is tomorrow's 07:30, not an error and not today's 07:30.
                shift == DayShift.TODAY && (!saidToday || clock.pinnedToday || is24h || clock.ambiguousHalf) ->
                    calendar.add(Calendar.DAY_OF_YEAR, 1)

                // The user pinned "today" and named a clock time that already passed with no
                // period word to override: the request is genuinely impossible.
                else -> return ReminderTimeResult.NeedsClarification(
                    "That time has already passed today. Should I set it for tomorrow instead?",
                )
            }
        }

        // "07:30" and "14:45" state a clock reading literally; they must never be silently moved
        // to a different day without saying so. When the next occurrence is tomorrow, the
        // description says "tomorrow at ..." instead of just the time.
        return ReminderTimeResult.Resolved(
            epochMillis = calendar.timeInMillis,
            description = describe(calendar.timeInMillis, nowMillis, timeZone),
        )
    }

    /** "5:00 PM", or "tomorrow at 8:00 AM", so the confirmation names the day. */
    private fun describe(epochMillis: Long, nowMillis: Long, timeZone: TimeZone): String {
        // Mirror the phone's 12/24-hour setting in the confirmation, while the parser itself
        // always accepts both forms. Locale-driven so an Indian 12-hour user sees AM/PM.
        val twentyFourHour = ReminderManager.speakTime(epochMillis).matches(Regex("^\\d{1,2}:\\d{2}$"))
        val pattern = if (twentyFourHour) "HH:mm" else "h:mm a"
        val time = SimpleDateFormat(pattern, Locale.getDefault()).apply { this.timeZone = timeZone }
            .format(Date(epochMillis))
        val days = daysBetween(nowMillis, epochMillis, timeZone)
        return when (days) {
            0 -> time
            1 -> "tomorrow at $time"
            else -> {
                val date = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).apply { this.timeZone = timeZone }
                "$time on ${date.format(Date(epochMillis))}"
            }
        }
    }

    private fun daysBetween(fromMillis: Long, toMillis: Long, timeZone: TimeZone): Int {
        fun startOfDay(value: Long) = Calendar.getInstance(timeZone, Locale.ROOT).apply {
            timeInMillis = value
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return ((startOfDay(toMillis) - startOfDay(fromMillis)) / 86_400_000L).toInt()
    }

    private fun dayShift(text: String): DayShift = when {
        Regex("\\bday after tomorrow\\b").containsMatchIn(text) -> DayShift.DAY_AFTER
        Regex("\\btomorrow\\b").containsMatchIn(text) -> DayShift.TOMORROW
        DAY_WORD.containsMatchIn(text) &&
            NAMED_DAYS.keys.any { Regex("\\b$it\\b").containsMatchIn(text) } -> DayShift.NAMED_DAY
        else -> DayShift.TODAY
    }

    /**
     * True when the phrase contains a H:MM reading that states its own half of the day.
     *
     * Two forms qualify:
     * - an hour above 12 ("18:30", "23:00"), which can only be a 24-hour clock;
     * - a zero-padded hour ("07:30", "09:00"), the conventional way a 24-hour clock is written.
     *
     * "7:30 PM" is not 24-hour: 7 is unpadded and a valid 12-hour hour, so the PM still applies.
     */
    private fun isTwentyFourHourReading(text: String): Boolean =
        Regex("\\b(\\d{2})[:.](\\d{2})\\b").findAll(text).any { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@any false
            val minute = match.groupValues[2].toIntOrNull() ?: return@any false
            val padded = match.groupValues[1].length == 2 && match.groupValues[1].startsWith("0")
            val clockLike = hour in 13..23 || padded
            clockLike && minute in 0..59
        }

    /** Reads a clock time from [text]; null when nothing time-like is present. */
    private fun readClock(text: String, period: Period): Clock? {
        readClockTime(text, period)?.let { return it }
        // Nothing readable as an hour. "Tomorrow morning" / "in the evening" is a day plus a
        // part of the day, which is a valid request missing only the clock time - report that
        // explicitly instead of pretending no time words were present.
        return if (Regex("\\b(morning|afternoon|evening|night)\\b").containsMatchIn(text)) {
            Clock(hour = 12, minute = 0, periodOnly = true)
        } else {
            null
        }
    }

    /** The actual clock readers: quarter/half, o'clock, H:MM, spoken H MM, bare hour. */
    private fun readClockTime(text: String, period: Period): Clock? {
        // "quarter past five", "half past five", "quarter to six", "quarter past eight"
        Regex("\\b(quarter|half)\\s+(past|to)\\s+([a-z]+|[0-9]{1,2})").find(text)?.let { match ->
            val hour = spokenNumber(match.groupValues[3]) ?: return null
            val base = to24Hour(hour, period) ?: return Clock(hour, 0, invalid = true)
            val minute = if (match.groupValues[1] == "half") 30 else 15
            return if (match.groupValues[2] == "to") {
                Clock(if (base.hour == 0) 23 else base.hour - 1, 60 - minute)
            } else {
                Clock(base.hour, minute)
            }
        }

        // "five o'clock", "5 o'clock pm", "8 o clock": the marker itself states that the number
        // is an hour. An AM/PM written right after the marker belongs to it, so it is read here
        // rather than relying on the sentence-wide period. The apostrophe may be straight (') or
        // typographic (’): speech recognizers and keyboards both produce it.
        Regex("\\b([a-z]+|[0-9]{1,2})\\s*o['\u2019]?\\s?clock\\b\\s*(a\\.?m\\.?|p\\.?m\\.?)?").find(text)?.let { match ->
            val hour = spokenNumber(match.groupValues[1])
            if (hour == null) return null
            val localPeriod = when (match.groupValues[2].replace(".", "")) {
                "am" -> Period.AM
                "pm" -> Period.PM
                else -> period
            }
            val base = to24Hour(hour, localPeriod) ?: return Clock(hour, 0, invalid = true)
            // The hour came from an explicit "o'clock", so the time is fully stated: a passed
            // time means the next occurrence, not a conflict.
            return Clock(base.hour, 0, ambiguousHalf = base.ambiguous, pinnedToday = true)
        }

        // "5:30 pm", "17:30", "5.30"
        Regex("\\b(\\d{1,2})[:.](\\d{2})\\b").find(text)?.let { match ->
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            if (minute !in 0..59) return Clock(0, 0, invalid = true)
            if (period == Period.NONE) {
                if (hour !in 0..23) return Clock(hour, 0, invalid = true)
                // A H:MM reading above 12 is a 24-hour clock ("18:30", "23:00"): the time is
                // fully stated, so "07:30" said at 10:00 is tomorrow's 07:30, not a conflict.
                return Clock(hour, minute, pinnedToday = isTwentyFourHourReading(text))
            }
            val base = to24Hour(hour, period) ?: return Clock(hour, 0, invalid = true)
            return Clock(base.hour, minute, ambiguousHalf = base.ambiguous)
        }

        // "eight thirty", "six forty five", "five fifteen"
        val words = text.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        for (index in words.indices) {
            val hour = spokenHour(words[index]) ?: continue
            for (take in 2 downTo 1) {
                val slice = words.subList(index + 1, minOf(index + 1 + take, words.size))
                if (slice.isEmpty()) continue
                val minute = spokenMinuteParts(slice) ?: continue
                val base = to24Hour(hour, period) ?: return Clock(hour, 0, invalid = true)
                return Clock(base.hour, minute, ambiguousHalf = base.ambiguous)
            }
        }

        // "5 pm", "5", "8 o'clock": the last readable hour in the sentence.
        val hour = Regex("\\b(\\d{1,2}|[a-z]+)\\b").findAll(text)
            .mapNotNull { spokenHour(it.groupValues[1]) }
            .lastOrNull()
            ?: return null
        val base = to24Hour(hour, period) ?: return Clock(hour, 0, invalid = true)
        return Clock(base.hour, 0, ambiguousHalf = base.ambiguous)
    }

    /**
     * Converts an hour and an AM/PM state to 24-hour.
     *
     * Without AM/PM, 1-12 is left literal and marked ambiguous so the caller can roll it
     * forward a day when that time has already passed.
     */
    private fun to24Hour(hour: Int, period: Period): Hour24? = when (period) {
        Period.AM -> if (hour in 1..12) Hour24(if (hour == 12) 0 else hour, false) else null
        Period.PM -> if (hour in 1..12) Hour24(if (hour == 12) 12 else hour + 12, false) else null
        Period.NONE -> when (hour) {
            in 0..23 -> Hour24(hour, hour in 1..12)
            else -> null
        }
    }

    private fun spokenHour(raw: String): Int? {
        val value = spokenNumber(raw) ?: return null
        if (value !in 0..23) return null
        // Digits are always hours when in range; a word that is a tens value ("twenty") is
        // still a valid hour ("at twenty hundred" is not used, but "three twenty" keeps 3 as
        // the hour because the minute look-ahead runs first).
        return value
    }

    /**
     * Numbers that may end a spoken clock time: "five fifteen", "six forty five".
     * Tens words are NOT accepted on their own as an hour so "at twenty past" style input
     * cannot silently become a different time.
     */
    private fun spokenMinuteParts(words: List<String>): Int? {
        if (words.isEmpty()) return null
        if (words.size == 1) {
            val single = SINGLE[words[0]] ?: return null
            return if (single in 0..59) single else null
        }
        if (words.size == 2) {
            val tens = TENS[words[0]] ?: return null
            val unit = SINGLE[words[1]] ?: return null
            if (unit in 1..9) return tens + unit
        }
        return null
    }

    /** Numeric or spoken number: "8", "eight", "twenty one". */
    private fun spokenNumber(raw: String): Int? {
        val text = raw.trim().lowercase(Locale.ROOT)
        text.toIntOrNull()?.let { return it }
        SINGLE[text]?.let { return it }
        val parts = text.split(' ', '-').filter { it.isNotEmpty() }
        if (parts.size == 2) {
            val base = TENS[parts[0]] ?: return null
            val last = SINGLE[parts[1]] ?: return null
            if (last in 1..9) return base + last
        }
        return null
    }

    private fun normalize(phrase: String): String = phrase.lowercase(Locale.ROOT)
        .replace(",", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}
