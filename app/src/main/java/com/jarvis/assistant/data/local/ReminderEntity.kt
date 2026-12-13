package com.jarvis.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A reminder the user asked FRIDAY to remember.
 *
 * Rows are kept after a reminder fires, is cancelled or is completed: the Reminders
 * screen shows history, and a late or duplicated alarm is rejected by status instead of
 * ringing twice. Only [ReminderStatus.PENDING] rows may alert.
 */
@Entity(
    tableName = "reminders",
    indices = [Index(value = ["scheduledAt"]), Index(value = ["scheduleToken"])],
)
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val scheduledAt: Long,
    /** One of [ReminderStatus]. */
    val status: String = ReminderStatus.PENDING,
    /** Set when the reminder was completed, delivered or cancelled. */
    val completedAt: Long? = null,
    /**
     * Identifies one specific arming of this reminder. It changes when the reminder is
     * rescheduled or re-armed after a reboot, so an alarm left over from an older arming
     * is recognised as stale and ignored rather than alerting for the wrong schedule.
     */
    val scheduleToken: Long = 0L,
    /** When FRIDAY last asked Android to hold this reminder. Null when not armed. */
    val armedAt: Long? = null,
) {
    val isPending: Boolean get() = status == ReminderStatus.PENDING
}

object ReminderStatus {
    /** Waiting to ring. The only status that may alert. */
    const val PENDING = "PENDING"

    /** Rang; the user has not acknowledged it yet. Never rings again. */
    const val DELIVERED = "DELIVERED"

    /** Rang and was marked done. Never rings again. */
    const val COMPLETED = "COMPLETED"

    /** Cancelled by the user. Never rings again. */
    const val CANCELLED = "CANCELLED"

    val ALL = setOf(PENDING, DELIVERED, COMPLETED, CANCELLED)

    fun label(status: String): String = when (status) {
        COMPLETED -> "Completed"
        DELIVERED -> "Sounded"
        CANCELLED -> "Cancelled"
        else -> "Upcoming"
    }
}
