package com.jarvis.assistant.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/**
 * Restores the floating shortcut after a reboot or an app update.
 *
 * Only acts when the user left the shortcut switched on *and* the overlay permission is still
 * granted. Android clears overlay windows on reboot, so without this the setting would silently
 * stop working. If the permission was revoked, the preference is cleared instead of leaving a
 * service unable to draw anything.
 */
class FloatingShortcutBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val appContext = context.applicationContext
        if (!FloatingShortcutPreferences.isEnabled(appContext)) return
        if (!Settings.canDrawOverlays(appContext)) {
            Log.w(TAG, "Shortcut was enabled but the overlay permission is gone; resetting.")
            FloatingShortcutPreferences.setEnabled(appContext, false)
            return
        }
        if (!FloatingShortcutService.start(appContext)) {
            Log.w(TAG, "Android refused to restore the floating shortcut after boot.")
        }
    }

    private companion object {
        const val TAG = "FridayShortcutBoot"
    }
}
