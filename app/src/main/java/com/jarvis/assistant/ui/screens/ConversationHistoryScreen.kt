package com.jarvis.assistant.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.data.local.ConversationSessionSummary
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.ui.components.ConversationBubble
import com.jarvis.assistant.ui.theme.Blue
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Navy
import com.jarvis.assistant.ui.theme.Panel
import java.text.DateFormat
import java.util.Date

@Composable
fun ConversationHistoryScreen(
    type: ConversationType,
    sessions: List<ConversationSessionSummary>,
    selectedSessionId: Long?,
    messages: List<ConversationMessage>,
    onTypeSelected: (ConversationType) -> Unit,
    onOpenSession: (Long) -> Unit,
    onBack: () -> Unit,
    onDeleteSession: (Long) -> Unit,
    onDeleteAll: () -> Unit,
) {
    var sessionToDelete by remember { mutableStateOf<Long?>(null) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    val selectedSession = selectedSessionId?.let { id -> sessions.firstOrNull { it.id == id } }

    BackHandler(enabled = true, onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040A), Navy, Color(0xFF030712))))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text(if (selectedSessionId == null) "‹  BACK" else "‹  HISTORY", color = Cyan)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    selectedSession?.let { "CONVERSATION" } ?: "HISTORY",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                )
                Text(type.label, color = Muted, fontSize = 11.sp)
            }
            if (selectedSessionId == null && sessions.isNotEmpty()) {
                TextButton(onClick = { confirmDeleteAll = true }) {
                    Text("DELETE ALL", color = Color(0xFFFF9E9E), fontSize = 10.sp)
                }
            } else if (selectedSessionId != null) {
                IconButton(onClick = { sessionToDelete = selectedSessionId }) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "Delete conversation",
                        tint = Color(0xFFFF9E9E),
                    )
                }
            }
        }

        if (selectedSessionId == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Panel, RoundedCornerShape(14.dp))
                    .border(1.dp, Blue.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .padding(4.dp),
            ) {
                ConversationType.entries.forEach { option ->
                    val selected = option == type
                    Text(
                        text = option.label.uppercase(),
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (selected) Blue.copy(alpha = 0.3f) else Color.Transparent,
                                RoundedCornerShape(11.dp),
                            )
                            .clickable { onTypeSelected(option) }
                            .padding(vertical = 12.dp),
                        color = if (selected) Cyan else Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }

            if (sessions.isEmpty()) {
                Spacer(Modifier.weight(1f))
                Text(
                    "No ${type.label} conversations yet.",
                    modifier = Modifier.fillMaxWidth(),
                    color = Muted,
                    fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.weight(1f))
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    items(sessions, key = ConversationSessionSummary::id) { session ->
                        SessionRow(
                            session = session,
                            onOpen = { onOpenSession(session.id) },
                            onDelete = { sessionToDelete = session.id },
                        )
                    }
                }
            }
        } else {
            if (messages.isEmpty()) {
                Text(
                    "No messages in this conversation.",
                    modifier = Modifier.fillMaxWidth(),
                    color = Muted,
                    fontSize = 12.sp,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(messages, key = ConversationMessage::id) { message ->
                        ConversationBubble(message)
                    }
                }
            }
        }
    }

    sessionToDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("Delete conversation?") },
            text = { Text("This permanently deletes only this saved conversation.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteSession(id)
                    sessionToDelete = null
                }) { Text("DELETE", color = Color(0xFFFF9E9E)) }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) { Text("CANCEL", color = Muted) }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted,
        )
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("Delete ${type.label} history?") },
            text = { Text("This permanently deletes all ${type.label} conversations only.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteAll()
                    confirmDeleteAll = false
                }) { Text("DELETE ALL", color = Color(0xFFFF9E9E)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) {
                    Text("CANCEL", color = Muted)
                }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted,
        )
    }
}

@Composable
private fun SessionRow(
    session: ConversationSessionSummary,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel.copy(alpha = 0.9f), RoundedCornerShape(16.dp))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, top = 13.dp, bottom = 13.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(session.createdAt)),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "${session.messageCount} messages · updated " +
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(session.lastActivity)),
                color = Muted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(42.dp)) {
            Icon(
                Icons.Default.DeleteOutline,
                contentDescription = "Delete conversation",
                tint = Color(0xFFFF9E9E),
            )
        }
    }
}
