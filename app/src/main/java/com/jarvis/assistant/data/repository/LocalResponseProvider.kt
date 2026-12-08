package com.jarvis.assistant.data.repository

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Last-resort answers for things that are neither a device command nor a known question.
 * Anything the device can actually do is handled earlier by the command layer, so this
 * only answers conversation and explains what is supported instead of echoing the user.
 */
class LocalResponseProvider {
    fun respondTo(message: String): String {
        val text = message.trim()
        val lower = text.lowercase(Locale.ROOT)
        return when {
            lower.contains("hello") || lower == "hi" || lower.startsWith("hi ") ->
                "Hello. What would you like me to do?"
            lower.contains("how are you") ->
                "I'm operating normally and ready to assist."
            lower.contains("your name") || lower.contains("who are you") ->
                "I'm FRIDAY, your personal assistant."
            lower.contains("thank") ->
                "You're welcome."
            lower.contains("good morning") ->
                "Good morning. How can I help?"
            lower.contains("good night") ->
                "Good night."
            lower.startsWith("what can you do") || lower.startsWith("help") ->
                "I can set alarms and timers, call contacts, send messages, open apps, " +
                    "turn on the flashlight, control volume and Wi-Fi, read the battery, " +
                    "tell the time or date, list your apps, open settings, and search the web."
            Regex("\\btime\\b").containsMatchIn(lower) ->
                "It is ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())}."
            Regex("\\bdate\\b|\\bday\\b").containsMatchIn(lower) ->
                "Today is ${SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())}."
            else ->
                "I don't have a device action for that. Try things like \"set an alarm for 8 am\", " +
                    "\"open YouTube\", \"call Amma\", \"send a message to Ramu saying I'm late\", " +
                    "or \"turn on the flashlight\"."
        }
    }
}
