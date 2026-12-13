package com.jarvis.assistant.ui.screens

import android.content.Context
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.reminder.ReminderManager

/**
 * Provides one [ReminderManager] per process for the UI.
 *
 * The manager is stateless apart from its database handle, and the UI reads reminders through
 * a Room `Flow`, so a single shared instance is enough and avoids opening a database per
 * recomposition.
 */
internal object ReminderManagerHolder {
    @Volatile
    private var cached: ReminderManager? = null

    fun manager(context: Context): ReminderManager =
        cached ?: synchronized(this) {
            cached ?: ReminderManager
                .create(
                    context.applicationContext,
                    JarvisDatabaseFactory.create(context.applicationContext).reminderDao(),
                )
                .also { cached = it }
        }
}
