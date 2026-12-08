package com.jarvis.assistant.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jarvis.assistant.MainActivity
import java.util.concurrent.TimeUnit

class UpdateCheckWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        val release = GitHubReleaseClient.fetchLatest()
        val currentCode = PackageInfoCompat.getLongVersionCode(
            applicationContext.packageManager.getPackageInfo(
                applicationContext.packageName,
                0,
            ),
        )
        val preferences = applicationContext.getSharedPreferences(
            UpdatePromptPolicy.PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )

        if (release.isNewerThan(currentCode) &&
            UpdatePromptPolicy.shouldPrompt(preferences, release, currentCode)
        ) {
            showUpdateNotification(release)
        }
        Result.success()
    } catch (error: java.io.IOException) {
        Log.w(TAG, "Background release check failed; WorkManager will retry.", error)
        Result.retry()
    } catch (error: org.json.JSONException) {
        Log.w(TAG, "Background release metadata was invalid; WorkManager will retry.", error)
        Result.retry()
    }

    private fun showUpdateNotification(release: ReleaseMetadata) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "FRIDAY updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }

        val openApp = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        NotificationManagerCompat.from(applicationContext).notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("FRIDAY update available")
                .setContentText("Version ${release.versionName} is ready to install.")
                .setLargeIcon(
                    BitmapFactory.decodeResource(
                        applicationContext.resources,
                        com.jarvis.assistant.R.mipmap.ic_launcher,
                    ),
                )
                .setStyle(NotificationCompat.BigTextStyle().bigText(release.releaseNotes))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "friday_updates"
        private const val NOTIFICATION_ID = 1202
        private const val UNIQUE_WORK_NAME = "friday_periodic_update_check"
        private const val TAG = "FridayUpdateWorker"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
