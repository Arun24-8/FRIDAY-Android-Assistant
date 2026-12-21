package com.jarvis.assistant.data.local

/**
 * Lifecycle of a study session definition (not of an individual occurrence).
 *
 * A paused session is kept in the database but stops receiving alerts; its past logs remain
 * visible in history.
 */
object StudySessionStatus {
    /** Active: occurrences can alert. */
    const val ACTIVE = "ACTIVE"

    /** Paused: the definition is kept but future occurrences do not alert. */
    const val PAUSED = "PAUSED"

    val ALL = setOf(ACTIVE, PAUSED)

    fun label(status: String): String = if (status == PAUSED) "Paused" else "Active"
}

/**
 * What happened at one occurrence of a study session.
 *
 * A row exists only for occurrences that actually happened or were recorded, so a never
 * reached session is not "missed" until its window has fully passed. This keeps the timetable
 * honest without writing a row for every future occurrence.
 */
object StudyLogStatus {
    /** The occurrence window has not been reached/acknowledged yet. */
    const val PENDING = "PENDING"

    /** The user pressed Start (or the session began). */
    const val STARTED = "STARTED"

    /** The user pressed Done. */
    const val COMPLETED = "COMPLETED"

    /** The window passed with no action: reported as missed, never deleted. */
    const val MISSED = "MISSED"

    /** The user dismissed the alert without completing. */
    const val DISMISSED = "DISMISSED"

    /** A snooze is outstanding; a new alert is pending at [nextAlertAt]. */
    const val SNOOZED = "SNOOZED"

    val ALL = setOf(PENDING, STARTED, COMPLETED, MISSED, DISMISSED, SNOOZED)

    fun label(status: String): String = when (status) {
        STARTED -> "Started"
        COMPLETED -> "Completed"
        MISSED -> "Missed"
        DISMISSED -> "Dismissed"
        SNOOZED -> "Snoozed"
        else -> "Upcoming"
    }
}