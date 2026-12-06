package com.jarvis.assistant.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.MessageSender

@Entity(tableName = "conversation_messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val sender: String,
    val timestamp: Long,
) {
    fun toMessage() = ConversationMessage(
        id = id,
        text = text,
        sender = MessageSender.valueOf(sender),
        timestamp = timestamp,
    )
}
