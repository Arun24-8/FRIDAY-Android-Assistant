package com.jarvis.assistant.model

data class RecentConversation(
    val id: Long,
    val type: ConversationType,
    val title: String,
    val lastActivity: Long,
)

object ConversationTitle {
    const val MAX_LENGTH = 42

    fun fromFirstQuestion(question: String): String {
        val firstMeaningfulLine = question.lineSequence()
            .map(String::trim)
            .firstOrNull(String::isNotEmpty)
            .orEmpty()
            .replace(Regex("\\s+"), " ")
        if (firstMeaningfulLine.isEmpty()) return "Conversation"
        if (firstMeaningfulLine.length <= MAX_LENGTH) return firstMeaningfulLine
        return firstMeaningfulLine.take(MAX_LENGTH - 1).trimEnd() + "…"
    }
}
