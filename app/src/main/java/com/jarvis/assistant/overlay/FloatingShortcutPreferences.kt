package com.jarvis.assistant.overlay

import android.content.Context
import androidx.core.content.edit

/**
 * The user's floating-shortcut preference and the last position of the bubble.
 *
 * The preference is the source of truth for whether the shortcut *should* be running. It is
 * written before the service is started and cleared before it is stopped, so a crash between
 * the two can be repaired on next launch instead of leaving an invisible service behind.
 */
object FloatingShortcutPreferences {
    private const val FILE = "friday_floating_shortcut"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_X = "position_x"
    private const val KEY_Y = "position_y"
    private const val KEY_ASKED_OVERLAY = "asked_overlay_permission"

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_ENABLED, enabled) }
    }

    /** Whether the overlay-permission rationale has already been shown once. */
    fun hasAskedForOverlay(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ASKED_OVERLAY, false)

    fun markAskedForOverlay(context: Context) {
        prefs(context).edit { putBoolean(KEY_ASKED_OVERLAY, true) }
    }

    /**
     * Last drag position, in pixels. Null means "never moved": the service then places the
     * bubble at a default edge position that is recomputed when the screen rotates.
     */
    fun position(context: Context): Pair<Int, Int>? {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_X) || !prefs.contains(KEY_Y)) return null
        return prefs.getInt(KEY_X, 0) to prefs.getInt(KEY_Y, 0)
    }

    fun setPosition(context: Context, x: Int, y: Int) {
        prefs(context).edit {
            putInt(KEY_X, x)
            putInt(KEY_Y, y)
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
