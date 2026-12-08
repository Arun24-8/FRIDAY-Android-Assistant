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
