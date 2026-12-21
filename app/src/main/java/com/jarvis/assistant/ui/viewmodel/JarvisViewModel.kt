package com.jarvis.assistant.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.command.AssistantCommand
import com.jarvis.assistant.command.CommandOutcome
import com.jarvis.assistant.command.CommandParseResult
import com.jarvis.assistant.command.CommandProcessor
import com.jarvis.assistant.data.repository.AssistantPreferences
import com.jarvis.assistant.command.PendingCommand
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.RecentConversation
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.search.WebSearchAnswerComposer
import com.jarvis.assistant.search.WebSearchClient
import com.jarvis.assistant.reminder.ReminderManager
import com.jarvis.assistant.reminder.ReminderWriteResult
import com.jarvis.assistant.reminder.displayText
import com.jarvis.assistant.voice.SpeechOutputController
import com.jarvis.assistant.voice.SpeakerVerifier
import com.jarvis.assistant.voice.WakeWordSensitivity
import com.jarvis.assistant.voice.WakeWordSensitivityStore
import com.jarvis.assistant.ui.screens.FloatingShortcutSettings
import com.jarvis.assistant.ui.screens.ReminderSoundSettings
import com.jarvis.assistant.ui.screens.VoiceTestSettings
import com.jarvis.assistant.voice.SpeechRecognitionController
import com.jarvis.assistant.voice.MicrophoneArbiter
import com.jarvis.assistant.voice.WakeWordRuntime
import com.jarvis.assistant.voice.WakeWordMode
import com.jarvis.assistant.voice.WakeWordService
import com.jarvis.assistant.voice.WakeWordUiState
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class AssistantStatus {
    READY,
    LISTENING,
    PROCESSING,
    SPEAKING,
}

class JarvisViewModel(
    context: Context,
    private val repository: ConversationRepository,
    private val commandProcessor: CommandProcessor,
    private val webSearchClient: WebSearchClient,
    private val reminderManager: ReminderManager,
) : ViewModel(), SpeechRecognitionController.Listener, SpeechOutputController.Listener {
    private val appContext = context.applicationContext

    val messages: StateFlow<List<ConversationMessage>> = repository.tapAndSpeakMessages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )
    val tapAndSpeakConversations = repository.observeConversations(ConversationType.TAP_AND_SPEAK)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val wakeWordConversations = repository.observeConversations(ConversationType.WAKE_WORD)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val recentConversations: StateFlow<List<RecentConversation>> =
        repository.observeRecentConversations(RECENT_CONVERSATION_LIMIT)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val selectedHistoryId = MutableStateFlow<Long?>(null)
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedHistoryMessages: StateFlow<List<ConversationMessage>> =
        selectedHistoryId.flatMapLatest { id ->
            id?.let(repository::observeConversationMessages) ?: flowOf(emptyList())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _status = MutableStateFlow(AssistantStatus.READY)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /**
     * Live microphone amplitude in 0..1 for the orb's listening meter. Updated from the speech
     * recognizer's RMS callback and decayed toward 0 when nothing arrives, so the orb stops
     * moving the moment listening ends.
     */
    private val _inputLevel = MutableStateFlow(0f)
    val inputLevel: StateFlow<Float> = _inputLevel.asStateFlow()
    private var decayJob: kotlinx.coroutines.Job? = null

    private val _webSearchEnabled =
        MutableStateFlow(AssistantPreferences.isWebSearchEnabled(appContext))
    val webSearchEnabled: StateFlow<Boolean> = _webSearchEnabled.asStateFlow()

    private val _speechRate = MutableStateFlow(AssistantPreferences.speechRate(appContext))
    val speechRate: StateFlow<Float> = _speechRate.asStateFlow()

    /**
     * Increments when a reminder notification is tapped, so the Compose screen can open the
     * Reminders view. A counter (not a flag) means tapping twice opens it again after closing.
     */
    private val _openRemindersRequest = MutableStateFlow(0)
    val openRemindersRequest: StateFlow<Int> = _openRemindersRequest.asStateFlow()

    fun requestOpenReminders() {
        _openRemindersRequest.value = _openRemindersRequest.value + 1
    }

    /** Optional owner check, off unless a profile exists and the user enabled it. */
    private val _voiceCheckEnabled = MutableStateFlow(SpeakerVerifier.isEnabled(appContext))
    val voiceCheckEnabled: StateFlow<Boolean> = _voiceCheckEnabled.asStateFlow()
    private val _voiceProfileExists = MutableStateFlow(SpeakerVerifier.hasProfile(appContext))
    val voiceProfileExists: StateFlow<Boolean> = _voiceProfileExists.asStateFlow()

    /** Acceptance distance for the local speaker check (lower = stricter). */
    private val _voiceThreshold = MutableStateFlow(SpeakerVerifier.threshold(appContext))
    val voiceThreshold: StateFlow<Float> = _voiceThreshold.asStateFlow()

    fun setVoiceThreshold(distance: Float) {
        SpeakerVerifier.setThreshold(appContext, distance)
        _voiceThreshold.value = SpeakerVerifier.threshold(appContext)
    }

    /** Enables or disables the local owner check. Never bypasses the device lock. */
    fun setWakeWordSensitivity(sensitivity: WakeWordSensitivity) {
        WakeWordSensitivityStore.setSensitivity(appContext, sensitivity)
        _wakeWordSensitivity.value = WakeWordSensitivityStore.sensitivity(appContext)
        _notice.value = "Wake-word sensitivity set to ${sensitivity.label}. Restart background listening to apply it."
    }

    private val _wakeWordSensitivity = MutableStateFlow(WakeWordSensitivityStore.sensitivity(appContext))
    val wakeWordSensitivity: StateFlow<WakeWordSensitivity> = _wakeWordSensitivity.asStateFlow()

    /** Enables or disables the local owner check. Never bypasses the device lock. */
    fun setVoiceCheckEnabled(enabled: Boolean) {
        if (enabled && !SpeakerVerifier.hasProfile(appContext)) {
            _notice.value =
                "Enrol your voice first. Until then FRIDAY answers anyone who says its wake word."
            return
        }
        SpeakerVerifier.setEnabled(appContext, enabled)
        _voiceCheckEnabled.value = SpeakerVerifier.isEnabled(appContext)
        _voiceProfileExists.value = SpeakerVerifier.hasProfile(appContext)
    }

    val wakeWordState: StateFlow<WakeWordUiState> = WakeWordRuntime.state
    private val _wakeWordRequested =
        MutableStateFlow(AssistantPreferences.isWakeWordRequested(appContext))
    val wakeWordRequested: StateFlow<Boolean> = _wakeWordRequested.asStateFlow()

    // ---- Settings: floating shortcut, reminder sound, voice test -------------------------

    private val settingsController =
        com.jarvis.assistant.settings.SettingsController(appContext)
    private val voiceTestRecorder = com.jarvis.assistant.voice.VoiceTestRecorder(appContext)
    private val voiceEnrolmentRecorder = com.jarvis.assistant.voice.VoiceEnrolmentRecorder(appContext)

    private val _floatingShortcut =
        MutableStateFlow(settingsController.floatingShortcutSettings())
    val floatingShortcut: StateFlow<FloatingShortcutSettings> = _floatingShortcut.asStateFlow()

    private val _reminderSound = MutableStateFlow(settingsController.reminderSoundSettings())
    val reminderSound: StateFlow<ReminderSoundSettings> = _reminderSound.asStateFlow()

    val voiceTest: StateFlow<VoiceTestSettings> = voiceTestRecorder.state

    /** Live state of the explicit owner voice enrolment flow. */
    val voiceEnrolment: StateFlow<com.jarvis.assistant.ui.screens.VoiceEnrolment> =
        voiceEnrolmentRecorder.state

    /**
     * Re-reads every settings value that depends on Android state (permissions, service
     * running, battery exemption). Called whenever the Settings screen becomes visible again,
     * so returning from the overlay permission screen updates the rows automatically.
     */
    fun refreshSettingsState() {
        _floatingShortcut.value = settingsController.floatingShortcutSettings()
        _reminderSound.value = settingsController.reminderSoundSettings()
        _voiceCheckEnabled.value = SpeakerVerifier.isEnabled(appContext)
        _voiceProfileExists.value = SpeakerVerifier.hasProfile(appContext)
    }

    /**
     * Turns the floating shortcut on. The overlay permission is requested through Android's own
     * settings screen, and only at this moment - never at app start.
     */
    fun enableFloatingShortcut() {
        val result = settingsController.enableFloatingShortcut()
        if (result != null) {
            _notice.value = result
            settingsController.openOverlaySettings()
        } else {
            _notice.value = null
        }
        refreshSettingsState()
    }

    fun disableFloatingShortcut() {
        settingsController.disableFloatingShortcut()
        refreshSettingsState()
    }

    fun restartFloatingShortcut() {
        val result = settingsController.restartFloatingShortcut()
        if (result != null) _notice.value = result
        refreshSettingsState()
    }

    fun stopFloatingShortcutService() {
        settingsController.stopFloatingShortcutService()
        refreshSettingsState()
    }

    fun openOverlayPermissionSettings() {
        settingsController.openOverlaySettings()?.let { _notice.value = it }
        refreshSettingsState()
    }

    /** Sets the reminder sound from the system picker's result. */
    fun setReminderSound(uri: android.net.Uri) {
        settingsController.setSystemRingtone(uri)
        _reminderSound.value = settingsController.reminderSoundSettings()
    }

    /** Imports a sound file the user chose; reports a refusal honestly. */
    fun importReminderSound(uri: android.net.Uri, displayName: String?) {
        settingsController.stopPreview()
        val error = settingsController.importSoundFile(uri, displayName)
        _reminderSound.value = settingsController.reminderSoundSettings(message = error)
    }

    fun previewReminderSound() {
        val current = settingsController.reminderSoundSettings(previewing = true)
        val error = settingsController.previewSound()
        _reminderSound.value = if (error != null) {
            settingsController.reminderSoundSettings(message = error)
        } else {
            current
        }
        // A ringtone preview is short; clear the flag so the button label returns to PREVIEW.
        viewModelScope.launch {
            kotlinx.coroutines.delay(6_000)
            settingsController.stopPreview()
            _reminderSound.value = settingsController.reminderSoundSettings()
        }
    }

    fun stopReminderSoundPreview() {
        settingsController.stopPreview()
        _reminderSound.value = settingsController.reminderSoundSettings()
    }

    fun resetReminderSound() {
        settingsController.resetReminderSound()
        _reminderSound.value = settingsController.reminderSoundSettings()
    }

    /** Records the user's own voice and reports what the real engine matched. */
    fun startVoiceTest() {
        if (ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            _notice.value = "Allow microphone access to run the voice test."
            return
        }
        voiceTestRecorder.start()
    }

    /** Starts the explicit enrolment: the user asks for it, then speaks three samples. */
    fun startVoiceEnrolment() {
        if (ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            _notice.value = "Allow microphone access to enrol your voice."
            return
        }
        voiceEnrolmentRecorder.start()
    }

    fun cancelVoiceEnrolment() {
        voiceEnrolmentRecorder.cancel()
    }

    /** Removes the stored speaker template and disables the owner check with it. */
    fun forgetVoiceProfile() {
        voiceEnrolmentRecorder.forget()
        refreshSettingsState()
        _notice.value = "Voice profile removed. FRIDAY answers anyone who says its wake word."
    }

    private val _pendingAction = MutableStateFlow<PendingCommand?>(null)
    val pendingAction: StateFlow<PendingCommand?> = _pendingAction.asStateFlow()
    private var nextActionId = 0L

    private val speechRecognition = SpeechRecognitionController(context, this)
    private val speechOutput = SpeechOutputController(context, this)

    init {
        speechOutput.setSpeechRate(_speechRate.value)
    }

    fun startListening() {
        _notice.value = null
        _status.value = AssistantStatus.LISTENING
        // Android's SpeechRecognizer takes the microphone itself, outside this process's
        // control. Release whatever FRIDAY holds first, so the recognizer is not fighting a
        // live AudioRecord (which makes one of the two return silence).
        MicrophoneArbiter.pauseForForegroundRecognition()
        speechRecognition.start()
    }

    fun stopListening() {
        speechRecognition.stop()
        _status.value = AssistantStatus.READY
        // Microphone is released here; drop the level so the orb settles immediately.
        _inputLevel.value = 0f
        MicrophoneArbiter.resumeAfterForegroundRecognition()
    }

    /** Receives the recognizer's RMS level and keeps a short, smooth average. */
    override fun onInputLevel(rmsdB: Float) {
        // Android reports roughly -2..10 dB for speech; normalise to 0..1.
        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        _inputLevel.value = (_inputLevel.value * 0.6f) + (normalized * 0.4f)
    }

    fun stopSpeaking() {
        speechOutput.stop()
        _status.value = AssistantStatus.READY
    }

    fun addNotice(message: String) {
        _notice.value = message
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        AssistantPreferences.setWebSearchEnabled(appContext, enabled)
        _webSearchEnabled.value = enabled
    }

    fun setSpeechRate(rate: Float) {
        val normalized = rate.coerceIn(
            AssistantPreferences.MIN_SPEECH_RATE,
            AssistantPreferences.MAX_SPEECH_RATE,
        )
        AssistantPreferences.setSpeechRate(appContext, normalized)
        _speechRate.value = normalized
        speechOutput.setSpeechRate(normalized)
    }

    fun startBackgroundWakeWordListening() {
        AssistantPreferences.setWakeWordRequested(appContext, true)
        _wakeWordRequested.value = true
        _notice.value = null
        WakeWordRuntime.update(
            WakeWordMode.STARTING,
            "Starting the foreground listening service.",
        )
        try {
            WakeWordService.start(appContext)
        } catch (error: RuntimeException) {
            val message = error.message ?: "Android could not start background listening."
            WakeWordRuntime.update(WakeWordMode.ERROR, message)
            _notice.value = message
        }
    }

    fun stopBackgroundWakeWordListening() {
        AssistantPreferences.setWakeWordRequested(appContext, false)
        _wakeWordRequested.value = false
        try {
            WakeWordService.stop(appContext)
        } catch (error: RuntimeException) {
            val message = error.message ?: "Android could not stop background listening."
            _notice.value = message
        }
    }

    fun refreshWakeWordRequested() {
        _wakeWordRequested.value = AssistantPreferences.isWakeWordRequested(appContext)
    }

    fun startNewConversation() {
        viewModelScope.launch { repository.startNewConversation(ConversationType.TAP_AND_SPEAK) }
    }

    // ---- Reminder management screen actions -------------------------------------------

    fun createReminder(title: String, scheduledAt: Long) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { reminderManager.createAt(title, scheduledAt) }
            _notice.value = resultMessage(result)
        }
    }

    fun editReminder(reminderId: Long, title: String, scheduledAt: Long) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { reminderManager.edit(reminderId, title, scheduledAt) }
            _notice.value = resultMessage(result)
        }
    }

    fun cancelReminder(reminderId: Long) {
        viewModelScope.launch {
            val cancelled = withContext(Dispatchers.IO) { reminderManager.cancel(reminderId) }
            _notice.value = if (cancelled) {
                "Reminder cancelled."
            } else {
                "That reminder was already finished, so nothing changed."
            }
        }
    }

    fun completeReminder(reminderId: Long) {
        viewModelScope.launch {
            val completed = withContext(Dispatchers.IO) { reminderManager.markCompleted(reminderId) }
            _notice.value = if (completed) {
                "Reminder marked completed."
            } else {
                "That reminder was already finished."
            }
        }
    }

    fun deleteReminder(reminderId: Long) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { reminderManager.delete(reminderId) }
            _notice.value = if (deleted) "Reminder deleted." else "That reminder no longer exists."
        }
    }

    /** Re-arms every pending reminder; the visible effect is a refreshed, verified list. */
    fun reconcileReminders() {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) {
                try {
                    reminderManager.reconcilePendingReminders()
                    reminderManager.pendingReminders().size
                } catch (error: Exception) {
                    Log.w("JarvisViewModel", "Reminder refresh failed.", error)
                    -1
                }
            }
            _notice.value = if (count >= 0) "Reminders refreshed and re-armed." else "Reminders could not be refreshed."
        }
    }

    private fun resultMessage(result: ReminderWriteResult): String = when (result) {
        is ReminderWriteResult.Success -> result.message
        is ReminderWriteResult.Duplicate -> result.message
        is ReminderWriteResult.Failed -> result.message
    }

    fun selectHistoryConversation(conversationId: Long?) {
        selectedHistoryId.value = conversationId
    }

    fun deleteConversation(conversationId: Long) {
        viewModelScope.launch { repository.deleteConversation(conversationId) }
    }

    fun clearHistory(type: ConversationType) {
        selectedHistoryId.value = null
        viewModelScope.launch { repository.clearHistory(type) }
    }

    override fun onListeningStarted() {
        _status.value = AssistantStatus.LISTENING
        _notice.value = speechRecognition.recognitionModeDescription()
    }

    override fun onFinalResult(text: String) {
        processRecognizedText(text, ConversationType.TAP_AND_SPEAK)
    }

    fun submitText(
        text: String,
        type: ConversationType = ConversationType.TAP_AND_SPEAK,
    ) {
        processRecognizedText(text, type)
    }

    /** Lists only the alarms FRIDAY created, from its own registry. */
    private suspend fun listFridayAlarms(): String = withContext(Dispatchers.IO) {
        val matches = alarmCatalog.activeMatches()
        if (matches.isEmpty()) {
            "You have no FRIDAY alarms set."
        } else {
            "You have ${matches.size} FRIDAY alarm${if (matches.size == 1) "" else "s"}: " +
                matches.joinToString(separator = "; ") { match ->
                    val label = com.jarvis.assistant.alarm.FridayAlarmManager.format(match.hour, match.minute)
                    if (match.count > 1) "$label (${match.count} alarms)" else label
                } + "."
        }
    }

    /** Explains a FRIDAY-alarm cancellation result. Deletion happens in the activity. */
    private suspend fun cancelFridayAlarm(hour: Int, minute: Int): String = withContext(Dispatchers.IO) {
        val matches = alarmCatalog.findExact(hour, minute)
        val label = com.jarvis.assistant.alarm.FridayAlarmManager.format(hour, minute)
        when {
            matches.isEmpty() -> "I couldn't find a FRIDAY alarm set for $label, so nothing was deleted."
            matches.size > 1 ->
                "There are ${matches.size} FRIDAY alarms at $label. Say delete all my alarms, " +
                    "or remove the one you mean in the Clock app."
            else -> "Please confirm deleting your $label alarm."
        }
    }

    private val alarmCatalog by lazy {
        com.jarvis.assistant.alarm.FridayAlarmManager(
            appContext,
            com.jarvis.assistant.data.local.JarvisDatabaseFactory.create(appContext).fridayAlarmDao(),
        )
    }

    private fun processRecognizedText(text: String, type: ConversationType) {
        if (text.isBlank()) return
        _status.value = AssistantStatus.PROCESSING
        _notice.value = null
        viewModelScope.launch {
            try {
                repository.addMessage(text, MessageSender.USER, type)
                val response = when (val parsed = commandProcessor.parse(text)) {
                    is CommandParseResult.Action -> {
                        val command = parsed.command
                        // These are answered here (no Activity needed) or queued for one.
                        when (command) {
                            is AssistantCommand.WebSearch -> {
                                searchAndReply(command.query, type)
                                return@launch
                            }
                            is AssistantCommand.SetReminder,
                            is AssistantCommand.SetReminderAt,
                            is AssistantCommand.CancelReminder,
                            is AssistantCommand.CancelReminderByTitle,
                            AssistantCommand.ListReminders -> {
                                processReminder(command, type)
                                return@launch
                            }
                            AssistantCommand.ListFridayAlarms -> {
                                reply(listFridayAlarms(), type = type)
                                return@launch
                            }
                            is AssistantCommand.CancelFridayAlarm -> {
                                // Only alarms in FRIDAY's own registry can match, so an exact
                                // record is always identified before anything is deleted.
                                reply(cancelFridayAlarm(command.hour, command.minute), type = type)
                                return@launch
                            }
                            AssistantCommand.DeleteAllFridayAlarms -> {
                                // Deliberately requires confirmation in the Activity first.
                                queueAction(command, type)
                                return@launch
                            }
                            else -> Unit
                        }
                        queueAction(command, type)
                        return@launch
                    }
                    is CommandParseResult.Clarification -> parsed.message
                    CommandParseResult.Conversation -> {
                        commandProcessor.knownConversationalResponse(text)
                            ?: if (_webSearchEnabled.value) {
                                searchAndReply(text, type)
                                return@launch
                            } else {
                                commandProcessor.conversationalResponse(text)
                            }
                    }
                }
                reply(response, type = type)
            } catch (error: Exception) {
                Log.e("JarvisViewModel", "Could not process recognized command", error)
                _status.value = AssistantStatus.READY
                _notice.value = "I couldn't process that command. Please try again."
            }
        }
    }

    /**
     * Stores an action for the resumed screen to start. The action stays in the ViewModel
     * across configuration changes, but its single result is persisted once, so rotation
     * cannot execute it or add its response twice.
     */
    private fun queueAction(command: AssistantCommand, type: ConversationType) {
        val label = when (command) {
            is AssistantCommand.SetAlarm -> "Setting the alarm…"
            is AssistantCommand.SetTimer -> "Starting the timer…"
            is AssistantCommand.OpenApp -> "Opening ${command.name}…"
            is AssistantCommand.OpenAppThen -> "Opening ${command.name}…"
            is AssistantCommand.CallContact -> "Looking up ${command.name}…"
            is AssistantCommand.CallNumber -> "Placing the call…"
            is AssistantCommand.MessageContact -> "Preparing a message to ${command.name}…"

            is AssistantCommand.Wifi -> "Switching Wi-Fi…"
            is AssistantCommand.Bluetooth -> "Opening Bluetooth…"
            is AssistantCommand.Flashlight -> "Switching the flashlight…"
            is AssistantCommand.Volume -> "Changing the volume…"
            is AssistantCommand.VolumeAdjust -> "Changing the volume…"
            AssistantCommand.Mute -> "Muting…"
            AssistantCommand.Unmute -> "Unmuting…"
            AssistantCommand.Battery -> "Checking the battery…"
            AssistantCommand.TellTime -> "Checking the time…"
            AssistantCommand.TellDate -> "Checking the date…"
            AssistantCommand.ListApps -> "Reading your apps…"
            is AssistantCommand.OpenSettings -> "Opening settings…"
            is AssistantCommand.WebSearch -> "Searching…"
            is AssistantCommand.SetReminder -> "Scheduling reminder…"
            is AssistantCommand.SetReminderAt -> "Scheduling reminder…"
            is AssistantCommand.CancelReminder -> "Cancelling reminder…"
            is AssistantCommand.CancelReminderByTitle -> "Cancelling reminder…"
            AssistantCommand.ListReminders -> "Checking reminders…"
            AssistantCommand.ListFridayAlarms -> "Checking alarms…"
            is AssistantCommand.CancelFridayAlarm -> "Checking alarms…"
            AssistantCommand.DeleteAllFridayAlarms -> "Deleting FRIDAY alarms…"
            AssistantCommand.Cancel -> "Cancelling…"
        }
        _notice.value = label
        _pendingAction.value = PendingCommand(++nextActionId, command, type)
    }

    /** Claims a queued action. Returns null if this action already ran. */
    fun claimPendingAction(id: Long): PendingCommand? {
        val pending = _pendingAction.value
        if (pending?.id != id) return null
        _pendingAction.value = null
        return pending
    }

    fun completeAction(pending: PendingCommand, outcome: CommandOutcome) {
        val command = pending.command
        // Only the outcome *type* is logged. The message can contain a reminder title, a
        // contact name or a phone number, and recognised content must not reach logcat.
        Log.i("JarvisViewModel", "Action outcome: ${outcome::class.simpleName}")
        // The status text must never be left on "Looking up…" when another app (dialer,
        // Clock, Messages) takes the foreground and the user comes back to JARVIS.
        _notice.value = null
        viewModelScope.launch {
            if (outcome is CommandOutcome.HandedOff) {
                _status.value = AssistantStatus.READY
                repository.addMessage(
                    outcome.message,
                    MessageSender.ASSISTANT,
                    pending.conversationType,
                )
                speechOutput.speak(outcome.message)
            } else {
                reply(outcome.message, type = pending.conversationType)
            }
        }
    }

    /** Must be called from a coroutine; saves and speaks the response exactly once. */
    private suspend fun reply(
        response: String,
        spokenText: String = response,
        type: ConversationType = ConversationType.TAP_AND_SPEAK,
    ) {
        _notice.value = null
        repository.addMessage(response, MessageSender.ASSISTANT, type)
        _status.value = AssistantStatus.SPEAKING
        speechOutput.speak(spokenText)
    }

    private suspend fun searchAndReply(query: String, type: ConversationType) {
        if (!_webSearchEnabled.value) {
            reply("Web search is off. You can turn it on in FRIDAY Settings.", type = type)
            return
        }

        _notice.value = "Searching public web results…"
        try {
            val results = webSearchClient.search(query)
            val answer = WebSearchAnswerComposer.compose(results)
            if (answer == null) {
                reply(
                    "I couldn't find useful web results for that question. Try rephrasing it.",
                    type = type,
                )
            } else {
                reply(answer.conversationText(), answer.spokenSummary, type)
            }
        } catch (error: IOException) {
            reply(
                "I couldn't reach the free web-search service. Check your connection and try again.",
                type = type,
            )
        } catch (error: IllegalArgumentException) {
            reply(error.message ?: "Please try a shorter web-search question.", type = type)
        }
    }

    private suspend fun processReminder(command: AssistantCommand, type: ConversationType) {
        try {
            val response = when (command) {
                is AssistantCommand.SetReminderAt -> {
                    val result = withContext(Dispatchers.IO) {
                        reminderManager.createAt(command.title, command.scheduledAt)
                    }
                    when (result) {
                        is ReminderWriteResult.Success -> result.message
                        is ReminderWriteResult.Duplicate -> result.message
                        is ReminderWriteResult.Failed -> result.message
                    }
                }
                is AssistantCommand.SetReminder -> {
                    val result = withContext(Dispatchers.IO) {
                        reminderManager.createAt(
                            command.title,
                            System.currentTimeMillis() + command.delayMillis,
                        )
                    }
                    when (result) {
                        is ReminderWriteResult.Success -> result.message
                        is ReminderWriteResult.Duplicate -> result.message
                        is ReminderWriteResult.Failed -> result.message
                    }
                }
                is AssistantCommand.CancelReminder -> {
                    val cancelled = withContext(Dispatchers.IO) {
                        reminderManager.cancel(command.reminderId)
                    }
                    if (cancelled) {
                        "Cancelled reminder #${command.reminderId}."
                    } else {
                        "There is no pending reminder #${command.reminderId}."
                    }
                }
                is AssistantCommand.CancelReminderByTitle -> {
                    val result = withContext(Dispatchers.IO) {
                        reminderManager.cancelByTitle(command.title)
                    }
                    when (result) {
                        is ReminderWriteResult.Success -> result.message
                        is ReminderWriteResult.Duplicate -> result.message
                        is ReminderWriteResult.Failed -> result.message
                    }
                }
                AssistantCommand.ListReminders -> {
                    val reminders = withContext(Dispatchers.IO) { reminderManager.pendingReminders() }
                    if (reminders.isEmpty()) {
                        "There are no upcoming FRIDAY reminders."
                    } else {
                        "You have ${reminders.size} upcoming reminder${if (reminders.size == 1) "" else "s"}: " +
                            reminders.joinToString(separator = "; ") {
                                "${it.title} at ${ReminderManager.speakTime(it.scheduledAt)}"
                            } + "."
                    }
                }
                else -> return
            }
            reply(response, type = type)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            Log.w("JarvisViewModel", "Reminder request was not completed.", error)
            reply(error.message ?: "FRIDAY could not complete the reminder request.", type = type)
        } catch (error: Exception) {
            Log.e("JarvisViewModel", "Reminder request failed.", error)
            reply("FRIDAY could not complete the reminder request. No success was recorded.", type = type)
        }
    }

    override fun onFailure(message: String) {
        _status.value = AssistantStatus.READY
        _notice.value = message
        MicrophoneArbiter.resumeAfterForegroundRecognition()
    }

    override fun onReady() = Unit

    override fun onFinished() {
        _status.value = AssistantStatus.READY
        MicrophoneArbiter.resumeAfterForegroundRecognition()
    }

    override fun onCleared() {
        speechRecognition.destroy()
        speechOutput.shutdown()
        super.onCleared()
    }

    private companion object {
        const val RECENT_CONVERSATION_LIMIT = 3
    }
}
