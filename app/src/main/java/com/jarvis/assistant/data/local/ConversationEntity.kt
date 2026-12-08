package com.jarvis.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversations",
    indices = [Index(value = ["type", "active"])],
)
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val createdAt: Long,
    val lastActivity: Long,
    val active: Boolean,
)

data class ConversationSessionSummary(
    val id: Long,
    val createdAt: Long,
    val lastActivity: Long,
    val messageCount: Int,
)

data class RecentConversationRow(
    val id: Long,
    val type: String,
    val lastActivity: Long,
    val firstUserMessage: String,
)
