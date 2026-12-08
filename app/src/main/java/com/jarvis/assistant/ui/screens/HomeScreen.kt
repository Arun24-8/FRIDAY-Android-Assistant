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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddComment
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
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.model.RecentConversation
import com.jarvis.assistant.ui.theme.Blue
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Navy
import com.jarvis.assistant.ui.theme.Panel
import com.jarvis.assistant.ui.viewmodel.AssistantStatus
import com.jarvis.assistant.ui.viewmodel.JarvisViewModel
import com.jarvis.assistant.voice.WakeWordMode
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
    val wakeWordState by viewModel.wakeWordState.collectAsState()
    val wakeWordRequested by viewModel.wakeWordRequested.collectAsState()
    val webSearchEnabled by viewModel.webSearchEnabled.collectAsState()
    val speechRate by viewModel.speechRate.collectAsState()
    var showClearConfirmation by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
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
            viewModel.addNotice("Open Android Settings → Apps → FRIDAY → Battery to allow background activity.")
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

    BackHandler(enabled = showSettings || showHistory) {
        when {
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
            onBack = { showSettings = false },
            onWakeWordToggle = ::toggleWakeWord,
            onBatterySettings = ::openBatterySettings,
            onSearchToggle = viewModel::setWebSearchEnabled,
            onSpeechRateChange = viewModel::setSpeechRate,
            onCheckUpdates = {
                showSettings = false
                onCheckUpdates()
            },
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
    } else {
        HomeDashboard(
            hasCurrentMessages = messages.isNotEmpty(),
            recentConversations = recentConversations,
            status = status,
            notice = notice,
            wakeWordState = wakeWordState,
            wakeWordRequested = wakeWordRequested,
            webSearchEnabled = webSearchEnabled,
            onSettings = { showSettings = true },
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
    notice: String?,
    wakeWordState: WakeWordUiState,
    wakeWordRequested: Boolean,
    webSearchEnabled: Boolean,
    onSettings: () -> Unit,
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
            FridayVoiceOrb(status, onMicrophone)
            Text(
                "HELLO THERE",
                color = Cyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 3.sp,
            )
            Text(
                "How can I help you today?",
                modifier = Modifier.fillMaxWidth(),
                color = Color.White,
                fontSize = 25.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Text(
                when (status) {
                    AssistantStatus.READY -> "Tap the orb or ask anything below."
                    AssistantStatus.LISTENING -> "I'm listening."
                    AssistantStatus.PROCESSING -> "FRIDAY is thinking…"
                    AssistantStatus.SPEAKING -> "FRIDAY is speaking."
                },
                color = Muted,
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
private fun FridayVoiceOrb(status: AssistantStatus, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "friday-orb")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (status == AssistantStatus.LISTENING || status == AssistantStatus.SPEAKING) 1.07f else 1.025f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (status == AssistantStatus.LISTENING) 700 else 1_800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "friday-orb-pulse",
    )

    Box(
        modifier = Modifier
            .size(214.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(205.dp)
                .scale(pulse)
                .border(1.dp, Cyan.copy(alpha = 0.24f), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(177.dp)
                .border(1.dp, Blue.copy(alpha = 0.52f), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(143.dp)
                .shadow(30.dp, CircleShape, ambientColor = Cyan.copy(alpha = 0.6f))
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFF60E8FF), Color(0xFF167CF2), Color(0xFF24144D)),
                    ),
                    CircleShape,
                )
                .border(1.dp, Color(0xFF9AF3FF).copy(alpha = 0.75f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when (status) {
                AssistantStatus.PROCESSING -> androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    color = Color.White,
                    strokeWidth = 3.dp,
                )
                AssistantStatus.LISTENING,
                AssistantStatus.SPEAKING -> Icon(
                        Icons.Default.Stop,
                        contentDescription = if (status == AssistantStatus.LISTENING) "Stop listening" else "Stop speaking",
                        tint = Color.White,
                        modifier = Modifier.size(42.dp),
                    )
                AssistantStatus.READY -> Icon(
                    Icons.Default.Mic,
                    contentDescription = "Start voice input",
                    tint = Color.White,
                    modifier = Modifier.size(46.dp),
                )
            }
        }
        if (status == AssistantStatus.SPEAKING) {
            Icon(
                Icons.Default.GraphicEq,
                contentDescription = null,
                tint = Cyan,
                modifier = Modifier.align(Alignment.BottomCenter).size(28.dp),
            )
        }
    }
}

@Composable
private fun AskAnythingField(
    value: String,
    onValueChange: (String) -> Unit,
    onMicrophone: () -> Unit,
    onSubmit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(listOf(Color(0xFF102338), Color(0xFF101A31))),
                RoundedCornerShape(32.dp),
            )
            .border(1.dp, Blue.copy(alpha = 0.55f), RoundedCornerShape(32.dp))
            .padding(start = 18.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp),
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSubmit() }),
            decorationBox = { innerTextField ->
                Box {
                    if (value.isEmpty()) {
                        Text("Ask anything…", color = Color(0xFF98A9BF), fontSize = 15.sp)
                    }
                    innerTextField()
                }
            },
        )
        IconButton(
            onClick = if (value.isBlank()) onMicrophone else onSubmit,
            modifier = Modifier
                .size(46.dp)
                .background(
                    Brush.linearGradient(listOf(Cyan, Blue, Color(0xFF7455E8))),
                    CircleShape,
                ),
        ) {
            Icon(
                if (value.isBlank()) Icons.Default.GraphicEq else Icons.AutoMirrored.Filled.Send,
                contentDescription = if (value.isBlank()) "Start voice input" else "Send message",
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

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
    onBack: () -> Unit,
    onWakeWordToggle: (Boolean) -> Unit,
    onBatterySettings: () -> Unit,
    onSearchToggle: (Boolean) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
    onCheckUpdates: () -> Unit,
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
