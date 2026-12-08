package com.jarvis.assistant.data.repository

object ConversationRetentionPolicy {
    const val RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1000

    fun cutoff(nowMillis: Long): Long = nowMillis - RETENTION_MILLIS
}
