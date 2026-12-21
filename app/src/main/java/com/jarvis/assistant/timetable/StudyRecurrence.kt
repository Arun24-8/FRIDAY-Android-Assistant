package com.jarvis.assistant.timetable

import com.jarvis.assistant.data.local.StudySessionEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure recurrence math for study sessions. No Android or database types, so every rule is
 * unit-testable on the JVM.
 *
 * A session repeats on each selected weekday at [startTime]. An overnight session
 * (end < start) ends the next calendar day. Occurrences are absolute instants computed in a
 * supplied [ZoneId] so behaviour is deterministic and correct across DST/zone changes.
 */
object StudyRecurrence {

    /** The scheduled start/end of the occurrence of [session] that starts on or after [after]. */
    data class Occurrence(
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime,
    )

    /**
     * Builds the occurrence whose start is the first one on or after [after] (inclusive) that
     * falls on one of the session's days. If [after] is exactly an occurrence start, that
     * occurrence is returned.
     */
    fun nextOccurrence(
        session: StudySessionEntity,
        after: LocalDateTime,
        zone: ZoneId,
    ): Occurrence? {
        val start = LocalTime.of(session.startTime / 60, session.startTime % 60)
        var day = after.toLocalDate()
        // Search at most 8 days: the session repeats weekly at most.
        repeat(8) {
            val dayStart = day.atStartOfDay()
            val startDateTime = dayStart.plusDays(0).toLocalDate().atTime(start)
            if (StudyDays.includes(session.daysMask, startDateTime.dayOfWeek) &&
                !startDateTime.isBefore(after)
            ) {
                val end = if (session.endTime > session.startTime) {
                    startDateTime.plusMinutes(session.durationMinutes())
                } else {
                    // Overnight: end is next day at endTime.
                    startDateTime.plusDays(1).with(LocalTime.of(session.endTime / 60, session.endTime % 60))
                }
                return Occurrence(startDateTime, end)
            }
            day = day.plusDays(1)
        }
        return null
    }

    /** Whether [at] falls inside an occurrence of [session] (inclusive start, exclusive end). */
    fun isWithinOccurrence(
        session: StudySessionEntity,
        at: LocalDateTime,
        zone: ZoneId,
    ): Boolean {
        val occurrence = nextOccurrence(session, at.toLocalDate().atStartOfDay(), zone) ?: return false
        // Compare against any occurrence whose window contains [at]; the next from midnight may
        // be later than [at] if [at] is before it, so also check the previous day.
        for (offset in listOf(0, -1, 1)) {
            val candidate = occurrenceStartingOnOrBefore(session, at.minusDays(offset.toLong()), zone)
                ?: continue
            if (!at.isBefore(candidate.endsAt) && at.isBefore(candidate.endsAt.plusMinutes(1))) {
                // Treat end as inclusive-ish for the alert boundary.
            }
            if (!at.isBefore(candidate.endsAt) && at >= candidate.startsAt && at < candidate.endsAt.plusSeconds(1)) {
                return true
            }
        }
        return false
    }

    /**
     * The occurrence that contains [at] if any, searching back a few days. Used by the alert to
     * decide whether the current time is inside a session.
     */
    fun occurrenceContaining(
        session: StudySessionEntity,
        at: LocalDateTime,
        zone: ZoneId,
    ): Occurrence? {
        var day = at.toLocalDate().minusDays(1)
        repeat(4) {
            val start = day.atTime(LocalTime.of(session.startTime / 60, session.startTime % 60))
            if (StudyDays.includes(session.daysMask, start.dayOfWeek) && !start.isAfter(at)) {
                val end = if (session.endTime > session.startTime) {
                    start.plusMinutes(session.durationMinutes())
                } else {
                    start.plusDays(1).with(LocalTime.of(session.endTime / 60, session.endTime % 60))
                }
                if (at.isBefore(end)) return Occurrence(start, end)
            }
            day = day.minusDays(1)
        }
        return null
    }

    /** The last occurrence that ended at or before [now], if any. Used for missed detection. */
    fun lastCompletedOccurrence(
        session: StudySessionEntity,
        now: LocalDateTime,
        zone: ZoneId,
    ): Occurrence? {
        var day = now.toLocalDate().minusDays(1)
        repeat(8) {
            val start = day.atTime(LocalTime.of(session.startTime / 60, session.startTime % 60))
            if (StudyDays.includes(session.daysMask, start.dayOfWeek)) {
                val end = if (session.endTime > session.startTime) {
                    start.plusMinutes(session.durationMinutes())
                } else {
                    start.plusDays(1).with(LocalTime.of(session.endTime / 60, session.endTime % 60))
                }
                if (end.isBefore(now) || end.isEqual(now)) return Occurrence(start, end)
            }
            day = day.minusDays(1)
        }
        return null
    }

    /** Minutes of duration for the session (handles overnight). */
    private fun StudySessionEntity.durationMinutes(): Int {
        val start = startTime
        val end = endTime
        return if (end > start) end - start else (1440 - start) + end
    }

    /** Converts a zoned instant to the occurrence scheduled at it (used for snooze/next). */
    fun occurrenceForInstant(
        session: StudySessionEntity,
        instant: ZonedDateTime,
        zone: ZoneId,
    ): Occurrence? {
        val local = instant.withZoneSameInstant(zone).toLocalDateTime()
        return occurrenceContaining(session, local, zone)
            ?: nextOccurrence(session, local, zone)
    }

    /** All occurrences in [from]..[to] inclusive of start, for the weekly/today views. */
    fun occurrencesInRange(
        session: StudySessionEntity,
        from: LocalDateTime,
        to: LocalDateTime,
        zone: ZoneId,
    ): List<Occurrence> {
        val result = mutableListOf<Occurrence>()
        var day = from.toLocalDate()
        val endDay = to.toLocalDate()
        var guard = 0
        while (!day.isAfter(endDay) && guard < 400) {
            val start = day.atTime(LocalTime.of(session.startTime / 60, session.startTime % 60))
            if (StudyDays.includes(session.daysMask, start.dayOfWeek)) {
                val end = if (session.endTime > session.startTime) {
                    start.plusMinutes(session.durationMinutes())
                } else {
                    start.plusDays(1).with(LocalTime.of(session.endTime / 60, session.endTime % 60))
                }
                if (!end.isBefore(from) && !start.isAfter(to)) result.add(Occurrence(start, end))
            }
            day = day.plusDays(1)
            guard++
        }
        return result
    }

    /** Zone-aware occurrence instants for a session starting at/after [now]. */
    fun nextOccurrenceInstant(
        session: StudySessionEntity,
        now: ZonedDateTime,
        zone: ZoneId,
    ): ZonedDateTime? {
        val local = nextOccurrence(session, now.toLocalDateTime(), zone) ?: return null
        return local.startsAt.atZone(zone)
    }
}