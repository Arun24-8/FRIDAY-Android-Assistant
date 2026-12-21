package com.jarvis.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A recurring (or one-time) study session.
 *
 * The session owns its own weekly pattern, not a list of alarms. [daysMask] is a bitmask where
 * bit 0 = Monday ... bit 6 = Sunday (matching java.util.Calendar constants). [startTime] and
 * [endTime] are minute-of-day values (0..1439) so a session can span midnight (end < start)
 * without storing a date.
 *
 * [status] is the lifecycle of the *definition*: PAUSED stops future alerts but keeps the
 * session and its history. Per-occurrence outcomes are stored separately in [StudyLogEntity],
 * because "which Monday was missed" is not derivable from the definition.
 */
@Entity(
    tableName = "study_sessions",
    indices = [
        Index(value = ["status"]),
        Index(value = ["startTime"]),
    ],
)
data class StudySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subject: String,
    val topic: String? = null,
    val notes: String? = null,
    /** 0..1439, minute of day. */
    val startTime: Int,
    /** 0..1439, minute of day. May be smaller than [startTime] for an overnight session. */
    val endTime: Int,
    /** Bitmask: bit 0 = Monday ... bit 6 = Sunday. */
    val daysMask: Int,
    /** When true an alert is armed at every future occurrence. */
    val reminderEnabled: Boolean = true,
    /** Ringtone reference (see StudyTimetableSound) for this session; null = default. */
    val soundRef: String? = null,
    val status: String = StudySessionStatus.ACTIVE,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val isPaused: Boolean get() = status == StudySessionStatus.PAUSED
    val isActive: Boolean get() = status == StudySessionStatus.ACTIVE
}

/**
 * What happened at one occurrence of a study session.
 *
 * A row exists only for occurrences that actually happened or were recorded, so a never
 * reached session is not "missed" until its window has fully passed. This keeps the timetable
 * honest without writing a row for every future occurrence.
 */
@Entity(
    tableName = "study_logs",
    indices = [
        Index(value = ["sessionId", "startsAt"], unique = true),
        Index(value = ["startsAt"]),
        Index(value = ["status"]),
    ],
)
data class StudyLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    /** Scheduled start of this occurrence in epoch millis. */
    val startsAt: Long,
    /** Scheduled end of this occurrence. */
    val endsAt: Long,
    val subject: String,
    /** STARTED, COMPLETED, MISSED, DISMISSED, SNOOZED, PENDING. */
    val status: String = StudyLogStatus.PENDING,
    val actualStartAt: Long? = null,
    val completedAt: Long? = null,
    /** Snooze count and the next alert instant for a snoozed occurrence. */
    val snoozeCount: Int = 0,
    val nextAlertAt: Long? = null,
    val note: String? = null,
)