package com.jarvis.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {
    /** Every reminder, in schedule order, for the Reminders screen. */
    @Query("SELECT * FROM reminders ORDER BY scheduledAt ASC, id ASC")
    fun observeReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE status = 'PENDING' ORDER BY scheduledAt ASC, id ASC")
    fun observePendingReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders ORDER BY scheduledAt ASC, id ASC")
    suspend fun getReminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE status = 'PENDING' ORDER BY scheduledAt ASC, id ASC")
    suspend fun getPendingReminders(): List<ReminderEntity>

    /** Pending reminders whose time has arrived; used by the startup catch-up sweep. */
    @Query("SELECT * FROM reminders WHERE status = 'PENDING' AND scheduledAt <= :now ORDER BY scheduledAt ASC")
    suspend fun getDueReminders(now: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getReminder(id: Long): ReminderEntity?

    /**
     * Finds an identical pending reminder so one voice command cannot create two rows.
     * Titles compare case-insensitively; the window tolerates a few seconds of
     * re-recognition drift between two utterances of the same sentence.
     */
    @Query(
        """
        SELECT * FROM reminders
        WHERE status = 'PENDING'
            AND LOWER(TRIM(title)) = LOWER(TRIM(:title))
            AND scheduledAt BETWEEN :scheduledAt - :toleranceMillis AND :scheduledAt + :toleranceMillis
        LIMIT 1
        """,
    )
    suspend fun findDuplicate(title: String, scheduledAt: Long, toleranceMillis: Long): ReminderEntity?

    /** Pending reminders matching a spoken title fragment, for "cancel my TCS exam reminder". */
    @Query(
        """
        SELECT * FROM reminders
        WHERE status = 'PENDING' AND LOWER(title) LIKE '%' || LOWER(:fragment) || '%'
        ORDER BY scheduledAt ASC
        """,
    )
    suspend fun findPendingByTitle(fragment: String): List<ReminderEntity>

    @Insert
    suspend fun insert(reminder: ReminderEntity): Long

    @Update
    suspend fun update(reminder: ReminderEntity): Int

    @Query("UPDATE reminders SET scheduledAt = :scheduledAt, scheduleToken = :token, armedAt = :armedAt WHERE id = :id")
    suspend fun updateSchedule(id: Long, scheduledAt: Long, token: Long, armedAt: Long?): Int

    /**
     * Atomically records delivery. Returns 0 when the reminder was cancelled, completed or
     * already delivered, which is how a second ringtone or notification is prevented.
     */
    @Query(
        """
        UPDATE reminders SET status = 'DELIVERED', completedAt = :timestamp
        WHERE id = :id AND status = 'PENDING'
        """,
    )
    suspend fun markDelivered(id: Long, timestamp: Long): Int

    @Query(
        """
        UPDATE reminders SET status = 'COMPLETED', completedAt = :timestamp
        WHERE id = :id AND status != 'COMPLETED'
        """,
    )
    suspend fun markCompleted(id: Long, timestamp: Long): Int

    @Query(
        """
        UPDATE reminders SET status = 'CANCELLED', completedAt = :timestamp
        WHERE id = :id AND status = 'PENDING'
        """,
    )
    suspend fun markCancelled(id: Long, timestamp: Long): Int

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM reminders WHERE status != 'PENDING'")
    suspend fun deleteResolved(): Int
}
