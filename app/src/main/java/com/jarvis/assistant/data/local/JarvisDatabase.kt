package com.jarvis.assistant.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        ReminderEntity::class,
        FridayAlarmEntity::class,
        StudySessionEntity::class,
        StudyLogEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun reminderDao(): ReminderDao
    abstract fun fridayAlarmDao(): FridayAlarmDao
    abstract fun studySessionDao(): StudySessionDao
}
