package com.jarvis.assistant.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.local.ReminderStatus
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.reminder.ReminderAlarmScheduler
import com.jarvis.assistant.reminder.ReminderManager
import com.jarvis.assistant.settings.ringtonePickerIntent
import com.jarvis.assistant.settings.soundFilePickerIntent
import com.jarvis.assistant.ui.components.FridayOrb
import com.jarvis.assistant.ui.components.toOrbState
import com.jarvis.assistant.model.RecentConversation
import com.jarvis.assistant.ui.theme.Blue
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Navy
import com.jarvis.assistant.ui.theme.Panel
import com.jarvis.assistant.ui.viewmodel.AssistantStatus
import com.jarvis.assistant.ui.viewmodel.JarvisViewModel
import com.jarvis.assistant.voice.WakeWordMode
import com.jarvis.assistant.voice.WakeWordSensitivity
import com.jarvis.assistant.voice.WakeWordUiState
import java.util.Locale

@Composable
fun HomeScreen(
    viewModel: JarvisViewModel,
    appVersion: String,
    onCheckUpdates: () -> Unit,
) {
    val context = LocalContext.current
    val messages by viewModel.messages.collectAsState()
    val status by viewModel.status.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val inputLevel by viewModel.inputLevel.collectAsState()
    val wakeWordState by viewModel.wakeWordState.collectAsState()
    val wakeWordRequested by viewModel.wakeWordRequested.collectAsState()
    val webSearchEnabled by viewModel.webSearchEnabled.collectAsState()
    val speechRate by viewModel.speechRate.collectAsState()
    val voiceCheckEnabled by viewModel.voiceCheckEnabled.collectAsState()
    val voiceProfileExists by viewModel.voiceProfileExists.collectAsState()
    val voiceEnrolment by viewModel.voiceEnrolment.collectAsState()
    val voiceThreshold by viewModel.voiceThreshold.collectAsState()
    val wakeWordSensitivity by viewModel.wakeWordSensitivity.collectAsState()
    var showClearConfirmation by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val floatingShortcut by viewModel.floatingShortcut.collectAsState()
    val reminderSound by viewModel.reminderSound.collectAsState()
    val voiceTest by viewModel.voiceTest.collectAsState()

    // The system ringtone picker, and the document picker for an audio file. Both are
    // user-initiated, so nothing is downloaded or read without a tap.
    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = result.data?.getParcelableExtra<android.net.Uri>(
                android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
            )
            if (uri != null) viewModel.setReminderSound(uri)
        }
    }
    val soundFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            // Persist the read grant so the copy still works if the process is recreated.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val name = result.data?.getStringExtra("android.provider.extra.TITLE")
                ?: android.provider.DocumentsContract.getDocumentId(uri)
            viewModel.importReminderSound(uri, name)
        }
    }
    var showHistory by remember { mutableStateOf(false) }
    var showReminders by remember { mutableStateOf(false) }
    // The floating shortcut can activate while the app is open. The orb must reflect it, so the
    // app never shows a calm idle sphere while the microphone is actually open.
    val shortcutState by com.jarvis.assistant.voice.ShortcutRuntime.state.collectAsState()
    // The background service owns the microphone most of the time, so the waiting orb reacts to
    // the real level the keyword spotter is hearing - not to a timer.
    val wakeWordLevel by com.jarvis.assistant.voice.WakeWordLevel.state.collectAsState()
    val effectiveStatus = when (shortcutState.mode) {
        com.jarvis.assistant.voice.ShortcutMode.LISTENING -> AssistantStatus.LISTENING
        com.jarvis.assistant.voice.ShortcutMode.PROCESSING -> AssistantStatus.PROCESSING
        com.jarvis.assistant.voice.ShortcutMode.SPEAKING -> AssistantStatus.SPEAKING
        com.jarvis.assistant.voice.ShortcutMode.IDLE,
        com.jarvis.assistant.voice.ShortcutMode.HIDDEN -> status
    }
    val effectiveLevel = when {
        shortcutState.mode == com.jarvis.assistant.voice.ShortcutMode.LISTENING -> shortcutState.level
        effectiveStatus == AssistantStatus.READY && wakeWordRequested -> wakeWordLevel
        else -> inputLevel
    }
    // Every time Settings becomes visible, re-read permission and service state, so returning
    // from Android's overlay screen shows the result immediately.
    LaunchedEffect(showSettings) {
        if (showSettings) viewModel.refreshSettingsState()
    }
    // A reminder-notification tap asks for this screen directly.
    val openRemindersRequest by viewModel.openRemindersRequest.collectAsState()
    LaunchedEffect(openRemindersRequest) {
        if (openRemindersRequest > 0) showReminders = true
    }
    var historyType by remember { mutableStateOf(ConversationType.TAP_AND_SPEAK) }
    var selectedHistorySessionId by remember { mutableStateOf<Long?>(null) }
    val tapAndSpeakConversations by viewModel.tapAndSpeakConversations.collectAsState()
    val wakeWordConversations by viewModel.wakeWordConversations.collectAsState()
    val recentConversations by viewModel.recentConversations.collectAsState()
    val selectedHistoryMessages by viewModel.selectedHistoryMessages.collectAsState()

    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startListening()
        } else {
            viewModel.addNotice("Microphone permission was denied. Allow it in app settings to use voice input.")
        }
    }

    val reminderManager by remember { mutableStateOf(ReminderManagerHolder.manager(context)) }
    val reminders by reminderManager.observeAll().collectAsState(initial = emptyList())
    val exactAlarmsAllowed = remember(reminders, showReminders) {
        !ReminderAlarmScheduler(context).needsExactAlarmPermission()
    }
    val notificationsAllowed = remember(showReminders) {
        ReminderManager.notificationsEnabled(context)
    }

    val backgroundListeningPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val microphoneGranted = results[Manifest.permission.RECORD_AUDIO]
            ?: ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            (results[Manifest.permission.POST_NOTIFICATIONS]
                ?: ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        when {
            !microphoneGranted ->
                viewModel.addNotice("Microphone permission is required for wake-word listening.")
            !notificationsGranted ->
                viewModel.addNotice("Allow notifications so Android can show the required persistent listening notification.")
            else -> viewModel.startBackgroundWakeWordListening()
        }
    }

    fun toggleWakeWord(enabled: Boolean) {
        if (!enabled) {
            viewModel.stopBackgroundWakeWordListening()
            return
        }
        val requiredPermissions = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val allGranted = requiredPermissions.all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            viewModel.startBackgroundWakeWordListening()
        } else {
            backgroundListeningPermissions.launch(requiredPermissions.toTypedArray())
        }
    }

    fun openBatterySettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            viewModel.addNotice("Open Android Settings â†’ Apps â†’ FRIDAY â†’ Battery to allow background activity.")
        }
    }

    fun openRecentConversation(conversation: RecentConversation) {
        historyType = conversation.type
        selectedHistorySessionId = conversation.id
        viewModel.selectHistoryConversation(conversation.id)
        showHistory = true
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Start a new conversation?") },
            text = { Text("The current conversation will remain in History. Start a new empty conversation?") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.startNewConversation()
                    showClearConfirmation = false
                }) { Text("START NEW", color = Cyan) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmation = false }) {
                    Text("CANCEL", color = Muted)
                }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted,
        )
    }

    BackHandler(enabled = showSettings || showHistory || showReminders) {
        when {
            showReminders -> showReminders = false
            showSettings -> showSettings = false
            selectedHistorySessionId != null -> {
                selectedHistorySessionId = null
                viewModel.selectHistoryConversation(null)
            }
            else -> showHistory = false
        }
    }
    if (showSettings) {
        SettingsScreen(
            appVersion = appVersion,
            wakeWordState = wakeWordState,
            wakeWordRequested = wakeWordRequested,
            webSearchEnabled = webSearchEnabled,
            speechRate = speechRate,
            voiceCheckEnabled = voiceCheckEnabled,
            voiceProfileExists = voiceProfileExists,
            voiceEnrolment = voiceEnrolment,
            sensitivity = wakeWordSensitivity,
            voiceThreshold = voiceThreshold,
            onVoiceThresholdChange = viewModel::setVoiceThreshold,
            onBack = { showSettings = false },
            onWakeWordToggle = ::toggleWakeWord,
            onBatterySettings = ::openBatterySettings,
            onSearchToggle = viewModel::setWebSearchEnabled,
            onSpeechRateChange = viewModel::setSpeechRate,
            onVoiceCheckToggle = viewModel::setVoiceCheckEnabled,
            onStartVoiceEnrolment = viewModel::startVoiceEnrolment,
            onCancelVoiceEnrolment = viewModel::cancelVoiceEnrolment,
            onForgetVoiceProfile = viewModel::forgetVoiceProfile,
            onSensitivityChange = viewModel::setWakeWordSensitivity,
            onCheckUpdates = {
                showSettings = false
                onCheckUpdates()
            },
            floatingShortcut = floatingShortcut,
            reminderSound = reminderSound,
            voiceTest = voiceTest,
            onEnableFloatingShortcut = viewModel::enableFloatingShortcut,
            onDisableFloatingShortcut = viewModel::disableFloatingShortcut,
            onOpenOverlaySettings = viewModel::openOverlayPermissionSettings,
            onRestartFloatingShortcut = viewModel::restartFloatingShortcut,
            onStopFloatingShortcut = viewModel::stopFloatingShortcutService,
            onPickSystemRingtone = {
                runCatching { ringtonePicker.launch(ringtonePickerIntent(context)) }
                    .onFailure {
                        viewModel.addNotice("This phone has no ringtone picker. Use \u201CAudio file\u201D instead.")
                    }
            },
            onPickSoundFile = {
                runCatching { soundFilePicker.launch(soundFilePickerIntent()) }
                    .onFailure {
                        viewModel.addNotice("This phone has no file picker available.")
                    }
            },
            onPreviewReminderSound = {
                if (reminderSound.previewing) {
                    viewModel.stopReminderSoundPreview()
                } else {
                    viewModel.previewReminderSound()
                }
            },
            onResetReminderSound = viewModel::resetReminderSound,
            onStartVoiceTest = viewModel::startVoiceTest,
        )
    } else if (showHistory) {
        ConversationHistoryScreen(
            type = historyType,
            sessions = if (historyType == ConversationType.WAKE_WORD) {
                wakeWordConversations
            } else {
                tapAndSpeakConversations
            },
            selectedSessionId = selectedHistorySessionId,
            messages = selectedHistoryMessages,
            onTypeSelected = { type ->
                historyType = type
                selectedHistorySessionId = null
                viewModel.selectHistoryConversation(null)
            },
            onOpenSession = { id ->
                selectedHistorySessionId = id
                viewModel.selectHistoryConversation(id)
            },
            onBack = {
                if (selectedHistorySessionId != null) {
                    selectedHistorySessionId = null
                    viewModel.selectHistoryConversation(null)
                } else {
                    showHistory = false
                }
            },
            onDeleteSession = { id ->
                viewModel.deleteConversation(id)
                if (selectedHistorySessionId == id) {
                    selectedHistorySessionId = null
                    viewModel.selectHistoryConversation(null)
                }
            },
            onDeleteAll = { viewModel.clearHistory(historyType) },
        )
    } else if (showReminders) {
        ReminderScreen(
            reminders = reminders,
            exactAlarmsAllowed = exactAlarmsAllowed,
            notificationsAllowed = notificationsAllowed,
            onBack = { showReminders = false },
            onAdd = { title, scheduledAt ->
                viewModel.createReminder(title, scheduledAt)
            },
            onEdit = { id, title, scheduledAt ->
                viewModel.editReminder(id, title, scheduledAt)
            },
            onCancel = { reminder -> viewModel.cancelReminder(reminder.id) },
            onComplete = { reminder -> viewModel.completeReminder(reminder.id) },
            onDelete = { reminder -> viewModel.deleteReminder(reminder.id) },
            onRefresh = { viewModel.reconcileReminders() },
            onOpenExactAlarmSettings = {
                val intent = exactAlarmSettingsIntent(context.packageName)
                if (intent != null) {
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            viewModel.addNotice(
                                "Open Android Settings â†’ Apps â†’ FRIDAY â†’ Alarms & reminders to allow exact alarms.",
                            )
                        }
                } else {
                    viewModel.addNotice("This Android version allows exact alarms without a special setting.")
                }
            },
            onOpenNotificationSettings = {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                runCatching { context.startActivity(intent) }.onFailure {
                    viewModel.addNotice("Open Android Settings â†’ Apps â†’ FRIDAY â†’ Notifications.")
                }
            },
            reminderSoundName = reminderSound.currentName,
            onPickReminderSound = {
                runCatching {
                    ringtonePicker.launch(ringtonePickerIntent(context))
                }.onFailure {
                    viewModel.addNotice("This phone has no ringtone picker. Choose a sound in Settings instead.")
                }
            },
        )
    } else {
        HomeDashboard(
            hasCurrentMessages = messages.isNotEmpty(),
            recentConversations = recentConversations,
            status = effectiveStatus,
            inputLevel = effectiveLevel,
            notice = notice,
            wakeWordState = wakeWordState,
            wakeWordRequested = wakeWordRequested,
            webSearchEnabled = webSearchEnabled,
            upcomingReminderCount = reminders.count { it.status == ReminderStatus.PENDING },
            onSettings = { showSettings = true },
            onReminders = { showReminders = true },
            onHistory = {
                historyType = ConversationType.TAP_AND_SPEAK
                showHistory = true
            },
            onOpenRecentConversation = ::openRecentConversation,
            onStartNewConversation = { showClearConfirmation = true },
            onMicrophone = {
                when (status) {
                    AssistantStatus.LISTENING -> viewModel.stopListening()
                    AssistantStatus.SPEAKING -> viewModel.stopSpeaking()
                    AssistantStatus.PROCESSING -> Unit
                    AssistantStatus.READY -> {
                        if (ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            viewModel.startListening()
                        } else {
                            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
            },
            onSendText = viewModel::submitText,
            onStopSpeaking = viewModel::stopSpeaking,
        )
    }
}

@Composable
private fun HomeDashboard(
    hasCurrentMessages: Boolean,
    recentConversations: List<RecentConversation>,
    status: AssistantStatus,
    inputLevel: Float,
    notice: String?,
    wakeWordState: WakeWordUiState,
    wakeWordRequested: Boolean,
    webSearchEnabled: Boolean,
    upcomingReminderCount: Int,
    onSettings: () -> Unit,
    onReminders: () -> Unit,
    onHistory: () -> Unit,
    onOpenRecentConversation: (RecentConversation) -> Unit,
    onStartNewConversation: () -> Unit,
    onMicrophone: () -> Unit,
    onSendText: (String) -> Unit,
    onStopSpeaking: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF02040A), Color(0xFF07111F), Color(0xFF030712)),
                ),
            ),
    ) {
        var draft by remember { mutableStateOf("") }
        fun submitDraft() {
            val text = draft.trim()
            if (text.isNotEmpty()) {
                onSendText(text)
                draft = ""
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp,
                )
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HomeHeader(
                wakeWordState = wakeWordState,
                wakeWordRequested = wakeWordRequested,
                canStartNewConversation = hasCurrentMessages,
                onNewConversation = onStartNewConversation,
                onHistory = onHistory,
                onSettings = onSettings,
            )
            Spacer(Modifier.height(5.dp))
            FridayOrb(
                state = status.toOrbState(),
                level = if (status == AssistantStatus.SPEAKING) inputLevel.coerceAtLeast(0.35f) else inputLevel,
                diameter = 236.dp,
                onClick = onMicrophone,
            )
            // Greeting and heading follow the reference composition: a soft, small "Hello" and
            // a large two-line question centred beneath the orb.
            Text(
                "Hello",
                color = Color(0xFFB9CBE6),
                fontSize = 13.sp,
                letterSpacing = 0.5.sp,
                textAlign = TextAlign.Center,
            )
            Text(
                "How can I help you today?",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                color = Color.White,
                fontSize = 27.sp,
                lineHeight = 33.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Text(
                when (status) {
                    AssistantStatus.READY -> "Tap the orb or ask anything below."
                    AssistantStatus.LISTENING -> "Listening… speak now."
                    AssistantStatus.PROCESSING -> "FRIDAY is thinking…"
                    AssistantStatus.SPEAKING -> "FRIDAY is speaking."
                },
                color = if (status == AssistantStatus.LISTENING) Color(0xFFE7B6FF) else Muted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )

            if (recentConversations.isEmpty()) {
                Spacer(Modifier.weight(1f))
            } else {
                RecentConversations(
                    conversations = recentConversations,
                    onOpenConversation = onOpenRecentConversation,
                    onViewAll = onHistory,
                    modifier = Modifier.weight(1f),
                )
            }

            if (status == AssistantStatus.SPEAKING) {
                TextButton(onClick = onStopSpeaking, contentPadding = PaddingValues(vertical = 0.dp)) {
                    Text("STOP SPEAKING", color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
                }
            }

            // Tap & Speak actions. The Reminders button opens the management screen; the
            // list itself is kept off this screen on purpose.
            TapAndSpeakActions(
                upcomingReminderCount = upcomingReminderCount,
                onReminders = onReminders,
                onHistory = onHistory,
            )

            notice?.let { message ->
                Text(
                    message,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF111B2B), RoundedCornerShape(14.dp))
                        .border(1.dp, Blue.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    color = Color(0xFFD7E5F4),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center,
                )
            }

            AskAnythingField(
                value = draft,
                onValueChange = { draft = it },
                onMicrophone = onMicrophone,
                onSubmit = ::submitDraft,
                level = inputLevel,
                listening = status == AssistantStatus.LISTENING,
            )
            WakeWordStatusLine(wakeWordState, wakeWordRequested)
            Text(
                if (webSearchEnabled) {
                    "Web search sends only your recognized query to DuckDuckGo."
                } else {
                    "Web search is off · your questions stay on this device."
                },
                color = Color(0xFF697990),
                fontSize = 9.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RecentConversations(
    conversations: List<RecentConversation>,
    onOpenConversation: (RecentConversation) -> Unit,
    onViewAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "RECENT CONVERSATIONS",
                modifier = Modifier.weight(1f),
                color = Muted,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.2.sp,
            )
            TextButton(
                onClick = onViewAll,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text("VIEW ALL", color = Cyan, fontSize = 9.sp, letterSpacing = 0.8.sp)
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(conversations, key = RecentConversation::id) { conversation ->
                RecentConversationRow(
                    conversation = conversation,
                    onClick = { onOpenConversation(conversation) },
                )
            }
        }
    }
}

@Composable
private fun RecentConversationRow(
    conversation: RecentConversation,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .background(Panel.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                conversation.title,
                color = Color(0xFFEAF4FF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                "${conversation.type.label} · ${recentTimestamp(conversation.lastActivity)}",
                color = Muted,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Text("›", color = Cyan.copy(alpha = 0.75f), fontSize = 20.sp)
    }
}

private fun recentTimestamp(timestamp: Long): String {
    val now = java.util.Calendar.getInstance()
    val conversationDate = java.util.Calendar.getInstance().apply {
        timeInMillis = timestamp
    }
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
        .format(java.util.Date(timestamp))
    if (now.get(java.util.Calendar.YEAR) == conversationDate.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == conversationDate.get(java.util.Calendar.DAY_OF_YEAR)
    ) {
        return "Today · $time"
    }

    now.add(java.util.Calendar.DAY_OF_YEAR, -1)
    if (now.get(java.util.Calendar.YEAR) == conversationDate.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == conversationDate.get(java.util.Calendar.DAY_OF_YEAR)
    ) {
        return "Yesterday · $time"
    }
    return java.text.DateFormat.getDateTimeInstance(
        java.text.DateFormat.MEDIUM,
        java.text.DateFormat.SHORT,
    ).format(java.util.Date(timestamp))
}

@Composable
private fun HomeHeader(
    wakeWordState: WakeWordUiState,
    wakeWordRequested: Boolean,
    canStartNewConversation: Boolean,
    onNewConversation: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "FRIDAY",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp,
            )
            Text(
                homeWakeWordLabel(wakeWordState, wakeWordRequested),
                color = Muted,
                fontSize = 10.sp,
            )
        }
        IconButton(
            onClick = onHistory,
        ) {
            Icon(Icons.Default.History, contentDescription = "Conversation history", tint = Color(0xFFDCE8F5))
        }
        IconButton(
            onClick = onNewConversation,
            enabled = canStartNewConversation,
        ) {
            Icon(
                Icons.Default.AddComment,
                contentDescription = "Start a new conversation",
                tint = if (canStartNewConversation) Color(0xFFDCE8F5) else Muted.copy(alpha = 0.4f),
            )
        }
        IconButton(
            onClick = onSettings,
        ) {
            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFFDCE8F5))
        }
    }
}

@Composable
private fun TapAndSpeakActions(
    upcomingReminderCount: Int,
    onReminders: () -> Unit,
    onHistory: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Blue.copy(alpha = 0.30f), Cyan.copy(alpha = 0.14f)),
                    ),
                    RoundedCornerShape(22.dp),
                )
                .border(1.dp, Cyan.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                .clickable(onClick = onReminders)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Alarm,
                contentDescription = null,
                tint = Cyan,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "REMINDERS",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.1.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                upcomingReminderCount.toString(),
                color = if (upcomingReminderCount > 0) Cyan else Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Row(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .background(Panel.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(22.dp))
                .clickable(onClick = onHistory)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.History,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("HISTORY", color = Muted, fontSize = 11.sp, letterSpacing = 1.1.sp)
        }
    }
}

@Composable
private fun AskAnythingField(
    value: String,
    onValueChange: (String) -> Unit,
    onMicrophone: () -> Unit,
    onSubmit: () -> Unit,
    level: Float = 0f,
    listening: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Glass surface: a dark translucent fill plus a bright inner edge.
                .shadow(22.dp, RoundedCornerShape(30.dp), ambientColor = Blue.copy(alpha = 0.55f))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF12233B).copy(alpha = 0.78f),
                            Color(0xFF0B1626).copy(alpha = 0.92f),
                        ),
                    ),
                    RoundedCornerShape(30.dp),
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.28f), Blue.copy(alpha = 0.45f)),
                    ),
                    shape = RoundedCornerShape(30.dp),
                )
                .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 13.dp),
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = Brush.verticalGradient(listOf(Cyan, ElectricBlueForUi)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                decorationBox = { innerTextField ->
                    Box {
                        if (value.isEmpty()) {
                            Text("Ask anything…", color = Color(0xFF93A7C4), fontSize = 15.sp)
                        }
                        innerTextField()
                    }
                },
            )
            if (value.isNotBlank()) {
                IconButton(
                    onClick = onSubmit,
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            Brush.linearGradient(listOf(Cyan, ElectricBlueForUi)),
                            CircleShape,
                        ),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send message",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                // Waveform voice control: no microphone icon anywhere in the interface.
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .clickable(onClick = onMicrophone),
                    contentAlignment = Alignment.Center,
                ) {
                    VoiceWaveform(level = level, active = listening)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** Five bars that breathe with the microphone level; the only voice affordance in the bar. */
@Composable
private fun VoiceWaveform(level: Float, active: Boolean) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * (Math.PI.toFloat()),
        animationSpec = infiniteRepeatable(tween(1_100, easing = androidx.compose.animation.core.LinearEasing)),
        label = "waveform-phase",
    )
    val energy = if (active) (0.35f + level * 0.65f) else 0.18f
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(5) { index ->
            val wobble = (kotlin.math.sin(phase + index * 0.9f) + 1f) / 2f
            val barHeight = (6f + wobble * 14f * (0.6f + energy)).dp
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(barHeight)
                    .background(
                        Brush.verticalGradient(listOf(Cyan, ElectricBlueForUi)),
                        RoundedCornerShape(2.dp),
                    ),
            )
        }
    }
}

private val ElectricBlueForUi = Color(0xFF1B6BFF)

@Composable
private fun WakeWordStatusLine(
    state: WakeWordUiState,
    requested: Boolean,
) {
    val label = when {
        state.mode == WakeWordMode.ERROR -> "Wake-word service stopped"
        requested && state.mode == WakeWordMode.OFF ->
            "Wake word enabled, but not running · Android or phone battery controls may have stopped it."
        requested -> "FRIDAY wake word is active · detection stays on this device."
        else -> "Background wake-word listening is off."
    }
    Text(
        label,
        color = if (state.mode == WakeWordMode.ERROR) Color(0xFFFFBE55) else Muted,
        fontSize = 9.sp,
        lineHeight = 13.sp,
        textAlign = TextAlign.Center,
    )
}

private fun homeWakeWordLabel(state: WakeWordUiState, requested: Boolean): String = when {
    state.mode == WakeWordMode.ERROR -> "WAKE-WORD SERVICE STOPPED"
    requested && state.mode == WakeWordMode.OFF -> "WAKE WORD NOT RUNNING"
    requested -> "LOCAL WAKE WORD ACTIVE"
    else -> "PERSONAL AI ASSISTANT"
}

@Composable
private fun WakeWordCard(
    state: WakeWordUiState,
    requested: Boolean,
    onToggle: (Boolean) -> Unit,
    onBatterySettings: () -> Unit,
) {
    val enabled = requested
    val running = state.mode != WakeWordMode.OFF && state.mode != WakeWordMode.ERROR
    val description = when (state.mode) {
        WakeWordMode.OFF -> if (requested) {
            "Enabled, but not running. Android or device battery controls may have stopped the service."
        } else {
            "Off. Enable only when you want FRIDAY to listen in the background."
        }
        WakeWordMode.STARTING -> "Starting the offline FRIDAY detector…"
        WakeWordMode.WAITING_FOR_WAKE_WORD -> "Waiting locally for the wake word FRIDAY."
        WakeWordMode.COMMAND_LISTENING -> "FRIDAY activated. Listening for your command."
        WakeWordMode.PROCESSING -> state.message ?: "Processing the command."
        WakeWordMode.SPEAKING -> "FRIDAY is responding, then it will wait for FRIDAY again."
        WakeWordMode.ERROR -> state.message ?: "Background listening stopped."
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel.copy(alpha = 0.84f), RoundedCornerShape(20.dp))
            .border(1.dp, if (enabled) Blue.copy(alpha = 0.38f) else Color.White.copy(alpha = 0.07f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "BACKGROUND WAKE WORD",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.3.sp,
                )
                Text(description, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = enabled, onCheckedChange = onToggle)
        }
        Text(
            state.message
                ?: "Screen-off listening holds a partial CPU wake lock and may use more battery. Android or iQOO battery controls can stop it. Locked-screen actions wait for your unlock.",
            color = if (state.mode == WakeWordMode.ERROR) Color(0xFFFFBE55) else Muted,
            fontSize = 10.sp,
            lineHeight = 15.sp,
        )
        if (enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onBatterySettings, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text("BATTERY SETTINGS", color = Cyan, fontSize = 9.sp, letterSpacing = 1.sp)
                }
                if (!running) {
                    TextButton(onClick = { onToggle(true) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text("RESTART LISTENING", color = Cyan, fontSize = 9.sp, letterSpacing = 1.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    appVersion: String,
    wakeWordState: WakeWordUiState,
    wakeWordRequested: Boolean,
    webSearchEnabled: Boolean,
    speechRate: Float,
    voiceCheckEnabled: Boolean,
    voiceProfileExists: Boolean,
    voiceEnrolment: VoiceEnrolment,
    sensitivity: WakeWordSensitivity,
    voiceThreshold: Float = com.jarvis.assistant.voice.SpeakerVerifier.ACCEPT_DISTANCE,
    onVoiceThresholdChange: (Float) -> Unit = {},
    onBack: () -> Unit,
    onWakeWordToggle: (Boolean) -> Unit,
    onBatterySettings: () -> Unit,
    onSearchToggle: (Boolean) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
    onSensitivityChange: (WakeWordSensitivity) -> Unit,
    onVoiceCheckToggle: (Boolean) -> Unit,
    onStartVoiceEnrolment: () -> Unit,
    onCancelVoiceEnrolment: () -> Unit,
    onForgetVoiceProfile: () -> Unit,
    onCheckUpdates: () -> Unit,
    floatingShortcut: FloatingShortcutSettings,
    reminderSound: ReminderSoundSettings,
    voiceTest: VoiceTestSettings,
    onEnableFloatingShortcut: () -> Unit,
    onDisableFloatingShortcut: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRestartFloatingShortcut: () -> Unit,
    onStopFloatingShortcut: () -> Unit,
    onPickSystemRingtone: () -> Unit,
    onPickSoundFile: () -> Unit,
    onPreviewReminderSound: () -> Unit,
    onResetReminderSound: () -> Unit,
    onStartVoiceTest: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF050812), Navy, Color(0xFF101427)),
                ),
            )
            .verticalScroll(rememberScrollState())
            .padding(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 22.dp,
            )
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("‹  BACK", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("SETTINGS", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Personalize FRIDAY on this device", color = Muted, fontSize = 11.sp)
            }
        }

        SectionCard(title = "VOICE ASSISTANT") {
            WakeWordCard(
                state = wakeWordState,
                requested = wakeWordRequested,
                onToggle = onWakeWordToggle,
                onBatterySettings = onBatterySettings,
            )
            // Sensitivity is a bounded engine setting, not accent support: it only trades missed
            // detections against false activations within the packaged model's limits.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WakeWordSensitivity.entries.forEach { option ->
                    val selected = sensitivity == option
                    TextButton(
                        onClick = { onSensitivityChange(option) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .background(
                                if (selected) Blue.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.04f),
                                RoundedCornerShape(14.dp),
                            ),
                    ) {
                        Text(
                            option.label,
                            color = if (selected) Color.White else Muted,
                            fontSize = 9.sp,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }
            }
            Text(
                sensitivity.description +
                    " This changes only how eagerly the packaged model triggers; it does not add " +
                    "accent support.",
                color = Muted,
                fontSize = 10.sp,
                lineHeight = 15.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = Cyan, modifier = Modifier.size(18.dp))
                Text("Speech speed", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(String.format(Locale.US, "%.1f×", speechRate), color = Cyan, fontSize = 12.sp)
            }
            Slider(
                value = speechRate,
                onValueChange = onSpeechRateChange,
                valueRange = 0.75f..1.35f,
                steps = 5,
            )
            Text(
                "Speech uses the voice installed in Android Text-to-Speech settings.",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }

        SectionCard(title = "VOICE OWNER CHECK") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Only respond to my voice", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (voiceCheckEnabled) {
                            "On. Alarm, reminder, call and message requests from the wake word and the shortcut require the enrolled voice."
                        } else {
                            "Off. FRIDAY answers anyone who says its wake word."
                        },
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
                Switch(
                    checked = voiceCheckEnabled,
                    onCheckedChange = onVoiceCheckToggle,
                    enabled = voiceProfileExists || !voiceCheckEnabled,
                )
            }
            Text(
                "This is a local voice fingerprint, not a speaker-recognition model. It can tell " +
                    "clearly different voices apart, but it cannot stop an imitation or a recording " +
                    "of you, and it never unlocks the phone. Nothing about your voice leaves this " +
                    "device; only a small numeric profile is stored.",
                color = Color(0xFFB4C3D7),
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
            // Confidence threshold: lower = stricter (fewer false accepts, more false rejects).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Match strictness", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(
                    String.format(Locale.US, "%.2f", voiceThreshold),
                    color = Cyan,
                    fontSize = 11.sp,
                )
            }
            Slider(
                value = voiceThreshold,
                onValueChange = onVoiceThresholdChange,
                valueRange = com.jarvis.assistant.voice.SpeakerVerifier.MIN_THRESHOLD..
                    com.jarvis.assistant.voice.SpeakerVerifier.MAX_THRESHOLD,
                steps = 18,
                enabled = voiceProfileExists,
            )
            Text(
                "Lower values are stricter: an unclear match is rejected rather than accepted.",
                color = Muted,
                fontSize = 10.sp,
                lineHeight = 15.sp,
            )
            VoiceEnrolmentSection(
                settings = voiceEnrolment,
                profileExists = voiceProfileExists,
                onStart = onStartVoiceEnrolment,
                onCancel = onCancelVoiceEnrolment,
                onForget = onForgetVoiceProfile,
            )
            if (!voiceProfileExists) {
                Text(
                    "No voice profile has been enrolled yet, so this check is unavailable. " +
                        "Manual access (unlocking your phone and using FRIDAY directly) always works.",
                    color = Color(0xFFFFBE55),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }

        SectionCard(title = "FLOATING FRIDAY SHORTCUT") {
            FloatingShortcutSection(
                settings = floatingShortcut,
                wakeWordRequested = wakeWordRequested,
                onEnable = onEnableFloatingShortcut,
                onDisable = onDisableFloatingShortcut,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onRestartService = onRestartFloatingShortcut,
                onStopService = onStopFloatingShortcut,
            )
        }

        SectionCard(title = "REMINDER SOUND") {
            ReminderSoundSection(
                settings = reminderSound,
                onPickSystem = onPickSystemRingtone,
                onPickFile = onPickSoundFile,
                onPreview = onPreviewReminderSound,
                onReset = onResetReminderSound,
            )
        }

        SectionCard(title = "VOICE TEST") {
            VoiceTestSection(voiceTest, onStartVoiceTest)
        }

        SectionCard(title = "INTERNET SEARCH") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Search the public web", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (webSearchEnabled) "Enabled for general questions and explicit web searches."
                        else "Disabled. Local device commands continue to work.",
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
                Switch(checked = webSearchEnabled, onCheckedChange = onSearchToggle)
            }
            Text(
                "FRIDAY sends only the recognized search-query text to DuckDuckGo over HTTPS. It does not send microphone recordings or conversation history to the search service. Search snippets may be limited or temporarily unavailable.",
                color = Color(0xFFB4C3D7),
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
        }

        SectionCard(title = "PRIVACY") {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Cyan, modifier = Modifier.size(18.dp))
                Text(
                    "Conversation history stays in the local FRIDAY database. Local commands run on the device. When web search is enabled, only a question that needs web information is sent to DuckDuckGo; search is free and does not require an API key.",
                    color = Color(0xFFB4C3D7),
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                )
            }
        }

        SectionCard(title = "APP UPDATES") {
            Text("FRIDAY $appVersion", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Update checks use the official public FRIDAY GitHub Releases. Android may defer background checks; installing an update always requires your approval.",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
            Button(
                onClick = onCheckUpdates,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF12364A),
                    contentColor = Cyan,
                ),
            ) {
                Text("CHECK FOR UPDATES", fontSize = 11.sp, letterSpacing = 1.sp)
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel.copy(alpha = 0.9f), RoundedCornerShape(20.dp))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
        content()
    }
}

/**
 * Floating FRIDAY Shortcut.
 *
 * Every control states what it will do and what Android requires, because the overlay
 * permission is the one thing users most often expect an app to be able to grant for itself.
 * It cannot: only the user, in Android Settings, can.
 */
@Composable
private fun FloatingShortcutSection(
    settings: FloatingShortcutSettings,
    wakeWordRequested: Boolean,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRestartService: () -> Unit,
    onStopService: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ShySettingRow(
            title = "Show the FRIDAY symbol over other apps",
            subtitle = if (settings.enabled) {
                "On. A small blue orb sits above other apps — pink while FRIDAY is listening. Tap it to speak; drag it anywhere."
            } else {
                "Off. Turn this on to keep one small FRIDAY orb available on screen."
            },
            checked = settings.enabled,
            onCheckedChange = { wanted -> if (wanted) onEnable() else onDisable() },
        )

        StatusLine(
            "Overlay permission",
            when {
                settings.overlayGranted -> "Granted"
                else -> "Not granted"
            },
            ok = settings.overlayGranted,
        )
        StatusLine(
            "Notifications",
            if (settings.notificationsGranted) "Allowed" else "Blocked (the shortcut cannot stay alive)",
            ok = settings.notificationsGranted,
        )
        StatusLine("Shortcut service", settings.serviceStatus, ok = settings.serviceRunning)
        StatusLine(
            "Background wake word",
            if (wakeWordRequested) "Armed (pauses while the shortcut listens)" else "Off",
            ok = wakeWordRequested,
        )

        if (!settings.overlayGranted) {
            Text(
                "Why FRIDAY needs this: Android only lets an app draw above other apps with the " +
                    "\u201CDisplay over other apps\u201D permission, and only you can grant it in " +
                    "Android Settings. FRIDAY asks for it just for this shortcut and uses it for " +
                    "nothing else.",
                color = Color(0xFFB4C3D7),
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onOpenOverlaySettings,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF12364A),
                    contentColor = Cyan,
                ),
            ) {
                Text(
                    if (settings.overlayGranted) "OVERLAY SETTINGS" else "OPEN OVERLAY SETTINGS",
                    fontSize = 9.sp,
                    letterSpacing = 0.5.sp,
                )
            }
            Button(
                onClick = if (settings.serviceRunning) onRestartService else onEnable,
                modifier = Modifier.weight(1f),
                enabled = settings.overlayGranted && settings.enabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF12364A),
                    contentColor = Cyan,
                ),
            ) {
                Text(if (settings.serviceRunning) "RESTART" else "START", fontSize = 9.sp, letterSpacing = 0.5.sp)
            }
            Button(
                onClick = onStopService,
                modifier = Modifier.weight(1f),
                enabled = settings.serviceRunning,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A1620),
                    contentColor = Color(0xFFFFB4B4),
                ),
            ) {
                Text("STOP", fontSize = 9.sp, letterSpacing = 0.5.sp)
            }
        }

        if (settings.aggressiveBatteryManager) {
            Text(
                "This phone (vivo/iQOO) stops background services aggressively. If the symbol " +
                    "disappears after a while, allow FRIDAY to run in the background in the " +
                    "phone's Battery settings, and lock FRIDAY in the recent-apps view.",
                color = Color(0xFFFFBE55),
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }

        Text("WHERE ANDROID ALLOWS THE OVERLAY", color = Muted, fontSize = 9.sp, letterSpacing = 1.2.sp)
        OverlayLimitations.points.forEach { point ->
            Text("• $point", color = Color(0xFFB4C3D7), fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

/** Reminder sound: current choice, a preview, and the two sources FRIDAY supports. */
@Composable
private fun ReminderSoundSection(
    settings: ReminderSoundSettings,
    onPickSystem: () -> Unit,
    onPickFile: () -> Unit,
    onPreview: () -> Unit,
    onReset: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Current sound", color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
        Text(settings.currentName, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (settings.kind != "default") {
            Text(
                if (settings.kind == "file") "A copy stored in FRIDAY's private storage."
                else "A ringtone from this phone.",
                color = Muted,
                fontSize = 10.sp,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickSystem,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF12364A),
                    contentColor = Cyan,
                ),
            ) {
                Text("PHONE RINGTONE", fontSize = 9.sp, letterSpacing = 0.6.sp)
            }
            Button(
                onClick = onPickFile,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF12364A),
                    contentColor = Cyan,
                ),
            ) {
                Text("AUDIO FILE", fontSize = 9.sp, letterSpacing = 0.6.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onPreview) {
                Text(if (settings.previewing) "STOP PREVIEW" else "PREVIEW", color = Cyan, fontSize = 10.sp)
            }
            TextButton(onClick = onReset) {
                Text("USE DEFAULT", color = Muted, fontSize = 10.sp)
            }
        }

        settings.message?.let { message ->
            Text(message, color = Color(0xFFFFD79A), fontSize = 11.sp, lineHeight = 16.sp)
        }

        Text(
            "FRIDAY does not download ringtones by itself. To use a sound from the internet, " +
                "save it in a browser first (respecting its licence), then choose \u201CAudio " +
                "file\u201D and select it. FRIDAY checks that the file is audio, copies it into " +
                "its private storage, and never uploads it.",
            color = Color(0xFFB4C3D7),
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

/**
 * Explicit owner voice enrolment.
 *
 * The user presses ENROL, speaks three samples, and is told exactly what happened. Re-enrolling
 * replaces the template; FORGET removes it and turns the owner check off.
 */
@Composable
private fun VoiceEnrolmentSection(
    settings: VoiceEnrolment,
    profileExists: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onForget: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (profileExists) "Your voice is enrolled on this device." else "Enrol your voice to use the owner check.",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        if (settings.running) {
            Text(settings.prompt, color = Color(0xFFE9D7FF), fontSize = 12.sp, lineHeight = 17.sp)
            StatusLine(
                "Progress",
                "${settings.samplesCaptured} of ${settings.totalSamples} samples",
                ok = true,
            )
        } else if (settings.status != null) {
            Text(
                settings.status,
                color = if (settings.failed) Color(0xFFFFBE55) else Color(0xFFB7F3D0),
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = if (settings.running) onCancel else onStart,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (settings.running) Color(0xFF2A1620) else Color(0xFF12364A),
                    contentColor = if (settings.running) Color(0xFFFFB4B4) else Cyan,
                ),
            ) {
                Text(
                    if (settings.running) "STOP" else if (profileExists) "ENROL AGAIN" else "ENROL VOICE",
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp,
                )
            }
            if (profileExists) {
                Button(
                    onClick = onForget,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2A1620),
                        contentColor = Color(0xFFFFB4B4),
                    ),
                ) {
                    Text("REMOVE PROFILE", fontSize = 10.sp, letterSpacing = 0.8.sp)
                }
            }
        }
        Text(
            "Three recordings are analysed on this device and only a small numeric profile is kept. " +
                "Wake-word volume, distance and background noise change the result, so enrol in the " +
                "room where you usually use FRIDAY.",
            color = Color(0xFFB4C3D7),
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

/** The on-device wake-word recording test. */
@Composable
private fun VoiceTestSection(settings: VoiceTestSettings, onStart: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(settings.prompt, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(
            "FRIDAY records a few short samples on this device, runs the same offline wake-word " +
                "engine it uses in the background, and tells you which pronunciation it matched. " +
                "The recordings are analysed in memory and are not saved or uploaded.",
            color = Color(0xFFB4C3D7),
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        if (settings.running) {
            StatusLine(
                "Recording",
                "${settings.samplesCaptured} of ${settings.totalSamples} samples",
                ok = true,
            )
        }
        settings.results.forEach { result ->
            StatusLine(
                "Sample ${result.sample}",
                if (result.detected) {
                    "Recognised as ${result.variant ?: "FRIDAY"}" +
                        (result.latencySeconds?.let { String.format(Locale.US, " (%.2f s)", it) } ?: "")
                } else if (result.microphoneFailed) {
                    "No microphone audio"
                } else {
                    "Not recognised"
                },
                ok = result.detected,
            )
        }
        Button(
            onClick = onStart,
            enabled = !settings.running,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF12364A),
                contentColor = Cyan,
            ),
        ) {
            Text(if (settings.running) "LISTENING…" else "RUN VOICE TEST", fontSize = 11.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun ShySettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatusLine(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(if (ok) Cyan else Color(0xFFFF8A80), CircleShape),
        )
        Spacer(Modifier.width(8.dp))
        Text(label, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(value, color = if (ok) Color(0xFFD7E5F4) else Color(0xFFFFC9C4), fontSize = 11.sp)
    }
}
