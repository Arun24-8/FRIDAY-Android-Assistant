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
        return respondToKnown(message) ?: (
            "I don't have a device action for that. Try things like \"set an alarm for 8 am\", " +
                "\"open YouTube\", \"call Amma\", \"send a message to Ramu saying I'm late\", " +
                "or \"turn on the flashlight\"."
            )
    }

    fun respondToKnown(message: String): String? {
        val text = message.trim()
        val lower = text.lowercase(Locale.ROOT)
        val normalized = lower.trimEnd('.', '!', '?', ',').trim()
        return when {
            normalized.matches(Regex("^(?:hello|hi|hey)(?: friday)?$")) ->
                "Hello. What would you like me to do?"
            normalized == "how are you" ->
                "I'm operating normally and ready to assist."
            normalized.contains("your name") || normalized == "who are you" ->
                "I'm FRIDAY, your personal assistant."
            normalized.startsWith("thank") ->
                "You're welcome."
            normalized == "good morning" ->
                "Good morning. How can I help?"
            normalized == "good night" ->
                "Good night."
            normalized.startsWith("what can you do") || normalized == "help" ||
                normalized.startsWith("help me") ->
                "I can set alarms and timers, call contacts, send messages, open apps, " +
                    "turn on the flashlight, control volume and Wi-Fi, read the battery, " +
                    "tell the time or date, list your apps, open settings, and search the web."
            Regex("^(?:what(?:'s| is) (?:the )?time|what time is it|tell me (?:the )?time|time now|current time)$")
                .matches(normalized) ->
                "It is ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())}."
            Regex("^(?:what(?:'s| is) (?:the )?(?:date|today|today's date)|what day is it|what is today|tell me (?:the )?date|date today)$")
                .matches(normalized) ->
                "Today is ${SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())}."
            else -> null
        }
    }
}
