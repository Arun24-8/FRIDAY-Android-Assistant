package com.jarvis.assistant.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.data.local.ReminderEntity
import com.jarvis.assistant.data.local.ReminderStatus
import com.jarvis.assistant.data.repository.AssistantPreferences
import com.jarvis.assistant.voice.SpeechOutputController
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Rings, speaks and notifies for one reminder.
 *
 * Reliability details that matter on real phones:
 * - A short partial wake lock keeps the CPU alive while the screen is off so the ringtone
 *   starts immediately instead of on the next wake-up.
 * - The ringtone always stops after [RING_TIMEOUT_MS], and the service stops itself. A
 *   reminder can never ring forever even if the user never touches the phone.
 * - A notification channel with audio attributes is used (not a full-screen intent), so no
 *   "display over other apps" or notification-full-screen permissions are required.
 * - `startForeground` is called immediately, inside a try/catch; on Android 14+ a
 *   foreground-service start can be refused, and the alert then still rings in-process.
 */
class ReminderAlertService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null
    private var mediaPlayer: android.media.MediaPlayer? = null
    private var speech: SpeechOutputController? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var reminderId: Long = -1L
    private var scheduleToken: Long = -1L
    private var foregroundStarted = false
    private var finished = false

    private val stopRinging = Runnable { shutdown() }

    override fun onCreate() {
        super.onCreate()
        speech = SpeechOutputController(applicationContext, object : SpeechOutputController.Listener {
            override fun onReady() = Unit
            override fun onFinished() = Unit
            override fun onFailure(message: String) {
                Log.w(TAG, "Reminder speech failed: $message")
            }
        }).also { it.setSpeechRate(AssistantPreferences.speechRate(applicationContext)) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_START -> {
                val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                val token = intent.getLongExtra(EXTRA_SCHEDULE_TOKEN, -1L)
                if (id <= 0L || finished) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (reminderId == id) return START_NOT_STICKY // Already alerting.
                reminderId = id
                scheduleToken = token
                alert(id, token)
            }
            ACTION_STOP_ALERTING -> acknowledge(completed = false)
            ACTION_COMPLETE -> acknowledge(completed = true)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun alert(id: Long, token: Long) {
        startForegroundSafely("Reminder", "Reminder ringing")
        acquireWakeLock()
        scope.launch {
            val reminder = try {
                withContext(Dispatchers.IO) {
                    val database = JarvisDatabaseFactory.create(applicationContext)
                    try {
                        database.reminderDao().getReminder(id)
                    } finally {
                        database.close()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Could not load reminder $id for alerting.", error)
                null
            }
            if (reminder == null || !reminder.isPending || reminder.scheduleToken != token) {
                Log.i(TAG, "Reminder $id is no longer pending; not alerting.")
                stopSelf()
                return@launch
            }
            if (finished) return@launch
            startRinging()
            speak(reminder)
            showNotification(reminder)
            handler.postDelayed(stopRinging, RING_TIMEOUT_MS)
        }
    }

    private fun startRinging() {
        try {
            val uri = ReminderSoundPreferences.playableUri(applicationContext)
                ?: return
            if (uri.scheme == "file") {
                playFileSound(uri)
            } else {
                playRingtoneUri(uri)
            }
        } catch (error: RuntimeException) {
            // A device with no ringtone, a revoked URI or a policy-blocked stream must not
            // crash the alert; the notification and the spoken reminder still work.
            Log.w(TAG, "Could not play the reminder sound; the notification and speech still work.", error)
        }
    }

    private fun playRingtoneUri(uri: android.net.Uri) {
        val tone = RingtoneManager.getRingtone(applicationContext, uri) ?: return
        tone.audioAttributes = alarmAttributes()
        // Ringtone.setLooping is API 28+. On 26-27 a single play() is used; the alert already
        // limits itself to one ring of RING_TIMEOUT_MS, so the behaviour is equivalent.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            tone.isLooping = false
        }
        tone.play()
        ringtone = tone
        Log.i(TAG, "Reminder sound started from a system ringtone.")
    }

    /**
     * A copied custom file is played through MediaPlayer, not RingtoneManager: the latter
     * rejects some `file://` URIs on newer Android versions.
     */
    private fun playFileSound(uri: android.net.Uri) {
        val player = android.media.MediaPlayer()
        player.setAudioAttributes(alarmAttributes())
        player.setDataSource(applicationContext, uri)
        // MediaPlayer.isLooping exists from API 1; keeping it explicit documents intent.
        player.isLooping = false
        player.setOnCompletionListener { completed ->
            if (mediaPlayer === completed) mediaPlayer = null
            completed.release()
        }
        player.setOnErrorListener { failed, _, _ ->
            if (mediaPlayer === failed) mediaPlayer = null
            failed.release()
            true
        }
        player.prepare()
        player.start()
        mediaPlayer = player
        Log.i(TAG, "Reminder sound started from a custom file.")
    }

    private fun alarmAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun speak(reminder: ReminderEntity) {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(reminder.scheduledAt))
        val sentence = "It's $time. Reminder: ${reminder.title}."
        speech?.speak(sentence)
    }

    /** "Stop" mutes and leaves the reminder pending; "Done" marks it completed. */
    private fun acknowledge(completed: Boolean) {
        if (finished) return
        finished = true
        handler.removeCallbacks(stopRinging)
        mute()
        getSystemService(NotificationManager::class.java)
            .cancel(notificationId(reminderId, scheduleToken))
        val id = reminderId
        val token = scheduleToken
        if (completed) {
            scope.launch {
                try {
                    ReminderManager.markCompletedByService(applicationContext, id, token)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e(TAG, "Could not mark reminder $id completed.", error)
                }
            }
        }
        stopForegroundCompat()
        stopSelf()
    }

    private fun mute() {
        try {
            ringtone?.stop()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not stop the ringtone.", error)
        }
        ringtone = null
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not stop the custom reminder sound.", error)
        }
        mediaPlayer = null
        speech?.stop()
    }

    private fun showNotification(reminder: ReminderEntity) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "FRIDAY reminder alerts", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    description = "Rings and shows a notification when a FRIDAY reminder is due."
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    // The ringtone is played by this service so it can be stopped on time;
                    // the channel itself stays silent to avoid a second, un-stoppable sound.
                    setSound(null, null)
                    enableVibration(true)
                },
        )
        val notification = buildNotification(reminder)
        try {
            if (!foregroundStarted) startForegroundSafely(reminder.title, reminder.title)
            manager.notify(notificationId(reminder.id, reminder.scheduleToken), notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "Android blocked the reminder notification.", error)
        }
    }

    private fun buildNotification(reminder: ReminderEntity): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            notificationId(reminder.id, reminder.scheduleToken),
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_REMINDERS, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ReminderAlertService::class.java).setAction(ACTION_STOP_ALERTING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val completeIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ReminderAlertService::class.java).setAction(ACTION_COMPLETE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(reminder.scheduledAt))
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("FRIDAY reminder")
            .setContentText(reminder.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${reminder.title}\n$time"))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setWhen(reminder.scheduledAt)
            .setShowWhen(true)
            .setContentIntent(openIntent)
            .addAction(0, "DONE", completeIntent)
            .addAction(0, "STOP RINGING", stopIntent)
            .build()
    }

    private fun startForegroundSafely(title: String, text: String) {
        if (foregroundStarted) return
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("FRIDAY reminder")
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .build()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "FRIDAY reminder alerts", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Rings and shows a notification when a FRIDAY reminder is due." },
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // shortService is the only correct type here: a reminder rings for a bounded
                // time and is not media, navigation or data sync. Android 14+ rejects
                // FOREGROUND_SERVICE_TYPE_MANIFEST when the service declares no type, which is
                // exactly what happened on the vivo I2304 running Android 16.
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
                }
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
        } catch (error: RuntimeException) {
            // Android 12+ can refuse a foreground start from the background. The alert
            // still runs in this service as long as the process lives; the notification is
            // posted separately by showNotification().
            Log.w(TAG, "Could not promote the reminder alert to a foreground service.", error)
        }
        // The title is intentionally omitted: it is user content and must not reach logcat.
        Log.i(TAG, "Reminder alert started.")
    }

    private fun stopForegroundCompat() {
        if (!foregroundStarted) return
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not stop the reminder foreground state.", error)
        }
        foregroundStarted = false
    }

    private fun acquireWakeLock() {
        try {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:ReminderAlert")
                .apply {
                    setReferenceCounted(false)
                    acquire(RING_TIMEOUT_MS + 10_000L)
                }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not acquire the reminder wake lock.", error)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not release the reminder wake lock.", error)
        }
        wakeLock = null
    }

    /** Automatic end of the ring without user action: leaves the reminder pending. */
    private fun shutdown() {
        if (finished) return
        finished = true
        mute()
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        mute()
        releaseWakeLock()
        speech?.shutdown()
        speech = null
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.jarvis.assistant.action.REMINDER_ALERT_START"
        const val ACTION_STOP_ALERTING = "com.jarvis.assistant.action.REMINDER_STOP_ALERTING"
        const val ACTION_COMPLETE = "com.jarvis.assistant.action.REMINDER_COMPLETE"
        const val EXTRA_REMINDER_ID = "reminder_id"
        const val EXTRA_SCHEDULE_TOKEN = "schedule_token"

        private const val CHANNEL_ID = "friday_reminder_alerts"
        private const val NOTIFICATION_ID = 4201
        private const val RING_TIMEOUT_MS = 45_000L
        private const val TAG = "FridayReminderAlert"

        fun start(context: Context, reminderId: Long, scheduleToken: Long) {
            val intent = Intent(context, ReminderAlertService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_REMINDER_ID, reminderId)
                putExtra(EXTRA_SCHEDULE_TOKEN, scheduleToken)
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Android refused to start the reminder alert service.", error)
                // Fall back to a plain start so the ringing still happens in-process where
                // background-start rules for started services allow it.
                try {
                    context.startService(intent)
                } catch (second: RuntimeException) {
                    Log.e(TAG, "The reminder alert service could not be started.", second)
                }
            }
        }

        /** Distinct id per reminder, so two due reminders do not overwrite each other. */
        fun notificationId(reminderId: Long, token: Long): Int =
            (10_000 + ((reminderId * 31 + token) % 1_000_000)).toInt()

        fun formatTime(epochMillis: Long): String =
            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))

        /** Display label for a [ReminderStatus] constant stored on the row. */
        fun statusLabel(status: String): String = ReminderStatus.label(status)

        fun speakableTime(epochMillis: Long): String =
            java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(epochMillis))
    }
}
