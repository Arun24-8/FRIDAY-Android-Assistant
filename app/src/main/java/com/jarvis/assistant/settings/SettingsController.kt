package com.jarvis.assistant.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.overlay.FloatingShortcutPreferences
import com.jarvis.assistant.overlay.FloatingShortcutService
import com.jarvis.assistant.reminder.ReminderSoundPicker
import com.jarvis.assistant.reminder.ReminderSoundPreferences
import com.jarvis.assistant.reminder.ReminderSoundSource
import com.jarvis.assistant.reminder.ReminderSoundSource.System
import com.jarvis.assistant.reminder.ReminderSoundSource.LocalFile
import com.jarvis.assistant.ui.screens.FloatingShortcutSettings
import com.jarvis.assistant.ui.screens.ReminderSoundSettings
import com.jarvis.assistant.voice.ShortcutMode
import com.jarvis.assistant.voice.ShortcutRuntime

/**
 * Turns the user's actions in Settings into real permission flows and service calls.
 *
 * Kept out of the Activity so the lifecycle rules are in one place and can be reasoned about:
 * the overlay permission is only ever requested when the user enables the shortcut, and it is
 * requested by opening Android's own settings screen - never by a silent grant or a `pm grant`.
 */
class SettingsController(private val context: Context) {

    private val appContext = context.applicationContext
    private var preview: Ringtone? = null
    private var previewPlayer: android.media.MediaPlayer? = null

    // -- Floating shortcut ------------------------------------------------------------------

    fun floatingShortcutSettings(): FloatingShortcutSettings {
        val overlayGranted = Settings.canDrawOverlays(appContext)
        val notificationsGranted = NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        val running = ShortcutRuntime.state.value.mode != ShortcutMode.HIDDEN
        val enabled = FloatingShortcutPreferences.isEnabled(appContext)
        val status = when {
            !enabled -> "Off (disabled)"
            !overlayGranted -> "Permission required"
            running -> "Running"
            else -> "Enabled, but not running"
        }
        return FloatingShortcutSettings(
            enabled = enabled,
            overlayGranted = overlayGranted,
            notificationsGranted = notificationsGranted,
            serviceRunning = running,
            serviceStatus = status,
            batteryUnrestricted = isBatteryUnrestricted(),
            aggressiveBatteryManager = isVivoFamily(),
        )
    }

    /**
     * Enables the shortcut.
     *
     * @return a message to show when the user has to do something in Android first, or null
     *   when the service was started.
     */
    fun enableFloatingShortcut(): String? {
        if (!Settings.canDrawOverlays(appContext)) {
            FloatingShortcutPreferences.markAskedForOverlay(appContext)
            return openOverlaySettings()
        }
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
            return "Allow FRIDAY to show notifications, then turn the shortcut on again. " +
                "Android requires a notification for the service that keeps the shortcut alive."
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return "Allow microphone access first: the shortcut needs it to hear your command."
        }
        FloatingShortcutPreferences.setEnabled(appContext, true)
        return if (FloatingShortcutService.start(appContext)) {
            null
        } else {
            FloatingShortcutPreferences.setEnabled(appContext, false)
            "Android refused to start the shortcut service. Try again after allowing FRIDAY to run in the background."
        }
    }

    fun disableFloatingShortcut() {
        FloatingShortcutPreferences.setEnabled(appContext, false)
        FloatingShortcutService.stop(appContext)
        ShortcutRuntime.hide()
    }

    fun restartFloatingShortcut(): String? {
        FloatingShortcutService.stop(appContext)
        FloatingShortcutPreferences.setEnabled(appContext, true)
        return if (FloatingShortcutService.start(appContext)) null else {
            FloatingShortcutPreferences.setEnabled(appContext, false)
            "FRIDAY could not restart the shortcut service."
        }
    }

    fun stopFloatingShortcutService() {
        FloatingShortcutService.stop(appContext)
        FloatingShortcutPreferences.setEnabled(appContext, false)
        ShortcutRuntime.hide()
    }

    /** Opens Android's overlay permission screen for this app. Returns a message if it fails. */
    fun openOverlaySettings(): String? = try {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        null
    } catch (error: android.content.ActivityNotFoundException) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            null
        } catch (second: Exception) {
            "Open Android Settings \u2192 Apps \u2192 FRIDAY \u2192 Display over other apps."
        }
    }

    private fun isBatteryUnrestricted(): Boolean {
        val manager = appContext.getSystemService(PowerManager::class.java) ?: return false
        return manager.isIgnoringBatteryOptimizations(appContext.packageName)
    }

    private fun isVivoFamily(): Boolean {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        return listOf("vivo", "iqoo", "oppo", "realme", "oneplus", "xiaomi", "redmi", "poco")
            .any { manufacturer.contains(it) || brand.contains(it) }
    }

    // -- Reminder sound ---------------------------------------------------------------------

    fun reminderSoundSettings(message: String? = null, previewing: Boolean = false): ReminderSoundSettings {
        val source = ReminderSoundPreferences.source(appContext)
        val kind = when (source) {
            ReminderSoundSource.Default -> "default"
            is System -> "system"
            is LocalFile -> "file"
        }
        return ReminderSoundSettings(
            currentName = ReminderSoundPreferences.displayName(appContext),
            kind = kind,
            previewing = previewing,
            message = message,
        )
    }

    /** Sets a ringtone chosen with `RingtoneManager.ACTION_RINGTONE_PICKER`. */
    fun setSystemRingtone(uri: Uri) {
        val title = runCatching {
            RingtoneManager.getRingtone(appContext, uri)?.getTitle(appContext)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Phone ringtone"
        ReminderSoundPreferences.setSystem(appContext, uri, title)
    }

    /** Imports a file the user picked with the document picker. */
    fun importSoundFile(uri: Uri, displayName: String?): String? =
        when (val result = ReminderSoundPicker.import(appContext, uri, displayName)) {
            is ReminderSoundPicker.Result.Saved -> null
            is ReminderSoundPicker.Result.Refused -> result.message
        }

    /** Plays the current sound once, at alarm volume, so the user can judge it. */
    fun previewSound(): String? {
        stopPreview()
        val uri = ReminderSoundPreferences.playableUri(appContext)
            ?: return "This device has no alarm sound available."
        return try {
            if (uri.scheme == "file") {
                previewPlayer = android.media.MediaPlayer().apply {
                    setAudioAttributes(alarmAttributes())
                    setDataSource(appContext, uri)
                    setOnCompletionListener { stopPreview() }
                    prepare()
                    start()
                }
            } else {
                preview = RingtoneManager.getRingtone(appContext, uri)?.apply {
                    audioAttributes = alarmAttributes()
                    // Ringtone.setLooping is API 28+; a preview is a single play either way.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = false
                    play()
                }
            }
            null
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not preview the reminder sound.", error)
            stopPreview()
            "FRIDAY could not play that sound."
        }
    }

    fun stopPreview() {
        runCatching { preview?.stop() }
        preview = null
        runCatching {
            previewPlayer?.stop()
            previewPlayer?.release()
        }
        previewPlayer = null
    }

    fun resetReminderSound() {
        stopPreview()
        ReminderSoundPicker.removeCustomFile(appContext)
        ReminderSoundPreferences.reset(appContext)
    }

    private fun alarmAttributes() = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_ALARM)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private companion object {
        const val TAG = "FridaySettings"
    }
}

/** Opens the system ringtone picker, pre-selected on the current choice. */
fun ringtonePickerIntent(context: Context): Intent {
    val current = ReminderSoundPreferences.source(context)
    return Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "FRIDAY reminder sound")
        if (current is System) putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(current.uri))
        else putExtra(
            RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI,
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
        )
    }
}

/** Opens the system document picker filtered to audio. */
fun soundFilePickerIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
    addCategory(Intent.CATEGORY_OPENABLE)
    type = "audio/*"
    putExtra(
        Intent.EXTRA_MIME_TYPES,
        arrayOf("audio/mpeg", "audio/mp4", "audio/aac", "audio/ogg", "audio/opus",
            "audio/wav", "audio/x-wav", "audio/flac", "audio/amr", "audio/3gpp"),
    )
}

/** Whether the device volume stream for alarms can play a preview. */
@Suppress("unused")
fun alarmVolume(context: Context): Int =
    context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM)
