package com.jarvis.assistant.data.repository

import com.jarvis.assistant.data.local.ConversationDao
import com.jarvis.assistant.data.local.ConversationSessionSummary
import com.jarvis.assistant.model.ConversationTitle
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.model.RecentConversation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ConversationRepository(private val dao: ConversationDao) {
    val tapAndSpeakMessages = observeActiveMessages(ConversationType.TAP_AND_SPEAK)
    val wakeWordMessages = observeActiveMessages(ConversationType.WAKE_WORD)

    fun observeConversations(type: ConversationType): Flow<List<ConversationSessionSummary>> =
        dao.observeConversations(type.databaseValue)

    fun observeRecentConversations(limit: Int): Flow<List<RecentConversation>> =
        dao.observeRecentConversations(limit).map { rows ->
            rows.map { row ->
                val type = ConversationType.entries.firstOrNull {
                    it.databaseValue == row.type
                } ?: throw IllegalStateException("Unknown conversation type: ${row.type}")
                RecentConversation(
                    id = row.id,
                    type = type,
                    title = ConversationTitle.fromFirstQuestion(row.firstUserMessage),
                    lastActivity = row.lastActivity,
                )
            }
        }

    fun observeConversationMessages(conversationId: Long) =
        dao.observeConversationMessages(conversationId).map { rows -> rows.map { it.toMessage() } }

    suspend fun addMessage(
        text: String,
        sender: MessageSender,
        type: ConversationType,
    ) = dao.addMessage(type.databaseValue, text, sender.name, System.currentTimeMillis())

    suspend fun startNewConversation(type: ConversationType) =
        dao.startNewConversation(type.databaseValue, System.currentTimeMillis())

    suspend fun deleteConversation(conversationId: Long) = dao.deleteConversation(conversationId)

    suspend fun clearHistory(type: ConversationType) =
        dao.deleteConversations(type.databaseValue)

    suspend fun deleteExpiredConversations(nowMillis: Long): Int =
        dao.deleteExpiredConversations(ConversationRetentionPolicy.cutoff(nowMillis))

    private fun observeActiveMessages(type: ConversationType) =
        dao.observeActiveMessages(type.databaseValue).map { rows -> rows.map { it.toMessage() } }
}
