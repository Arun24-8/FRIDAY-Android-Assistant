package com.jarvis.assistant.update

import androidx.core.content.edit

data class ReleaseMetadata(
    val versionCode: Long,
    val versionName: String,
    val releaseNotes: String,
    val apkFileName: String,
    val apkUrl: String,
    val sha256: String,
) {
    fun isNewerThan(installedVersionCode: Long): Boolean =
        versionCode > installedVersionCode
}

object UpdatePromptPolicy {
    const val PREFERENCES_NAME = "friday_update_preferences"
    private const val DISMISSED_VERSION_CODE = "dismissed_version_code"
    private const val DISMISSED_AT_MILLIS = "dismissed_at_millis"
    private const val REMINDER_INTERVAL_MILLIS = 7L * 24 * 60 * 60 * 1000

    fun shouldPrompt(
        preferences: android.content.SharedPreferences,
        release: ReleaseMetadata,
        installedVersionCode: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean = shouldPrompt(
        release = release,
        installedVersionCode = installedVersionCode,
        dismissedVersionCode = preferences.getLong(DISMISSED_VERSION_CODE, -1L),
        dismissedAtMillis = preferences.getLong(DISMISSED_AT_MILLIS, 0L),
        nowMillis = nowMillis,
    )

    fun shouldPrompt(
        release: ReleaseMetadata,
        installedVersionCode: Long,
        dismissedVersionCode: Long,
        dismissedAtMillis: Long,
        nowMillis: Long,
    ): Boolean {
        if (!release.isNewerThan(installedVersionCode)) return false

        if (dismissedVersionCode != release.versionCode) return true

        return nowMillis - dismissedAtMillis >= REMINDER_INTERVAL_MILLIS
    }

    fun dismiss(
        preferences: android.content.SharedPreferences,
        versionCode: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        preferences.edit {
            putLong(DISMISSED_VERSION_CODE, versionCode)
            putLong(DISMISSED_AT_MILLIS, nowMillis)
        }
    }
}
