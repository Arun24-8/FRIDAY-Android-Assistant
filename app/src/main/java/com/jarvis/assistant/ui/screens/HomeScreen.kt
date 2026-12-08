package com.jarvis.assistant.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.ui.components.AssistantStatusBadge
import com.jarvis.assistant.ui.components.ConversationBubble
import com.jarvis.assistant.ui.components.MicrophoneButton
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Navy
import com.jarvis.assistant.ui.theme.Panel
import com.jarvis.assistant.ui.viewmodel.AssistantStatus
import com.jarvis.assistant.ui.viewmodel.JarvisViewModel
import com.jarvis.assistant.voice.WakeWordMode
import com.jarvis.assistant.voice.WakeWordUiState

private data class QuickAction(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

private val quickActions = listOf(
    QuickAction("Set Alarm", Icons.Default.NotificationsActive),
    QuickAction("Open Apps", Icons.Default.Apps),
    QuickAction("Make a Call", Icons.Default.Call),
    QuickAction("Send Message", Icons.AutoMirrored.Filled.Send),
)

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
    var showClearConfirmation by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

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
            !microphoneGranted -> viewModel.addNotice("Microphone permission is required for wake-word listening.")
            !notificationsGranted -> viewModel.addNotice("Allow notifications so Android can show the required persistent listening notification.")
            else -> viewModel.startBackgroundWakeWordListening()
        }
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Clear conversation?") },
            text = { Text("This permanently removes the saved conversation from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearConversation()
                    showClearConfirmation = false
                }) { Text("Clear", color = Cyan) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmation = false }) { Text("Cancel") }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted,
        )
    }
    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("FRIDAY SETTINGS", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Version $appVersion", color = Muted)
                    Text("Check the official GitHub release for a newer version.", color = Muted)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSettings = false
                    onCheckUpdates()
                }) { Text("CHECK FOR UPDATES", color = Cyan) }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) {
                    Text("CLOSE", color = Muted)
                }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Navy)
            .verticalScroll(rememberScrollState())
            .padding(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 18.dp,
            )
            .padding(horizontal = 22.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Header(onSettingsClick = { showSettings = true })
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                "Hello! I am FRIDAY.",
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                "How can I help you today?",
                color = Muted,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            AssistantStatusBadge(status)
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            MicrophoneButton(status) {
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
            }
            AnimatedContent(targetState = status, label = "mic-caption") { current ->
                Text(
                    text = when (current) {
                        AssistantStatus.LISTENING -> "TAP TO STOP"
                        AssistantStatus.PROCESSING -> "PROCESSING"
                        AssistantStatus.SPEAKING -> "TAP TO STOP SPEAKING"
                        AssistantStatus.READY -> "TAP TO SPEAK"
                    },
                    color = Cyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.sp,
                )
            }
            if (status == AssistantStatus.SPEAKING) {
                TextButton(onClick = viewModel::stopSpeaking) {
                    Text("Stop speaking", color = Muted, fontSize = 12.sp)
                }
            }
            notice?.let { message ->
                Text(
                    text = message,
                    modifier = Modifier.fillMaxWidth(),
                    color = Muted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }

        BackgroundWakeWordCard(
            state = wakeWordState,
            onToggle = { enabled ->
                if (!enabled) {
                    viewModel.stopBackgroundWakeWordListening()
                } else {
                    val requiredPermissions = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    val allGranted = requiredPermissions.all { permission ->
                        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
                    }
                    if (allGranted) viewModel.startBackgroundWakeWordListening()
                    else backgroundListeningPermissions.launch(requiredPermissions.toTypedArray())
                }
            },
            onBatterySettings = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.onFailure {
                    viewModel.addNotice("Open Android Settings → Apps → FRIDAY → Battery to allow background activity.")
                }
            },
        )

        SectionHeading("CONVERSATION")
        ConversationPanel(messages)

        SectionHeading("QUICK ACTIONS")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            quickActions.chunked(2).forEach { rowActions ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowActions.forEach { action ->
                        QuickActionCard(
                            action = action,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                viewModel.addNotice("${action.label} is coming soon.")
                            },
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { showClearConfirmation = true },
                enabled = messages.isNotEmpty(),
            ) { Text("Clear conversation", color = if (messages.isNotEmpty()) Muted else Muted.copy(alpha = 0.5f)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("●", color = if (status == AssistantStatus.READY) Cyan else Color(0xFFFFBE55), fontSize = 9.sp)
                Spacer(Modifier.width(6.dp))
                Text("MIC ${if (status == AssistantStatus.LISTENING) "ACTIVE" else "STANDBY"}", color = Muted, fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
        Text(
            "POWERED BY FRIDAY",
            modifier = Modifier.fillMaxWidth(),
            color = Color(0xFF4F6075),
            fontSize = 9.sp,
            textAlign = TextAlign.Center,
            letterSpacing = 2.sp,
        )
    }
}

@Composable
private fun BackgroundWakeWordCard(
    state: WakeWordUiState,
    onToggle: (Boolean) -> Unit,
    onBatterySettings: () -> Unit,
) {
    val enabled = state.mode != WakeWordMode.OFF && state.mode != WakeWordMode.ERROR
    val description = when (state.mode) {
        WakeWordMode.OFF -> "Off. Enable this only while you want FRIDAY to listen in the background."
        WakeWordMode.STARTING -> "Starting the offline FRIDAY detector…"
        WakeWordMode.WAITING_FOR_WAKE_WORD -> "Waiting for the wake word “FRIDAY”."
        WakeWordMode.COMMAND_LISTENING -> "FRIDAY activated. Listening for your command."
        WakeWordMode.PROCESSING -> "Processing the command on this device."
        WakeWordMode.SPEAKING -> "FRIDAY is responding, then it will wait for “FRIDAY” again."
        WakeWordMode.ERROR -> state.message ?: "Background listening stopped."
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel.copy(alpha = 0.8f), RoundedCornerShape(16.dp))
            .border(1.dp, Cyan.copy(alpha = if (enabled) 0.35f else 0.12f), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("BACKGROUND WAKE WORD", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                Text(description, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = enabled, onCheckedChange = onToggle)
        }
        Text(
            state.message ?: "Wake detection is offline. Command recognition uses the speech service available on this device.",
            color = if (state.mode == WakeWordMode.ERROR) Color(0xFFFFBE55) else Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        if (enabled) {
            TextButton(onClick = onBatterySettings) {
                Text("Battery settings", color = Cyan, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Header(onSettingsClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .border(1.dp, Cyan.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("F", color = Cyan, fontSize = 22.sp, fontWeight = FontWeight.Light)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("FRIDAY", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Text("PERSONAL AI ASSISTANT", color = Muted, fontSize = 8.sp, letterSpacing = 1.5.sp)
        }
        IconButton(onClick = onSettingsClick) {
            Icon(
                Icons.Default.Settings,
                contentDescription = "Settings",
                tint = Muted,
            )
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        title,
        color = Color(0xFF96A9BF),
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 2.sp,
    )
}

@Composable
private fun ConversationPanel(messages: List<ConversationMessage>) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel.copy(alpha = 0.62f), RoundedCornerShape(18.dp))
            .padding(12.dp),
    ) {
        if (messages.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().height(104.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Your conversation will appear here.\nTap the microphone to begin.",
                    color = Muted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 19.sp,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().height(220.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(messages, key = { it.id }) { message ->
                    ConversationBubble(message)
                }
            }
        }
    }
}

@Composable
private fun QuickActionCard(
    action: QuickAction,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .background(Panel, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(action.icon, contentDescription = null, tint = Cyan, modifier = Modifier.size(18.dp))
        Text(action.label, color = Color(0xFFDCE8F5), fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
