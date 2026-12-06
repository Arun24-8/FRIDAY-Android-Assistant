package com.jarvis.assistant.data.repository

class LocalResponseProvider {
    fun respondTo(message: String): String {
        val text = message.trim()
        val lower = text.lowercase()
        return when {
            lower.contains("hello") || lower.contains("hi") ->
                "Hello. It's good to hear from you. How can I help?"
            lower.contains("how are you") ->
                "I'm operating normally and ready to assist."
            lower.contains("your name") || lower.contains("who are you") ->
                "I'm JARVIS, your personal assistant."
            lower.contains("time") ->
                "The current time is ${
                    java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
                        .format(java.util.Date())
                }."
            else ->
                "I heard you say: \"$text\". I'm using simple on-device response logic for now."
        }
    }
}
