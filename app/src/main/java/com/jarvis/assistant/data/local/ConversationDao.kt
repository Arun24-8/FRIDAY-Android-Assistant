package com.jarvis.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query(
        """
        SELECT message.* FROM conversation_messages AS message
        INNER JOIN conversations AS conversation ON conversation.id = message.conversationId
        WHERE conversation.type = :type AND conversation.active = 1
        ORDER BY message.timestamp ASC, message.id ASC
        """,
    )
    fun observeActiveMessages(type: String): Flow<List<MessageEntity>>

    @Query(
        """
        SELECT conversations.id AS id, createdAt, lastActivity, COUNT(message.id) AS messageCount
        FROM conversations
        LEFT JOIN conversation_messages AS message ON message.conversationId = conversations.id
        WHERE type = :type
        GROUP BY conversations.id
        HAVING COUNT(message.id) > 0
        ORDER BY lastActivity DESC, id DESC
        """,
    )
    fun observeConversations(type: String): Flow<List<ConversationSessionSummary>>

    @Query(
        """
        SELECT conversation.id AS id,
            conversation.type AS type,
            conversation.lastActivity AS lastActivity,
            COALESCE((
                SELECT message.text
                FROM conversation_messages AS message
                WHERE message.conversationId = conversation.id
                    AND message.sender = 'USER'
                    AND TRIM(message.text) != ''
                ORDER BY message.timestamp ASC, message.id ASC
                LIMIT 1
            ), '') AS firstUserMessage
        FROM conversations AS conversation
        WHERE EXISTS (
            SELECT 1
            FROM conversation_messages AS message
            WHERE message.conversationId = conversation.id
                AND message.sender = 'USER'
                AND TRIM(message.text) != ''
        )
        ORDER BY conversation.lastActivity DESC, conversation.id DESC
        LIMIT :limit
        """,
    )
    fun observeRecentConversations(limit: Int): Flow<List<RecentConversationRow>>

    @Query(
        "SELECT * FROM conversation_messages WHERE conversationId = :conversationId " +
            "ORDER BY timestamp ASC, id ASC",
    )
    fun observeConversationMessages(conversationId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM conversations WHERE type = :type AND active = 1 LIMIT 1")
    suspend fun getActiveConversation(type: String): ConversationEntity?

    @Insert
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Insert
    suspend fun insertMessage(message: MessageEntity)

    @Query("UPDATE conversations SET active = 0 WHERE type = :type AND active = 1")
    suspend fun deactivateActiveConversation(type: String)

    @Query("UPDATE conversations SET lastActivity = :timestamp WHERE id = :conversationId")
    suspend fun updateLastActivity(conversationId: Long, timestamp: Long)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteConversation(conversationId: Long): Int

    @Query("DELETE FROM conversations WHERE type = :type")
    suspend fun deleteConversations(type: String): Int

    @Query("DELETE FROM conversations WHERE lastActivity < :cutoffMillis")
    suspend fun deleteExpiredConversations(cutoffMillis: Long): Int

    @Transaction
    suspend fun addMessage(type: String, text: String, sender: String, timestamp: Long) {
        val active = getActiveConversation(type)
        val conversationId = active?.id ?: insertConversation(
            ConversationEntity(
                type = type,
                createdAt = timestamp,
                lastActivity = timestamp,
                active = true,
            ),
        )
        insertMessage(
            MessageEntity(
                text = text,
                sender = sender,
                timestamp = timestamp,
                conversationId = conversationId,
            ),
        )
        updateLastActivity(conversationId, timestamp)
    }

    @Transaction
    suspend fun startNewConversation(type: String, timestamp: Long): Long {
        deactivateActiveConversation(type)
        return insertConversation(
            ConversationEntity(
                type = type,
                createdAt = timestamp,
                lastActivity = timestamp,
                active = true,
            ),
        )
    }
}
