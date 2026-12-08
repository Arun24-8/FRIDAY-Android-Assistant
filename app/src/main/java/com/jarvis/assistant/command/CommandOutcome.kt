package com.jarvis.assistant.command

/**
 * The result of an action. Only [Completed] may be spoken as "done" — it is used when
 * Android accepted the request and performed it without further user interaction.
 */
sealed class CommandOutcome(val message: String) {
    /** The action was carried out by Android (e.g. an alarm was created). */
    class Completed(message: String) : CommandOutcome(message)

    /** A screen was opened for the user to finish the action (e.g. dialer, composer). */
    class HandedOff(message: String) : CommandOutcome(message)

    class Failed(message: String) : CommandOutcome(message)
    class NeedsClarification(message: String) : CommandOutcome(message)
}
