package com.jarvis.assistant.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.command.AssistantCommandRunner
import com.jarvis.assistant.data.repository.AssistantPreferences
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.voice.MicrophoneArbiter
import com.jarvis.assistant.voice.MicrophoneCapture
import com.jarvis.assistant.voice.Owner
import com.jarvis.assistant.voice.ShortcutMode
import com.jarvis.assistant.voice.ShortcutRuntime
import com.jarvis.assistant.voice.SpeechOutputController
import com.jarvis.assistant.voice.SpeechRecognitionController
import com.jarvis.assistant.voice.WakeWordMode
import com.jarvis.assistant.voice.WakeWordRuntime
import com.jarvis.assistant.voice.WakeWordService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * The floating FRIDAY shortcut: one small symbol above other apps that starts a voice command
 * on tap.
 *
 * ## Why a foreground service
 *
 * Android only lets a process keep an overlay and a microphone alive while it is in the
 * foreground. A `SYSTEM_ALERT_WINDOW` overlay alone does not make a process foreground, and from
 * Android 12 a background start of a microphone capture is refused outright. The service is
 * therefore declared with `foregroundServiceType="microphone|specialUse"` and promoted with
 * `startForeground` before the overlay is added.
 *
 * ## Microphone ownership
 *
 * The service never opens a second `AudioRecord`. On tap it asks [MicrophoneArbiter] for
 * [Owner.SHORTCUT], which pauses (does not stop) background wake-word detection. On completion it
 * releases the arbiter, and the wake-word service resumes by itself. A user can therefore tap
 * the shortcut while "FRIDAY" is armed without either path breaking.
 *
 * ## What it does not do
 *
 * It does not appear over the lock screen, secure windows, permission dialogs or the notification
 * shade - Android forbids that and FRIDAY does not try to work around it. It also does not launch
 * other apps: commands that need an Activity are reported and deferred, using the same
 * [com.jarvis.assistant.voice.ForegroundCommandPolicy] as the wake-word path.
 */
class FloatingShortcutService : Service(), LifecycleOwner, ViewModelStoreOwner,
    SavedStateRegistryOwner, SpeechRecognitionController.Listener,
    SpeechOutputController.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val viewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private var windowManager: WindowManager? = null
    private var bubble: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var composeView: ComposeView? = null

    private var speechRecognition: SpeechRecognitionController? = null
    private var speechOutput: SpeechOutputController? = null
    private var commandRunner: AssistantCommandRunner? = null
    private var recognitionJob: Job? = null

    private var foregroundStarted = false
    private var destroyed = false
    private var lastTapAt = 0L

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        createNotificationChannel()
        speechOutput = SpeechOutputController(applicationContext, this).also {
            it.setSpeechRate(AssistantPreferences.speechRate(applicationContext))
        }
        commandRunner = AssistantCommandRunner(applicationContext)
        MicrophoneArbiter.onPreempted(Owner.SHORTCUT) {
            // Foreground Tap & Speak took the device: stop our recognizer, keep the bubble.
            if (ShortcutRuntime.state.value.mode != ShortcutMode.IDLE) {
                handler.post { endInteraction("Microphone released") }
            }
        }
        Log.i(TAG, "Floating shortcut service created.")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Log.i(TAG, "Stop requested.")
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_SHOW -> Unit
            else -> if (!FloatingShortcutPreferences.isEnabled(this)) {
                shutdown()
                return START_NOT_STICKY
            }
        }
        if (!Settings.canDrawOverlays(this)) {
            // Never silently grant or fake the permission. Report it and stop cleanly.
            Log.w(TAG, "Overlay permission is not granted; the shortcut cannot be shown.")
            ShortcutRuntime.hide()
            FloatingShortcutPreferences.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!promoteToForeground()) {
            Log.w(TAG, "Android refused the foreground start; stopping the shortcut service.")
            stopSelf()
            return START_NOT_STICKY
        }
        showBubble()
        return START_STICKY
    }

    // -- Foreground service ---------------------------------------------------------------

    private fun promoteToForeground(): Boolean {
        if (foregroundStarted) return true
        return try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // specialUse covers a persistent UI affordance that is not media, location or
                // data sync. Microphone is added at the moment capture actually starts, so the
                // status bar does not claim microphone use while the bubble is idle.
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
            true
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not promote the shortcut service to the foreground.", error)
            false
        }
    }

    // -- Overlay --------------------------------------------------------------------------

    private fun showBubble() {
        if (bubble != null || destroyed) return
        val manager = getSystemService(WindowManager::class.java) ?: return
        windowManager = manager
        val density = resources.displayMetrics.density
        val sizePx = (BUBBLE_DP * density).toInt()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val saved = FloatingShortcutPreferences.position(this@FloatingShortcutService)
            val metrics = resources.displayMetrics
            x = saved?.first ?: (metrics.widthPixels - sizePx - (12 * density).toInt())
            y = saved?.second ?: ((metrics.heightPixels * 0.62f).toInt())
            // Clamp on restore: a position saved on a wider screen must not put the bubble
            // off-screen after a rotation.
            x = x.coerceIn(0, (metrics.widthPixels - sizePx).coerceAtLeast(0))
            y = y.coerceIn(0, (metrics.heightPixels - sizePx).coerceAtLeast(0))
        }
        layoutParams = params

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@FloatingShortcutService)
            setViewTreeViewModelStoreOwner(this@FloatingShortcutService)
            setViewTreeSavedStateRegistryOwner(this@FloatingShortcutService)
            setContent {
                FloatingShortcutContent(
                    onClick = ::onBubbleTapped,
                    onDrag = ::onBubbleDragged,
                    onDragEnd = ::onBubbleDragEnded,
                )
            }
        }
        composeView = view
        attachTouchHandling(view)
        try {
            manager.addView(view, params)
            bubble = view
            ShortcutRuntime.idle()
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
            Log.i(TAG, "Floating shortcut shown at ${params.x},${params.y}.")
        } catch (error: RuntimeException) {
            // A denied or revoked overlay permission throws here. Report, do not crash.
            Log.e(TAG, "Could not add the floating shortcut view.", error)
            FloatingShortcutPreferences.setEnabled(this, false)
            shutdown()
        }
    }

    /**
     * `TYPE_APPLICATION_OVERLAY` is the only overlay type allowed from Android 8, and it is what
     * keeps the bubble above ordinary app windows while still respecting secure screens.
     */
    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    /**
     * Drag handling.
     *
     * A drag is distinguished from a tap by movement, not by a long press, so a quick tap always
     * activates FRIDAY and a deliberate drag never does. The position is saved on release.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchHandling(view: View) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false
        view.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (!dragging && abs(dx) + abs(dy) > DRAG_SLOP_PX) dragging = true
                    if (dragging) {
                        params.x = (initialX + dx).toInt()
                        params.y = (initialY + dy).toInt()
                        onBubbleDragged(params.x, params.y)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        onBubbleDragEnded(params.x, params.y)
                    } else {
                        view.performClick()
                        onBubbleTapped()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) onBubbleDragEnded(params.x, params.y)
                    true
                }
                else -> false
            }
        }
    }

    private fun onBubbleDragged(x: Int, y: Int) {
        val params = layoutParams ?: return
        val manager = windowManager ?: return
        params.x = x
        params.y = y
        runCatching { bubble?.let { manager.updateViewLayout(it, params) } }
    }

    private fun onBubbleDragEnded(x: Int, y: Int) {
        val metrics = resources.displayMetrics
        val sizePx = (BUBBLE_DP * resources.displayMetrics.density).toInt()
        // Snap to the nearer horizontal edge: keeps the bubble out of the middle of the screen
        // and out of the way of most content, while still remembering the vertical position.
        val snappedX = if (x + sizePx / 2 < metrics.widthPixels / 2) {
            (8 * resources.displayMetrics.density).toInt()
        } else {
            metrics.widthPixels - sizePx - (8 * resources.displayMetrics.density).toInt()
        }
        val clampedY = y.coerceIn(0, (metrics.heightPixels - sizePx).coerceAtLeast(0))
        onBubbleDragged(snappedX, clampedY)
        FloatingShortcutPreferences.setPosition(this, snappedX, clampedY)
    }

    // -- Activation ------------------------------------------------------------------------

    private fun onBubbleTapped() {
        // Debounce: a double tap must not start two recognition sessions.
        val now = System.currentTimeMillis()
        if (now - lastTapAt < TAP_DEBOUNCE_MS) return
        lastTapAt = now

        val mode = ShortcutRuntime.state.value.mode
        if (mode == ShortcutMode.LISTENING) {
            // A second tap cancels, which is what users expect from a toggle.
            endInteraction("Cancelled")
            return
        }
        if (mode == ShortcutMode.PROCESSING || mode == ShortcutMode.SPEAKING) return

        if (ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.RECORD_AUDIO,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            ShortcutRuntime.update(ShortcutMode.IDLE, caption = "Microphone permission needed")
            postPermissionHint()
            return
        }

        if (!MicrophoneArbiter.acquire(Owner.SHORTCUT, "Floating shortcut tapped")) {
            Log.w(TAG, "Microphone is held by another owner; not starting.")
            ShortcutRuntime.update(ShortcutMode.IDLE, caption = "Microphone busy")
            return
        }
        startListening()
    }

    private fun startListening() {
        Log.i(TAG, "Shortcut tapped: acquiring microphone and starting recognition.")
        ShortcutRuntime.update(ShortcutMode.LISTENING, caption = "Listening…")
        // Promote with the microphone type so Android shows the microphone indicator and the
        // process keeps the device while the screen is off.
        promoteWithMicrophoneType()
        speechRecognition?.destroy()
        speechRecognition = SpeechRecognitionController(
            context = applicationContext,
            listener = this,
            onDeviceOnly = true,
        ).also { it.start() }
    }

    private fun promoteWithMicrophoneType() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("Listening…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not add the microphone foreground type.", error)
        }
    }

    override fun onListeningStarted() {
        ShortcutRuntime.update(ShortcutMode.LISTENING, caption = "Listening…")
    }

    override fun onInputLevel(rmsdB: Float) {
        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        val current = ShortcutRuntime.state.value
        if (current.mode == ShortcutMode.LISTENING) {
            ShortcutRuntime.update(ShortcutMode.LISTENING, normalized, "Listening…")
        }
    }

    override fun onFinalResult(text: String) {
        speechRecognition?.destroy()
        speechRecognition = null
        ShortcutRuntime.update(ShortcutMode.PROCESSING, caption = "Working…")
        WakeWordRuntime.updateIfChanged(WakeWordMode.PROCESSING, "Floating shortcut: processing")
        recognitionJob = scope.launch {
            val runner = commandRunner ?: AssistantCommandRunner(applicationContext).also {
                commandRunner = it
            }
            val reply = try {
                runner.run(
                    text = text,
                    type = ConversationType.WAKE_WORD,
                    onProgress = { status ->
                        ShortcutRuntime.update(ShortcutMode.PROCESSING, caption = status)
                    },
                )
            } catch (error: Exception) {
                Log.e(TAG, "Shortcut command failed.", error)
                com.jarvis.assistant.command.AssistantReply(
                    "I couldn't process that command. Please try again.",
                )
            }
            if (reply.needsForeground) {
                // Queue it for the Activity, exactly as the wake-word path does, then say so.
                com.jarvis.assistant.voice.PendingVoiceCommandStore.save(this@FloatingShortcutService, text)
                speakReply(reply.text)
            } else {
                speakReply(reply.spoken)
            }
        }
    }

    private fun speakReply(text: String) {
        if (destroyed) return
        ShortcutRuntime.update(ShortcutMode.SPEAKING, caption = "Speaking…")
        WakeWordRuntime.updateIfChanged(WakeWordMode.SPEAKING, "Floating shortcut: speaking")
        speechOutput?.speak(text)
    }

    override fun onFailure(message: String) {
        Log.w(TAG, "Shortcut recognition ended: $message")
        speechRecognition?.destroy()
        speechRecognition = null
        if (ShortcutRuntime.state.value.mode == ShortcutMode.LISTENING) {
            ShortcutRuntime.update(ShortcutMode.IDLE, caption = message)
            handler.postDelayed({ ShortcutRuntime.idle() }, 1_800)
            releaseMicrophone()
        }
    }

    override fun onReady() = Unit

    override fun onFinished() {
        if (ShortcutRuntime.state.value.mode == ShortcutMode.SPEAKING) {
            endInteraction(null)
        }
    }

    /**
     * Ends the interaction and returns the bubble to its normal blue symbol.
     *
     * Releasing the microphone here is what lets background wake-word detection resume: the
     * wake-word service observes the arbiter and restarts its capture loop, so tapping the
     * shortcut does not permanently stop "FRIDAY" detection.
     */
    private fun endInteraction(caption: String?) {
        recognitionJob?.cancel()
        recognitionJob = null
        speechRecognition?.destroy()
        speechRecognition = null
        speechOutput?.stop()
        releaseMicrophone()
        ShortcutRuntime.update(ShortcutMode.IDLE, caption = caption)
        if (caption != null) handler.postDelayed({ ShortcutRuntime.idle() }, 1_200)
        // Restore the specialUse-only foreground type: the microphone is closed, so the status
        // bar must stop showing a microphone indicator.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            }
        }
    }

    private fun releaseMicrophone() {
        MicrophoneArbiter.release(Owner.SHORTCUT)
        // Background wake-word detection resumes on its own; nudge it in case it was paused
        // before its observer was attached (for example right after process recreation).
        if (AssistantPreferences.isWakeWordRequested(this) &&
            WakeWordRuntime.state.value.mode == WakeWordMode.STARTING
        ) {
            runCatching { WakeWordService.start(this) }
        }
    }

    private fun postPermissionHint() {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("FRIDAY needs the microphone")
            .setContentText("Allow microphone access to use the floating shortcut.")
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { manager.notify(NOTIFICATION_ID + 1, notification) }
    }

    // -- Lifecycle -------------------------------------------------------------------------

    private fun shutdown() {
        if (destroyed) return
        destroyed = true
        FloatingShortcutPreferences.setEnabled(this, false)
        recognitionJob?.cancel()
        speechRecognition?.destroy()
        speechRecognition = null
        speechOutput?.shutdown()
        speechOutput = null
        MicrophoneArbiter.release(Owner.SHORTCUT)
        ShortcutRuntime.hide()
        removeBubble()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
        Log.i(TAG, "Floating shortcut service stopped.")
    }

    private fun removeBubble() {
        val view = bubble ?: return
        bubble = null
        composeView = null
        runCatching { windowManager?.removeView(view) }
        windowManager = null
    }

    override fun onDestroy() {
        destroyed = true
        removeBubble()
        MicrophoneArbiter.release(Owner.SHORTCUT)
        ShortcutRuntime.hide()
        if (foregroundStarted) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
        }
        speechOutput?.shutdown()
        speechOutput = null
        recognitionJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -- Notification ----------------------------------------------------------------------

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "FRIDAY floating shortcut",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps the floating FRIDAY shortcut available over other apps."
                setShowBadge(false)
            },
        )
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildNotification(content: String = "Tap the FRIDAY symbol to speak."): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingShortcutService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("FRIDAY shortcut")
            .setContentText(content)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Turn off", stopIntent)
            .build()
    }

    companion object {
        const val ACTION_SHOW = "com.jarvis.assistant.action.SHOW_FLOATING_SHORTCUT"
        const val ACTION_STOP = "com.jarvis.assistant.action.STOP_FLOATING_SHORTCUT"

        private const val TAG = "FridayShortcut"
        private const val NOTIFICATION_CHANNEL_ID = "friday_floating_shortcut"
        private const val NOTIFICATION_ID = 4302
        private const val BUBBLE_DP = 56
        private const val DRAG_SLOP_PX = 12f
        private const val TAP_DEBOUNCE_MS = 600L

        /** Starts the service if the preference is on and the overlay permission is granted. */
        fun start(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) {
                Log.w(TAG, "Cannot start: overlay permission is not granted.")
                return false
            }
            val intent = Intent(context, FloatingShortcutService::class.java)
                .setAction(ACTION_SHOW)
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (error: RuntimeException) {
                Log.e(TAG, "Android refused to start the floating shortcut service.", error)
                false
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingShortcutService::class.java)
                .setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        /** True when the overlay can be shown at all. */
        fun canShow(context: Context): Boolean = Settings.canDrawOverlays(context)
    }
}
