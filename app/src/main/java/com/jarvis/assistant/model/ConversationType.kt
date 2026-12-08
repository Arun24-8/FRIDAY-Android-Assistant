package com.jarvis.assistant.model

enum class ConversationType(val databaseValue: String, val label: String) {
    WAKE_WORD("WAKE_WORD", "Wake Word"),
    TAP_AND_SPEAK("TAP_AND_SPEAK", "Tap & Speak"),
}
