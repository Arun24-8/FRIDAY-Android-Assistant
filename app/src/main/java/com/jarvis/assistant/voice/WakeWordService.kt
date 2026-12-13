package com.jarvis.assistant.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.command.AssistantCommand
import com.jarvis.assistant.command.CommandParseResult
import com.jarvis.assistant.command.CommandParser
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.data.repository.AssistantPreferences
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.search.DuckDuckGoSearchClient
import com.jarvis.assistant.search.WebSearchAnswerComposer
import com.k2fsa.sherpa.onnx.KeywordSpotter
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WakeWordService : Service(),
    SpeechRecognitionController.Listener,
    SpeechOutputController.Listener {

    companion object {
        const val ACTION_START = "com.jarvis.assistant.action.START_WAKE_WORD"
        const val ACTION_STOP = "com.jarvis.assistant.action.STOP_WAKE_WORD"

        private const val CHANNEL_ID = "jarvis_background_listening"
        private const val CHANNEL_NAME = "FRIDAY background listening"
        private const val NOTIFICATION_ID = 4107
        private const val PENDING_COMMAND_CHANNEL_ID = "friday_pending_command"
        private const val PENDING_COMMAND_CHANNEL_NAME = "FRIDAY pending command"
        private const val SAMPLE_RATE = 16_000
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1_000L
        private const val WAKE_LOCK_REFRESH_MS = 5 * 60 * 1_000L
        private const val MICROPHONE_RETRY_MS = 250L
        private const val MAX_CAPTURE_FAILURES = 3
        private const val ACCEPTED_WAKE_PHRASE = WakeWordKeywords.TRIGGER
        private const val TAG = "JarvisWakeWord"

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    private enum class SpeechPurpose { NONE, LISTENING_CUE, RESPONSE }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val wakeLockRefresh = Runnable { refreshScreenOffWakeLock() }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loopRequested = AtomicBoolean(false)
    private var keywordJob: Job? = null
    @Volatile private var keywordSpotter: KeywordSpotter? = null
    private var speechRecognition: SpeechRecognitionController? = null
    private var speechOutput: SpeechOutputController? = null
    @Volatile private var speechPurpose = SpeechPurpose.NONE
    private lateinit var repository: ConversationRepository
    private val responseProvider = LocalResponseProvider()
    private val commandParser = CommandParser()
    private val webSearchClient = DuckDuckGoSearchClient()
    private var foregroundStarted = false
    private var screenOffWakeLock: PowerManager.WakeLock? = null
    @Volatile private var stopping = false

    /** Consecutive microphone read failures; re-opening the recorder resets it. */
    private val captureHealthFailures = java.util.concurrent.atomic.AtomicInteger(0)
    private var microphoneObserver: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        val database = JarvisDatabaseFactory.create(applicationContext)
        repository = ConversationRepository(database.conversationDao())
        createNotificationChannel()
        speechOutput = SpeechOutputController(applicationContext, this).also {
            it.setSpeechRate(AssistantPreferences.speechRate(applicationContext))
        }
        // The floating shortcut takes the microphone away and gives it back. Watching the arbiter
        // here is what makes both activation methods coexist: the loop exits when the shortcut
        // starts, and this observer starts it again when the shortcut finishes. No polling from
        // the UI, and no second AudioRecord anywhere.
        microphoneObserver = MicrophoneArbiter.observe { status ->
            if (stopping || !foregroundStarted) return@observe
            val armed = WakeWordRuntime.state.value.mode == WakeWordMode.WAITING_FOR_WAKE_WORD
            // Only a *different* owner may preempt this loop. When this service itself acquires
            // the microphone, the status notification must not tear down the capture it just
            // started - that self-preemption made detection stop within milliseconds.
            val takenByOther = status.owner != Owner.NONE && status.owner != Owner.WAKE_WORD
            if (takenByOther || (status.owner == Owner.NONE && status.wakeWordPaused)) {
                if (keywordJob?.isActive == true) {
                    Log.i(TAG, "Microphone taken by ${status.owner}; pausing wake-word capture.")
                    loopRequested.set(false)
                    keywordJob?.cancel()
                }
            } else if (status.owner == Owner.NONE && armed && keywordJob?.isActive != true) {
                Log.i(TAG, "Microphone released; resuming wake-word capture.")
                mainHandler.post { if (!stopping) startKeywordSpotting() }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopListening()
            ACTION_START -> startListening()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startListening() {
        Log.i(TAG, "Service start requested (foregroundStarted=$foregroundStarted, stopping=$stopping)")
        if (foregroundStarted) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            failAndStop("Microphone permission is required to enable wake-word listening.")
            return
        }

        Log.i(TAG, "Microphone permission granted; promoting to foreground microphone service.")
        try {
            val notification = buildNotification("Starting local wake-word detection…")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
            stopping = false
            acquireScreenOffWakeLock()
            Log.i(TAG, "Foreground service started with microphone type.")
            WakeWordRuntime.update(WakeWordMode.STARTING, "Loading offline FRIDAY wake-word model.")
            startKeywordSpotting()
        } catch (error: RuntimeException) {
            failAndStop(error.message ?: "Android could not start microphone listening.")
        }
    }

    private fun startKeywordSpotting() {
        Log.i(TAG, "startKeywordSpotting requested (stopping=$stopping, jobActive=${keywordJob?.isActive == true})")
        if (stopping || keywordJob?.isActive == true) return
        loopRequested.set(true)
        updateNotification("Listening locally for ‘FRIDAY’")
        keywordJob = serviceScope.launch {
            var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
            val capture = MicrophoneCapture(applicationContext)
            var detectedWakeWord = false
            try {
                // The microphone is a single device. If the floating shortcut (or foreground
                // Tap & Speak) owns it, wait here instead of opening a second AudioRecord: two
                // live captures make one of them return silence on Android.
                while (!stopping && !MicrophoneArbiter.acquire(Owner.WAKE_WORD, "Wake-word detection")) {
                    mainHandler.post {
                        if (!stopping) {
                            WakeWordRuntime.update(
                                WakeWordMode.WAITING_FOR_WAKE_WORD,
                                "Wake-word detection paused while FRIDAY is listening through the shortcut.",
                            )
                            updateNotification("Paused while FRIDAY listens through the shortcut")
                        }
                    }
                    kotlinx.coroutines.delay(MICROPHONE_RETRY_MS)
                }
                if (stopping) return@launch

                val spotter = keywordSpotter ?: WakeWordEngine.create(applicationContext).also {
                    keywordSpotter = it
                    Log.i(TAG, "KeywordSpotter created with ${WakeWordKeywords.VARIANT_COUNT} FRIDAY variants.")
                }
                stream = spotter.createStream()
                capture.open()
                Log.i(TAG, "Microphone open via ${capture.sourceDescription}; keyword stream created.")
                mainHandler.post {
                    if (!stopping) {
                        WakeWordRuntime.update(
                            WakeWordMode.WAITING_FOR_WAKE_WORD,
                            "Wake-word detection runs offline on this device.",
                        )
                        updateNotification("Listening locally for ‘FRIDAY’")
                    }
                }

                var levelLogCounter = 0
                while (loopRequested.get() && !stopping) {
                    val block = capture.read()
                    if (block == null) {
                        // A null read means the recorder died (often a vendor battery manager
                        // killing the audio path). Re-open once rather than going silent forever.
                        if (captureHealthFailures.incrementAndGet() > MAX_CAPTURE_FAILURES) {
                            throw IllegalStateException("Microphone capture stopped unexpectedly.")
                        }
                        Log.w(TAG, "Microphone read failed; re-opening capture.")
                        capture.close()
                        MicrophoneArbiter.release(Owner.WAKE_WORD)
                        if (!MicrophoneArbiter.acquire(Owner.WAKE_WORD, "Recovering capture")) {
                            break
                        }
                        capture.open()
                        continue
                    }
                    captureHealthFailures.set(0)
                    // Log an audio level every ~2 s so a quiet or dead microphone is visible.
                    if (++levelLogCounter % 20 == 0) {
                        Log.i(TAG, "Mic level=%.2f".format(block.level))
                    }
                    stream.acceptWaveform(block.samples, sampleRate = SAMPLE_RATE)
                    while (spotter.isReady(stream)) {
                        spotter.decode(stream)
                        val result = spotter.getResult(stream)
                        val keyword = result.keyword
                        if (keyword.isNotBlank()) {
                            // Only the variant label is logged; no audio and no other speech.
                            if (WakeWordKeywords.isAccepted(keyword)) {
                                Log.i(
                                    TAG,
                                    "Wake word detected: variant='${WakeWordKeywords.displayName(keyword)}' " +
                                        "at ${result.timestamps.lastOrNull() ?: 0f}s",
                                )
                                detectedWakeWord = true
                                loopRequested.set(false)
                                break
                            } else {
                                Log.i(TAG, "Ignored a keyword result that is not the FRIDAY phrase.")
                            }
                        }
                    }
                }
                Log.i(TAG, "Keyword capture loop exited (detected=$detectedWakeWord, stopping=$stopping).")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Wake-word capture failed", error)
                mainHandler.post {
                    if (!stopping) failAndStop(error.message ?: "Wake-word listening failed.")
                }
            } finally {
                Log.i(TAG, "Releasing microphone and keyword stream (finally).")
                loopRequested.set(false)
                capture.close()
                // Releasing the arbiter is what lets the floating shortcut take over, and what
                // lets this loop start again when the shortcut finishes.
                MicrophoneArbiter.release(Owner.WAKE_WORD)
                stream?.release()
            }
            if (detectedWakeWord && !stopping) {
                mainHandler.post(::onWakeWordDetected)
            }
        }
    }

    private fun onWakeWordDetected() {
        if (stopping) return
        Log.i(TAG, "Transition: WAITING_FOR_WAKE_WORD -> COMMAND_LISTENING (cue spoken).")
        // Android's SpeechRecognizer will open the microphone itself, so FRIDAY must let go of
        // whatever it holds first; otherwise both captures fight and one returns silence.
        MicrophoneArbiter.release(Owner.WAKE_WORD)
        WakeWordRuntime.update(WakeWordMode.COMMAND_LISTENING, "FRIDAY heard you.")
        updateNotification("FRIDAY activated — listening for your command")
        speechPurpose = SpeechPurpose.LISTENING_CUE
        speechOutput?.speak("FRIDAY is listening.")
    }

    private fun startCommandRecognition() {
        if (stopping) return
        Log.i(TAG, "Transition: starting command recognition (SpeechRecognizer).")
        WakeWordRuntime.update(WakeWordMode.COMMAND_LISTENING, "Listening for your command.")
        speechRecognition?.destroy()
        speechRecognition = SpeechRecognitionController(
            context = applicationContext,
            listener = this,
            onDeviceOnly = true,
        )
        speechRecognition?.start()
    }

    override fun onListeningStarted() {
        Log.i(TAG, "Command recognition active (onReadyForSpeech).")
        WakeWordRuntime.update(
            WakeWordMode.COMMAND_LISTENING,
            "Listening for your command with the on-device speech service.",
        )
        updateNotification("Listening for your command")
    }

    override fun onFinalResult(text: String) {
        if (stopping) return
        speechRecognition?.destroy()
        speechRecognition = null
        Log.i(TAG, "Command received. Transition: COMMAND_LISTENING -> PROCESSING.")
        WakeWordRuntime.update(WakeWordMode.PROCESSING, "Processing your command locally.")
        updateNotification("Processing command on this device")
        serviceScope.launch {
            try {
                val parsed = commandParser.parse(text)
                val activityCommand = (parsed as? CommandParseResult.Action)
                    ?.command
                    ?.takeIf { command -> ForegroundCommandPolicy.requiresForeground(command) }
                if (activityCommand != null) {
                    val keyguard = getSystemService(android.app.KeyguardManager::class.java)
                    val deviceLocked = keyguard.isDeviceLocked || keyguard.isKeyguardLocked
                    val saved = try {
                        PendingVoiceCommandStore.save(this@WakeWordService, text)
                    } catch (error: IOException) {
                        Log.e(TAG, "Could not securely queue a locked-screen command.", error)
                        false
                    }

                    if (saved) {
                        postPendingCommandNotification(deviceLocked)
                        sendBroadcast(
                            Intent(PendingVoiceCommandStore.ACTION_AVAILABLE)
                                .setPackage(packageName),
                        )
                    }

                    val message = when {
                        !saved && deviceLocked ->
                            "FRIDAY could not securely save that operation. Unlock your phone and try again."
                        !saved ->
                            "FRIDAY could not securely save that operation. Open the app and try again."
                        deviceLocked -> "Unlock your phone to perform operations."
                        else -> null
                    }
                    withContext(Dispatchers.Main) {
                        if (stopping) return@withContext
                        if (message == null) {
                            returnToWakeWord("Open FRIDAY to continue the pending operation.")
                        } else {
                            speakServiceResponse(message)
                        }
                    }
                    return@launch
                }

                repository.addMessage(text, MessageSender.USER, ConversationType.WAKE_WORD)
                val explicitSearch = (parsed as? CommandParseResult.Action)
                    ?.command as? AssistantCommand.WebSearch
                val isGeneralQuestion = parsed == CommandParseResult.Conversation &&
                    responseProvider.respondToKnown(text) == null
                val shouldSearch = explicitSearch != null || isGeneralQuestion
                val searchEnabled = AssistantPreferences.isWebSearchEnabled(applicationContext)
                val (response, spokenResponse) = when {
                    shouldSearch && !searchEnabled -> {
                        val disabledMessage = "Web search is off. You can turn it on in FRIDAY Settings."
                        disabledMessage to disabledMessage
                    }

                    shouldSearch -> {
                        val query = explicitSearch?.query ?: text
                        WakeWordRuntime.update(
                            WakeWordMode.PROCESSING,
                            "Searching the public web with the recognized question text.",
                        )
                        updateNotification("Searching public web results")
                        try {
                            val answer = WebSearchAnswerComposer.compose(webSearchClient.search(query))
                            if (answer == null) {
                                val emptyMessage =
                                    "I couldn't find useful web results for that question. Try rephrasing it."
                                emptyMessage to emptyMessage
                            } else {
                                answer.conversationText() to answer.spokenSummary
                            }
                        } catch (error: java.io.IOException) {
                            val failureMessage =
                                "I couldn't reach the free web-search service. Check your connection and try again."
                            failureMessage to failureMessage
                        } catch (error: IllegalArgumentException) {
                            val failureMessage = error.message ?: "Please try a shorter web-search question."
                            failureMessage to failureMessage
                        }
                    }

                    else -> {
                        val localAnswer = if (
                            parsed is CommandParseResult.Action &&
                            parsed.command == AssistantCommand.Battery
                        ) {
                            batteryResponse()
                        } else {
                            responseProvider.respondTo(text)
                        }
                        localAnswer to localAnswer
                    }
                }
                repository.addMessage(
                    response,
                    MessageSender.ASSISTANT,
                    ConversationType.WAKE_WORD,
                )
                withContext(Dispatchers.Main) {
                    if (!stopping) {
                        Log.i(TAG, "Speaking response: '$response'. Transition: PROCESSING -> SPEAKING.")
                        WakeWordRuntime.update(WakeWordMode.SPEAKING, "FRIDAY is responding.")
                        updateNotification("FRIDAY is speaking")
                        speechPurpose = SpeechPurpose.RESPONSE
                        speechOutput?.speak(spokenResponse)
                    }
                }
            } catch (error: Exception) {
                Log.e(TAG, "Could not process voice command", error)
                withContext(Dispatchers.Main) {
                    if (!stopping) returnToWakeWord("Could not save the conversation. Listening again.")
                }
            }
            Log.i(TAG, "Command processing finished.")
        }
    }

    override fun onFailure(message: String) {
        mainHandler.post {
            if (stopping) return@post
            if (!foregroundStarted) {
                Log.w(TAG, message)
                return@post
            }
            val hadListeningCue = speechPurpose == SpeechPurpose.LISTENING_CUE
            val wasCommandListening = WakeWordRuntime.state.value.mode == WakeWordMode.COMMAND_LISTENING
            speechPurpose = SpeechPurpose.NONE
            if (hadListeningCue) {
                playListeningTone()
                startCommandRecognition()
            } else if (wasCommandListening) {
                speechRecognition?.destroy()
                speechRecognition = null
                returnToWakeWord(message)
            } else {
                returnToWakeWord(message)
            }
        }
    }

    override fun onReady() = Unit

    override fun onFinished() {
        mainHandler.post {
            if (stopping) return@post
            when (speechPurpose) {
                SpeechPurpose.LISTENING_CUE -> {
                    speechPurpose = SpeechPurpose.NONE
                    startCommandRecognition()
                }
                SpeechPurpose.RESPONSE -> {
                    Log.i(TAG, "Response finished. Transition: SPEAKING -> WAITING_FOR_WAKE_WORD.")
                    speechPurpose = SpeechPurpose.NONE
                    startKeywordSpotting()
                }
                SpeechPurpose.NONE -> Unit
            }
        }
    }

    private fun returnToWakeWord(message: String? = null) {
        if (stopping) return
        Log.i(TAG, "Returning to wake-word detection${if (message != null) " (reason: $message)" else ""}.")
        WakeWordRuntime.update(WakeWordMode.STARTING, message ?: "Returning to wake-word listening.")
        startKeywordSpotting()
    }

    private fun playListeningTone() {
        runCatching {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80).apply {
                startTone(ToneGenerator.TONE_PROP_ACK, 220)
                mainHandler.postDelayed({ release() }, 500)
            }
        }
    }

    private fun acquireScreenOffWakeLock() {
        if (screenOffWakeLock?.isHeld == true) return
        screenOffWakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:WakeWord")
            .apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        mainHandler.removeCallbacks(wakeLockRefresh)
        mainHandler.postDelayed(wakeLockRefresh, WAKE_LOCK_REFRESH_MS)
    }

    private fun refreshScreenOffWakeLock() {
        val wakeLock = screenOffWakeLock ?: return
        if (stopping || !foregroundStarted) return
        try {
            if (wakeLock.isHeld) wakeLock.release()
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not renew screen-off wake lock.", error)
            failAndStop("Android stopped screen-off wake-word listening.")
            return
        }
        mainHandler.postDelayed(wakeLockRefresh, WAKE_LOCK_REFRESH_MS)
    }

    private fun releaseScreenOffWakeLock() {
        mainHandler.removeCallbacks(wakeLockRefresh)
        val wakeLock = screenOffWakeLock
        screenOffWakeLock = null
        if (wakeLock?.isHeld == true) {
            try {
                wakeLock.release()
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not release screen-off wake lock.", error)
            }
        }
    }

    private fun speakServiceResponse(message: String) {
        WakeWordRuntime.update(WakeWordMode.SPEAKING, message)
        updateNotification(message)
        speechPurpose = SpeechPurpose.RESPONSE
        speechOutput?.speak(message)
    }

    private fun batteryResponse(): String {
        val manager = getSystemService(android.os.BatteryManager::class.java)
        val level = manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level !in 0..100) return "I couldn't read the battery level."
        val status = registerReceiver(
            null,
            android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
        return "Battery is at $level percent${if (charging) " and charging" else ""}."
    }

    private fun postPendingCommandNotification(deviceLocked: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return

        val openIntent = PendingIntent.getActivity(
            this,
            PendingVoiceCommandStore.NOTIFICATION_ID,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val visibleText = if (deviceLocked) {
            "Unlock your phone to perform operations."
        } else {
            "Open FRIDAY to continue this operation."
        }
        val notification = NotificationCompat.Builder(this, PENDING_COMMAND_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("FRIDAY heard you")
            .setContentText(visibleText)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(this, PENDING_COMMAND_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("FRIDAY")
                    .setContentText("Unlock to continue.")
                    .build(),
            )
            .build()
        try {
            manager.notify(PendingVoiceCommandStore.NOTIFICATION_ID, notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "Android blocked the pending-command notification.", error)
        }
    }

    private fun stopListening() {
        Log.i(TAG, "Stop requested for wake-word service.")
        if (stopping) {
            stopSelf()
            return
        }
        stopping = true
        AssistantPreferences.setWakeWordRequested(this, false)
        loopRequested.set(false)
        keywordJob?.cancel()
        speechRecognition?.stop()
        speechRecognition?.destroy()
        speechRecognition = null
        speechPurpose = SpeechPurpose.NONE
        speechOutput?.stop()
        releaseScreenOffWakeLock()
        MicrophoneArbiter.release(Owner.WAKE_WORD)
        microphoneObserver?.invoke()
        microphoneObserver = null
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        WakeWordRuntime.update(WakeWordMode.OFF)
        stopSelf()
    }

    private fun failAndStop(message: String) {
        stopping = true
        loopRequested.set(false)
        keywordJob?.cancel()
        speechRecognition?.destroy()
        speechRecognition = null
        speechOutput?.stop()
        releaseScreenOffWakeLock()
        MicrophoneArbiter.release(Owner.WAKE_WORD)
        microphoneObserver?.invoke()
        microphoneObserver = null
        WakeWordRuntime.update(WakeWordMode.ERROR, message)
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shows when FRIDAY is listening for its wake word." },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                PENDING_COMMAND_CHANNEL_ID,
                PENDING_COMMAND_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Notifies you when FRIDAY is waiting for an unlocked screen to continue an operation."
            },
        )
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("FRIDAY background listening")
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "Stop listening", stopIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        if (foregroundStarted) {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(content))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopping = true
        loopRequested.set(false)
        releaseScreenOffWakeLock()
        keywordJob?.cancel()
        speechRecognition?.destroy()
        speechOutput?.shutdown()
        microphoneObserver?.invoke()
        microphoneObserver = null
        MicrophoneArbiter.release(Owner.WAKE_WORD)
        val runningJob = keywordJob
        runningJob?.invokeOnCompletion {
            runCatching { keywordSpotter?.release() }
            keywordSpotter = null
        } ?: run {
            runCatching { keywordSpotter?.release() }
            keywordSpotter = null
        }
        serviceScope.coroutineContext[Job]?.cancel()
        if (WakeWordRuntime.state.value.mode != WakeWordMode.ERROR) {
            WakeWordRuntime.update(WakeWordMode.OFF)
        }
        super.onDestroy()
    }

}
