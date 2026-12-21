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
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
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
import com.jarvis.assistant.voice.SpeakerVerifier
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
    /** Highest speech level the recognizer reported for the current command. */
    private var peakRmsDuringCommand = -100f
    /**
     * Outcome of the local speaker check for the current command when the user enabled the
     * owner check: true = matched, false = rejected, null = not checked.
     *
     * Android's `SpeechRecognizer` owns the microphone for the shortcut, so the command audio
     * itself is not available to [MicrophoneCapture]. The check therefore leaves the result
     * unverified rather than pretending an unverified speaker was verified.
     */
    private var speakerVerified: Boolean? = null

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
        val bounds = usableBounds(sizePx)
        val saved = FloatingShortcutPreferences.position(this@FloatingShortcutService)
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType(),
            // NOT_TOUCH_MODAL: touches outside the bubble go to the app underneath, so FRIDAY
            // never steals a gesture meant for WhatsApp or Chrome.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val restored = restorePosition(saved, bounds)
            x = restored?.first ?: (bounds.right - RESUME_MARGIN_DP * density).toInt()
            y = restored?.second ?: (bounds.top + bounds.height() * 0.62f).toInt()
            // Clamp on restore: a position saved on a wider screen must not put the bubble
            // off-screen after a rotation, a fold, or a status-bar change.
            x = x.coerceIn(bounds.left.toInt(), bounds.right.toInt())
            y = y.coerceIn(bounds.top.toInt(), bounds.bottom.toInt())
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
                    bubbleSize = sizePx,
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
     * The rectangle the bubble may occupy, in overlay window pixels.
     *
     * The overlay is added with `FLAG_LAYOUT_IN_SCREEN`, so `x`/`y` are measured from the very
     * top-left of the *physical* display. That is why the status bar, the navigation bar and a
     * camera cutout have to be added back here: without them the bubble can be dragged under the
     * status bar (where it is unreadable) or behind the navigation gesture area (where it cannot
     * be tapped).
     *
     * The bubble may sit *inside* the cutout band horizontally (there is usable screen to its
     * left and right), but never so high that its centre would collide with the cutout.
     */
    private fun usableBounds(sizePx: Int): RectF {
        val manager = if (windowManager != null) windowManager else getSystemService(WindowManager::class.java)
        // The overlay is added with FLAG_LAYOUT_IN_SCREEN so x/y are physical-display pixels.
        // maximumWindowMetrics.bounds is the full display rectangle, which is what those
        // coordinates are relative to; displayMetrics can be inset by the system bars on
        // some vendor builds.
        val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { manager?.maximumWindowMetrics?.bounds }.getOrNull()
        } else {
            null
        }
        val metrics = resources.displayMetrics
        val bounds = if (physical != null && physical.width() > 0 && physical.height() > 0) {
            RectF(physical.left.toFloat(), physical.top.toFloat(), physical.right.toFloat(), physical.bottom.toFloat())
        } else {
            RectF(0f, 0f, metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return RectF(
                bounds.left,
                bounds.top,
                (bounds.right - sizePx).coerceAtLeast(bounds.left),
                (bounds.bottom - sizePx).coerceAtLeast(bounds.top),
            )
        }
        val insets = manager?.currentWindowMetrics?.windowInsets
            ?: runCatching { manager?.maximumWindowMetrics?.windowInsets }.getOrNull()
        val safe = insets?.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val cutout = insets?.getInsets(WindowInsets.Type.displayCutout())
        val left = (safe?.left ?: 0).toFloat()
        val top = (safe?.top ?: 0).toFloat()
        val right = (bounds.right - (safe?.right ?: 0)).toFloat()
        var bottom = (bounds.bottom - (safe?.bottom ?: 0)).toFloat()
        // Never taller than the physical display even if an inset is reported twice.
        bottom = bottom.coerceAtMost(bounds.bottom)
        val maxX = (right - sizePx).coerceAtLeast(left)
        val maxY = (bottom - sizePx).coerceAtLeast(top)
        // Cutout: keep the whole bubble below the cutout's lower edge.
        val cutoutFloor = top + (cutout?.top ?: 0)
        val minY = if ((cutout?.top ?: 0) > 0) minOf(cutoutFloor, maxY) else top
        return RectF(minOf(left, maxX), minOf(minY, maxY), maxX, maxY)
    }

    /**
     * Re-maps a saved pixel position onto today's screen.
     *
     * If the geometry changed (rotation, fold/unfold, display-size change), the saved pixel is
     * rescaled by the ratio of the screens rather than being clamped to an edge, so "bottom
     * right" on the portrait screen is still "bottom right" on the landscape one.
     */
    private fun restorePosition(
        saved: Pair<Int, Int>?,
        bounds: RectF,
    ): Pair<Int, Int>? {
        if (saved == null) return null
        val geometry = FloatingShortcutPreferences.savedGeometry(this)
        // Measure the screen the same way [showBubble] saved it: the physical display
        // rectangle the overlay's FLAG_LAYOUT_IN_SCREEN coordinates are relative to.
        val manager = if (windowManager != null) windowManager else getSystemService(WindowManager::class.java)
        val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { manager?.maximumWindowMetrics?.bounds }.getOrNull()
        } else {
            null
        }
        val metrics = resources.displayMetrics
        val width = physical?.width()?.takeIf { it > 0 } ?: metrics.widthPixels
        val height = physical?.height()?.takeIf { it > 0 } ?: metrics.heightPixels
        if (geometry == null || geometry.width <= 0 || geometry.height <= 0) {
            return saved.first to saved.second
        }
        val scaleX = width.toFloat() / geometry.width
        val scaleY = height.toFloat() / geometry.height
        // Same screen (only the insets moved): keep the exact pixel so a deliberate placement
        // near a corner does not drift every time the service restarts.
        val sameScreen = kotlin.math.abs(scaleX - 1f) < 0.06f && kotlin.math.abs(scaleY - 1f) < 0.06f
        if (sameScreen) return saved.first to saved.second
        val rescaledX = (saved.first * scaleX).toInt()
        val rescaledY = (saved.second * scaleY).toInt()
        return rescaledX.coerceIn(bounds.left.toInt(), bounds.right.toInt()) to
            rescaledY.coerceIn(bounds.top.toInt(), bounds.bottom.toInt())
    }

    /**
     * Drag handling.
     *
     * A drag is distinguished from a tap by movement, not by a long press, so a quick tap always
     * activates FRIDAY and a deliberate drag never does:
     * - [DRAG_SLOP_DP], scaled by screen density, of movement starts a drag (deliberate, not
     *   a shaky finger);
     * - once dragging, the release saves the position and **does not** activate FRIDAY;
     * - a tap that never became a drag activates.
     *
     * The position is free: up, down, left, right and everywhere in between are all allowed,
     * clamped only to the usable inset-aware rectangle.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchHandling(view: View) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false
        var downAt = 0L
        // A density-scaled threshold: 14 *raw* pixels is a hair-trigger on a 440 dpi screen
        // (a shaky tap started a drag), while the same number on a low-density screen was
        // too large. 8 dp is the platform's own touch slop.
        val dragSlop = DRAG_SLOP_DP * resources.displayMetrics.density
        view.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    // Compare Euclidean distance so a diagonal drag starts as easily as a
                    // straight one, and a small jitter in either axis never becomes a drag.
                    if (!dragging && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > dragSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        val sizePx = params.width
                        val bounds = usableBounds(sizePx)
                        // The bubble must not overshoot the screen while the finger is outside
                        // it: clamping the *content* position keeps the drag natural.
                        val x = (initialX + dx).toInt().coerceIn(bounds.left.toInt(), bounds.right.toInt())
                        val y = (initialY + dy).toInt().coerceIn(bounds.top.toInt(), bounds.bottom.toInt())
                        onBubbleDragged(x, y)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        onBubbleDragEnded(params.x, params.y)
                    } else if (System.currentTimeMillis() - downAt <= TAP_MAX_MS) {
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
        val bounds = usableBounds(params.width)
        params.x = x.coerceIn(bounds.left.toInt(), bounds.right.toInt())
        params.y = y.coerceIn(bounds.top.toInt(), bounds.bottom.toInt())
        runCatching { bubble?.let { manager.updateViewLayout(it, params) } }
    }

    /**
     * Saves the release position exactly as placed. It is *not* snapped to an edge: the user
     * moved it there deliberately.
     */
    private fun onBubbleDragEnded(x: Int, y: Int) {
        val params = layoutParams ?: return
        val bounds = usableBounds(params.width)
        val clampedX = x.coerceIn(bounds.left.toInt(), bounds.right.toInt())
        val clampedY = y.coerceIn(bounds.top.toInt(), bounds.bottom.toInt())
        onBubbleDragged(clampedX, clampedY)
        FloatingShortcutPreferences.setPosition(this, clampedX, clampedY)
        // Save against the same physical-display geometry that [restorePosition] compares
        // with, so a rotation on a cutout display does not mis-scale the saved pixel.
        val manager = if (windowManager != null) windowManager else getSystemService(WindowManager::class.java)
        val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { manager?.maximumWindowMetrics?.bounds }.getOrNull()
        } else {
            null
        }
        FloatingShortcutPreferences.setGeometry(
            this,
            physical?.width()?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
            physical?.height()?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels,
            params.width,
        )
        Log.i(TAG, "Shortcut position saved: $clampedX,$clampedY.")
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
        peakRmsDuringCommand = -100f
        speakerVerified = null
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

    /**
     * Records the speech level the recognizer reports while the command is spoken.
     *
     * Android's `SpeechRecognizer` owns the microphone during command recognition, so FRIDAY
     * cannot tap that stream for a second analysis. The level is kept only to report an
     * *uncertain* owner match honestly ("too quiet to tell"), never as identification.
     */
    private fun noteOwnerCheckLevel(rmsdB: Float) {
        if (!SpeakerVerifier.isEnabled(applicationContext)) return
        peakRmsDuringCommand = maxOf(peakRmsDuringCommand, rmsdB)
        // Recognition is not identity, and Android's SpeechRecognizer owns the microphone for
        // the shortcut, so there is no command audio to compare with the enrolled profile.
        // Leaving this null means "not verified" (never "verified"); the gate then refuses
        // sensitive commands with an honest explanation instead of guessing.
        speakerVerified = null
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
        noteOwnerCheckLevel(rmsdB)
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
                    speakerVerified = speakerVerified,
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

    /**
     * Rotation, fold/unfold or a display-size change moves the usable rectangle. Re-clamp the
     * bubble into the new bounds so it can never end up off-screen or under the status bar.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val params = layoutParams ?: return
        val view = bubble ?: return
        val manager = windowManager ?: return
        val bounds = usableBounds(params.width)
        params.x = params.x.coerceIn(bounds.left.toInt(), bounds.right.toInt())
        params.y = params.y.coerceIn(bounds.top.toInt(), bounds.bottom.toInt())
        runCatching { manager.updateViewLayout(view, params) }
        // Persist the re-clamped position so a restart after rotation stays on-screen too.
        FloatingShortcutPreferences.setPosition(this, params.x, params.y)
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
        private const val BUBBLE_DP = 84
        /** Finger movement that starts a drag, in dp (scaled by screen density at runtime).
         * Below it, movement is still a tap. */
        private const val DRAG_SLOP_DP = 8f
        /** A release after this long is not treated as an activation. */
        private const val TAP_MAX_MS = 600L
        private const val TAP_DEBOUNCE_MS = 600L
        /** Gap between the resting bubble and the right screen edge. */
        private const val RESUME_MARGIN_DP = 8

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
