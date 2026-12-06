package com.jarvis.assistant.data.repository

import com.jarvis.assistant.data.local.ConversationDao
import com.jarvis.assistant.data.local.MessageEntity
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.MessageSender
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ConversationRepository(private val dao: ConversationDao) {
    val messages: Flow<List<ConversationMessage>> =
        dao.observeMessages().map { rows -> rows.map(MessageEntity::toMessage) }

    suspend fun addMessage(text: String, sender: MessageSender) {
        dao.insert(
            MessageEntity(
                text = text,
                sender = sender.name,
                timestamp = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun clearConversation() = dao.clear()
}
