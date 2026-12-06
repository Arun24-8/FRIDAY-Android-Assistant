package com.jarvis.assistant.model

enum class MessageSender {
    USER,
    ASSISTANT,
}

data class ConversationMessage(
    val id: Long,
    val text: String,
    val sender: MessageSender,
    val timestamp: Long,
)
