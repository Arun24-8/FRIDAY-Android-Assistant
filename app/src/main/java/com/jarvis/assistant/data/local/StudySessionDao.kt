package com.jarvis.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface StudySessionDao {
    @Query("SELECT * FROM study_sessions ORDER BY startTime ASC, id ASC")
    fun observeSessions(): Flow<List<StudySessionEntity>>

    @Query("SELECT * FROM study_sessions ORDER BY startTime ASC, id ASC")
    suspend fun getSessions(): List<StudySessionEntity>

    @Query("SELECT * FROM study_sessions WHERE id = :id LIMIT 1")
    suspend fun getSession(id: Long): StudySessionEntity?

    @Insert
    suspend fun insert(session: StudySessionEntity): Long

    @Update
    suspend fun update(session: StudySessionEntity): Int

    @Query("DELETE FROM study_sessions WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM study_sessions")
    suspend fun deleteAll(): Int

    // ---- Occurrence logs -------------------------------------------------------------

    @Query("SELECT * FROM study_logs WHERE sessionId = :sessionId ORDER BY startsAt ASC")
    suspend fun logsForSession(sessionId: Long): List<StudyLogEntity>

    @Query("SELECT * FROM study_logs WHERE startsAt BETWEEN :from AND :to ORDER BY startsAt ASC")
    suspend fun logsBetween(from: Long, to: Long): List<StudyLogEntity>

    @Query("SELECT * FROM study_logs WHERE startsAt BETWEEN :from AND :to ORDER BY startsAt ASC")
    fun observeLogsBetween(from: Long, to: Long): Flow<List<StudyLogEntity>>

    @Query("SELECT * FROM study_logs WHERE id = :id LIMIT 1")
    suspend fun getLog(id: Long): StudyLogEntity?

    /** Returns the existing log for this occurrence, or inserts one and returns it. */
    @Query(
        """
        SELECT * FROM study_logs
        WHERE sessionId = :sessionId AND startsAt = :startsAt LIMIT 1
        """,
    )
    suspend fun findLog(sessionId: Long, startsAt: Long): StudyLogEntity?

    @Insert
    suspend fun insertLog(log: StudyLogEntity): Long

    @Update
    suspend fun updateLog(log: StudyLogEntity): Int

    /**
     * Atomic transition so a duplicate notification/action cannot change a log twice. Returns
     * 0 when the log is not in [expectedStatus], which is how a second tap is ignored.
     */
    @Query(
        """
        UPDATE study_logs SET status = :status, actualStartAt = :actualStartAt,
               completedAt = :completedAt, snoozeCount = :snoozeCount, nextAlertAt = :nextAlertAt
        WHERE id = :id AND status = :expectedStatus
        """,
    )
    suspend fun transitionLog(
        id: Long,
        status: String,
        actualStartAt: Long?,
        completedAt: Long?,
        snoozeCount: Int,
        nextAlertAt: Long?,
        expectedStatus: String,
    ): Int

    /**
     * Marks pending logs whose window has fully ended as missed. Returns the count updated so
     * the caller reports honestly instead of silently deleting history.
     */
    @Query(
        """
        UPDATE study_logs SET status = 'MISSED'
        WHERE sessionId = :sessionId AND status = 'PENDING' AND endsAt <= :now
        """,
    )
    suspend fun markMissed(sessionId: Long, now: Long): Int

    @Query(
        """
        UPDATE study_logs SET status = 'MISSED'
        WHERE status = 'PENDING' AND endsAt <= :now
        """,
    )
    suspend fun markAllMissed(now: Long): Int
}