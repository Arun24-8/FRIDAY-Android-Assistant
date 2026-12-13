package com.jarvis.assistant.reminder

import com.jarvis.assistant.data.local.ReminderEntity

/**
 * Minimal scheduling seam so [ReminderManager] can be unit-tested without Android.
 *
 * The production implementation is [AlarmManagerReminderScheduler]; a failure must be
 * thrown so the manager can roll back and avoid claiming a reminder was set.
 */
internal interface ReminderScheduler {
    /**
     * Arms the reminder.
     *
     * @param replaceExisting true when an earlier arming of the same reminder must be
     *   replaced rather than kept.
     */
    suspend fun schedule(reminder: ReminderEntity, replaceExisting: Boolean)

    /** Disarms the reminder identified by its schedule token. */
    suspend fun cancel(reminder: ReminderEntity)

    /** Disarms by id, used when only the id is known. */
    suspend fun cancel(reminderId: Long)
}
