package com.jarvis.assistant.timetable

import com.jarvis.assistant.data.local.StudySessionEntity
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Calendar helpers shared by the timetable model, the scheduler and the UI.
 *
 * Day-of-week is stored as a [daysMask] with bit 0 = Monday ... bit 6 = Sunday, matching
 * java.util.Calendar constants (MONDAY=2 ... SUNDAY=1) shifted by -2. Using a mask makes
 * "Monday to Friday", "daily" and arbitrary sets trivial to store, compare and serialize.
 */
object StudyDays {
    const val MONDAY = 1 shl 0
    const val TUESDAY = 1 shl 1
    const val WEDNESDAY = 1 shl 2
    const val THURSDAY = 1 shl 3
    const val FRIDAY = 1 shl 4
    const val SATURDAY = 1 shl 5
    const val SUNDAY = 1 shl 6

    const val ALL: Int = MONDAY or TUESDAY or WEDNESDAY or THURSDAY or FRIDAY or SATURDAY or SUNDAY

    fun maskOf(day: DayOfWeek): Int = 1 shl (day.value - 1)

    /** True when [day] is one of the selected weekdays. */
    fun includes(mask: Int, day: DayOfWeek): Boolean = (mask and maskOf(day)) != 0

    /** Parses "monday", "mon", "tuesday"... into a single bit. Returns null when unknown. */
    fun parseSingle(token: String): Int? {
        val normalized = token.trim().lowercase(Locale.ROOT)
        val names = mapOf(
            "mon" to MONDAY, "monday" to MONDAY,
            "tue" to TUESDAY, "tues" to TUESDAY, "tuesday" to TUESDAY,
            "wed" to WEDNESDAY, "wednes" to WEDNESDAY, "wednesday" to WEDNESDAY,
            "thu" to THURSDAY, "thur" to THURSDAY, "thurs" to THURSDAY, "thursday" to THURSDAY,
            "fri" to FRIDAY, "friday" to FRIDAY,
            "sat" to SATURDAY, "saturday" to SATURDAY,
            "sun" to SUNDAY, "sunday" to SUNDAY,
        )
        return names[normalized]
    }

    /** Combines several day tokens into one mask. Returns null if any token is unknown. */
    fun parseMany(tokens: List<String>): Int? {
        var mask = 0
        for (token in tokens) {
            val bit = parseSingle(token) ?: return null
            mask = mask or bit
        }
        return if (mask == 0) null else mask
    }

    /** True when [mask] has every bit set (all seven days). */
    fun isDaily(mask: Int): Boolean = mask == ALL

    /** True when [mask] has a single bit set. */
    fun isSingleDay(mask: Int): Boolean = mask and (mask - 1) == 0 && mask != 0
}

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Minute-of-day helpers for [LocalTime] / [StudySessionEntity]. */
fun LocalTime.toMinuteOfDay(): Int = hour * 60 + minute

fun Int.toLocalTime(): LocalTime = LocalTime.of(this / 60, this % 60)

/** Displays a minute-of-day as HH:mm (24-hour) or h:mm a depending on the device setting. */
fun formatMinuteOfDay(minute: Int, twentyFourHour: Boolean): String {
    val time = minute.toLocalTime()
    return if (twentyFourHour) {
        String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)
    } else {
        val amPm = if (time.hour < 12) "AM" else "PM"
        val hour12 = when (val h = time.hour % 12) { 0 -> 12; else -> h }
        "$hour12:${String.format(Locale.ROOT, "%02d", time.minute)} $amPm"
    }
}

/** Formats a minute-of-day as 24-hour HH:mm (used in machine-readable messages). */
fun formatMinute24(minute: Int): String = TIME_FMT.format(minute.toLocalTime())

/** Short day label for a [DayOfWeek] (Mon, Tue, ...). */
fun dayShortName(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "Mon"
    DayOfWeek.TUESDAY -> "Tue"
    DayOfWeek.WEDNESDAY -> "Wed"
    DayOfWeek.THURSDAY -> "Thu"
    DayOfWeek.FRIDAY -> "Fri"
    DayOfWeek.SATURDAY -> "Sat"
    DayOfWeek.SUNDAY -> "Sun"
}

/** Long day name. */
fun dayLongName(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "Monday"
    DayOfWeek.TUESDAY -> "Tuesday"
    DayOfWeek.WEDNESDAY -> "Wednesday"
    DayOfWeek.THURSDAY -> "Thursday"
    DayOfWeek.FRIDAY -> "Friday"
    DayOfWeek.SATURDAY -> "Saturday"
    DayOfWeek.SUNDAY -> "Sunday"
}

/** Human-readable day list for a mask, e.g. "Mon to Fri" or "Mon, Wed, Fri". */
fun describeDays(mask: Int): String {
    val days = (0 until 7).filter { bit -> (mask and (1 shl bit)) != 0 }.map { it }
    return when {
        days.isEmpty() -> ""
        days.size == 7 -> "Daily"
        days.size == 5 && days == listOf(0, 1, 2, 3, 4) -> "Mon to Fri"
        else -> days.joinToString(", ") { index -> dayLongNameFromIndex(index) }
    }
}

/** Maps a Monday-based index (0..6) to a long name. */
private fun dayLongNameFromIndex(index: Int): String = when (index) {
    0 -> "Monday"
    1 -> "Tuesday"
    2 -> "Wednesday"
    3 -> "Thursday"
    4 -> "Friday"
    5 -> "Saturday"
    6 -> "Sunday"
    else -> ""
}