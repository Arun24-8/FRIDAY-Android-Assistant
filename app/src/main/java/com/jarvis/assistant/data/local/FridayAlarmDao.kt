package com.jarvis.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface FridayAlarmDao {
    @Query("SELECT * FROM friday_alarms WHERE deleted = 0 ORDER BY hour ASC, minute ASC, id ASC")
    suspend fun getActiveAlarms(): List<FridayAlarmEntity>

    @Insert
    suspend fun insert(alarm: FridayAlarmEntity): Long

    @Query("SELECT * FROM friday_alarms WHERE id = :id LIMIT 1")
    suspend fun getAlarm(id: Long): FridayAlarmEntity?

    @Query("UPDATE friday_alarms SET deleted = 1, deletedAt = :deletedAt WHERE id = :id")
    suspend fun markDeleted(id: Long, deletedAt: Long): Int
}
