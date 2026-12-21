package com.jarvis.assistant.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.repository.AssistantPreferences

/**
 * Restores background wake-word listening after a reboot or an app update.
 *
 * Android stops every started service at reboot and a package update kills the process, so
 * without this the user's "background listening" switch would silently turn off after a
 * restart. It only acts when the user left wake-word listening switched on, the microphone
 * permission is still granted, and notifications can be posted (the microphone foreground
 * service requires the persistent notification). No permission is ever requested here.
 */
class WakeWordBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val appContext = context.applicationContext
        if (!AssistantPreferences.isWakeWordRequested(appContext)) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Wake word was enabled but microphone permission is gone; clearing the preference.")
            AssistantPreferences.setWakeWordRequested(appContext, false)
            return
        }
        try {
            WakeWordService.start(appContext)
            Log.i(TAG, "Background wake-word listening restored after ${intent.action}.")
        } catch (error: RuntimeException) {
            // Android can refuse a foreground-service start from a background broadcast on
            // some builds. The preference is kept so the next app launch can retry.
            Log.w(TAG, "Android refused to restore background wake-word listening.", error)
        }
    }

    private companion object {
        const val TAG = "FridayWakeWordBoot"
    }
}
