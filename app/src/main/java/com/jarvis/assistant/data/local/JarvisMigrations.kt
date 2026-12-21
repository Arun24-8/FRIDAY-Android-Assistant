package com.jarvis.assistant.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS conversations (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                type TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                lastActivity INTEGER NOT NULL,
                active INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO conversations (id, type, createdAt, lastActivity, active)
            SELECT 1, 'TAP_AND_SPEAK',
                (SELECT MIN(timestamp) FROM conversation_messages),
                (SELECT MAX(timestamp) FROM conversation_messages),
                1
            WHERE EXISTS (SELECT 1 FROM conversation_messages)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE conversation_messages_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                text TEXT NOT NULL,
                sender TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                conversationId INTEGER NOT NULL,
                FOREIGN KEY(conversationId) REFERENCES conversations(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO conversation_messages_new (id, text, sender, timestamp, conversationId)
            SELECT id, text, sender, timestamp, 1
            FROM conversation_messages
            WHERE EXISTS (SELECT 1 FROM conversations WHERE id = 1)
            """.trimIndent(),
        )
        db.execSQL("DROP TABLE conversation_messages")
        db.execSQL("ALTER TABLE conversation_messages_new RENAME TO conversation_messages")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_conversations_type_active ON conversations(type, active)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_conversation_messages_conversationId " +
                "ON conversation_messages(conversationId)",
        )
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS reminders (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                title TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                scheduledAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_reminders_scheduledAt ON reminders(scheduledAt)",
        )
    }
}

/**
 * Adds the reminder state machine and the FRIDAY alarm registry.
 *
 * Purely additive: existing reminder rows keep their id, title, creation time and schedule,
 * are marked PENDING, and get a stable [ReminderEntity.scheduleToken] derived from the row
 * id so no alert identity is shared between two reminders. Conversations are untouched.
 *
 * Column order and defaults must match [ReminderEntity] and [FridayAlarmEntity] exactly:
 * Room validates the migrated schema against the entities at open time.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE reminders ADD COLUMN scheduleToken INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE reminders ADD COLUMN status TEXT NOT NULL DEFAULT 'PENDING'")
        db.execSQL("ALTER TABLE reminders ADD COLUMN completedAt INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE reminders ADD COLUMN armedAt INTEGER DEFAULT NULL")
        db.execSQL("UPDATE reminders SET scheduleToken = id WHERE scheduleToken = 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reminders_scheduleToken ON reminders(scheduleToken)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS friday_alarms (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                hour INTEGER NOT NULL,
                minute INTEGER NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0,
                createdAt INTEGER NOT NULL,
                deletedAt INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_friday_alarms_hour_minute " +
                "ON friday_alarms(hour, minute)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_friday_alarms_createdAt " +
                "ON friday_alarms(createdAt)",
        )
    }
}

/**
 * Adds the study timetable: session definitions plus per-occurrence logs.
 *
 * Purely additive and creates new tables only, so every existing conversation, reminder and
 * alarm row is untouched. Sessions store their weekly pattern as a day bitmask and start/end
 * as minute-of-day, which keeps recurring rules portable and free of time-zone surprises.
 * Logs are written lazily (one row per occurrence that actually happened or was recorded) so
 * the database does not grow a row for every future occurrence.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS study_sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                subject TEXT NOT NULL,
                topic TEXT,
                notes TEXT,
                startTime INTEGER NOT NULL,
                endTime INTEGER NOT NULL,
                daysMask INTEGER NOT NULL,
                reminderEnabled INTEGER NOT NULL DEFAULT 1,
                soundRef TEXT,
                status TEXT NOT NULL DEFAULT 'ACTIVE',
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_study_sessions_status ON study_sessions(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_study_sessions_startTime ON study_sessions(startTime)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS study_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                sessionId INTEGER NOT NULL,
                startsAt INTEGER NOT NULL,
                endsAt INTEGER NOT NULL,
                subject TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'PENDING',
                actualStartAt INTEGER,
                completedAt INTEGER,
                snoozeCount INTEGER NOT NULL DEFAULT 0,
                nextAlertAt INTEGER,
                note TEXT,
                FOREIGN KEY(sessionId) REFERENCES study_sessions(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS " +
                "index_study_logs_sessionId_startsAt ON study_logs(sessionId, startsAt)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_study_logs_startsAt ON study_logs(startsAt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_study_logs_status ON study_logs(status)")
    }
}
