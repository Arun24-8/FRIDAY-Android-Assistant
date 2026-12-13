package com.jarvis.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One alarm FRIDAY asked the phone's Clock app to create.
 *
 * Android exposes no API to read back the Clock app's alarm list, and `DISMISS_ALARM` does
 * not verify that the alarm was ours. This table is FRIDAY's own record so that "delete all
 * my alarms" can only ever remove alarms FRIDAY created, never the user's other alarms.
 *
 * The row is written only after an alarm-creation Intent was successfully handed to the
 * Clock app. Whether the Clock app actually stored it cannot be confirmed by Android; the
 * row records what FRIDAY requested.
 */
@Entity(
    tableName = "friday_alarms",
    indices = [Index(value = ["hour", "minute"]), Index(value = ["createdAt"])],
)
data class FridayAlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val hour: Int,
    val minute: Int,
    /** True once FRIDAY asked Android to delete it; the row stays for history. */
    val deleted: Boolean = false,
    val createdAt: Long,
    val deletedAt: Long? = null,
)
