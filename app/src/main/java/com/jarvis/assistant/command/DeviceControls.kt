package com.jarvis.assistant.command

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.util.Locale

/**
 * Device-level operations that take effect immediately: settings toggles, volume, battery and
 * the clock. Where Android gives us a reliable result (AudioManager returns the value it set,
 * BatteryManager returns a sticky intent) we report completion; where it does not we hand off.
 */
internal class DeviceControls(private val tag: String) {

    private fun audio(activity: Activity): AudioManager =
        activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun setVolume(activity: Activity, percent: Int): CommandOutcome {
        val manager = audio(activity)
        val stream = AudioManager.STREAM_MUSIC
        val max = manager.getStreamMaxVolume(stream)
        val target = (max * percent.coerceIn(0, 100) / 100.0).toInt().coerceIn(0, max)
        // setStreamVolume returns after the value is applied; read it back to confirm.
        manager.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
        val actual = manager.getStreamVolume(stream)
        val reported = (actual * 100.0 / max).toInt()
        Log.i(tag, "Volume set to $actual/$max (reported $reported%)")
        return CommandOutcome.Completed("Media volume set to $reported percent.")
    }

    fun adjustVolume(activity: Activity, up: Boolean): CommandOutcome {
        val manager = audio(activity)
        manager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI,
        )
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val actual = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val percent = (actual * 100.0 / max).toInt()
        return CommandOutcome.Completed("Volume ${if (up) "raised" else "lowered"} to $percent percent.")
    }

    fun mute(activity: Activity, mute: Boolean): CommandOutcome {
        val manager = audio(activity)
        val target = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        } else {
            @Suppress("DEPRECATION")
            manager.setStreamMute(AudioManager.STREAM_MUSIC, mute)
        }
        val isMuted = manager.isStreamMute(AudioManager.STREAM_MUSIC)
        return if (isMuted == mute) {
            CommandOutcome.Completed(if (mute) "Muted." else "Unmuted.")
        } else {
            CommandOutcome.Failed("Android did not change the mute state.")
        }
    }

    fun battery(activity: Activity): CommandOutcome {
        val manager = activity.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val intent = activity.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (level !in 0..100) return CommandOutcome.Failed("I couldn't read the battery level.")
        return CommandOutcome.Completed("Battery is at $level percent${if (charging) " and charging" else ""}.")
    }

    fun time(): CommandOutcome {
        val now = java.util.Date()
        val formatted = java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(now)
        return CommandOutcome.Completed("It is $formatted.")
    }

    fun date(): CommandOutcome {
        val formatted = java.text.SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault())
            .format(java.util.Date())
        return CommandOutcome.Completed("Today is $formatted.")
    }

    /**
     * WifiManager.setWifiEnabled is deprecated and returns false on Android 10+ for normal
     * apps, so we verify the return value and fall back to the settings panel instead of
     * pretending the toggle worked.
     */
    @Suppress("DEPRECATION")
    fun toggleWifi(activity: Activity, enable: Boolean): CommandOutcome {
        return try {
            val manager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val accepted = manager.setWifiEnabled(enable)
            Log.i(tag, "setWifiEnabled($enable) returned $accepted")
            if (accepted) {
                CommandOutcome.Completed("Wi-Fi ${if (enable) "turned on" else "turned off"}.")
            } else {
                activity.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                CommandOutcome.HandedOff(
                    "Android does not allow apps to switch Wi-Fi directly on this version, so I opened Wi-Fi settings.",
                )
            }
        } catch (error: SecurityException) {
            Log.w(tag, "Wi-Fi toggle blocked", error)
            CommandOutcome.Failed("Wi-Fi control is not permitted for this app.")
        }
    }

    fun toggleBluetooth(activity: Activity, enable: Boolean): CommandOutcome {
        // Programmatic Bluetooth toggling was removed in Android 13 and needs a privileged
        // permission before that, so the settings panel is the only reliable route.
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        activity.startActivity(intent)
        return CommandOutcome.HandedOff(
            "Android no longer lets apps switch Bluetooth directly, so I opened Bluetooth settings for you.",
        )
    }

    @Suppress("DEPRECATION")
    fun toggleFlashlight(activity: Activity, enable: Boolean): CommandOutcome {
        return try {
            val manager = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return CommandOutcome.Failed("This device has no flashlight.")
            manager.setTorchMode(cameraId, enable)
            CommandOutcome.Completed(
                "Flashlight ${if (enable) "turned on" else "turned off"}.",
            )
        } catch (error: Exception) {
            Log.w(tag, "Flashlight unavailable", error)
            CommandOutcome.Failed("The flashlight is not available right now.")
        }
    }

    @Suppress("DEPRECATION")
    fun listApps(activity: Activity): CommandOutcome {
        val pm = activity.packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_ALL,
        )
            .filter { it.activityInfo.exported && it.activityInfo.enabled }
            .distinctBy { it.activityInfo.packageName }
            .map { it.loadLabel(pm).toString() }
            .sorted()
        if (apps.isEmpty()) return CommandOutcome.Failed("I couldn't read the installed applications.")
        return CommandOutcome.Completed(
            "You have ${apps.size} apps installed: ${apps.take(12).joinToString(", ")}" +
                if (apps.size > 12) ", and more." else ".",
        )
    }

    fun openSettings(activity: Activity, page: String): CommandOutcome {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "data", "network" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "date", "time" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        activity.startActivity(Intent(action))
        return CommandOutcome.HandedOff("Opened the ${if (page.isBlank()) "main" else page} settings.")
    }

    fun webSearch(activity: Activity, query: String): CommandOutcome {
        activity.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}")),
        )
        return CommandOutcome.HandedOff("Searched the web for \"$query\".")
    }

    fun home(activity: Activity): CommandOutcome {
        activity.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        return CommandOutcome.Completed("Going to the home screen.")
    }
}
