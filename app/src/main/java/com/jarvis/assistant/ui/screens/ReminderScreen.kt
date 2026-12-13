package com.jarvis.assistant.ui.screens

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.data.local.ReminderEntity
import com.jarvis.assistant.data.local.ReminderStatus
import com.jarvis.assistant.reminder.ReminderManager
import com.jarvis.assistant.ui.theme.Blue
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Panel
import java.util.Calendar

/** Which subset of reminders a tab shows. */
enum class ReminderFilter(val label: String) {
    UPCOMING("UPCOMING"),
    COMPLETED("COMPLETED"),
    CANCELLED("CANCELLED"),
}

/**
 * Reminder management. Opened from the Tap & Speak Reminders button; the home screen keeps
 * no reminder list of its own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderScreen(
    reminders: List<ReminderEntity>,
    exactAlarmsAllowed: Boolean,
    notificationsAllowed: Boolean,
    onBack: () -> Unit,
    onAdd: (title: String, scheduledAt: Long) -> Unit,
    onEdit: (reminderId: Long, title: String, scheduledAt: Long) -> Unit,
    onCancel: (ReminderEntity) -> Unit,
    onComplete: (ReminderEntity) -> Unit,
    onDelete: (ReminderEntity) -> Unit,
    onRefresh: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    reminderSoundName: String = "Device default alarm",
    onPickReminderSound: () -> Unit = {},
) {
    var filter by remember { mutableStateOf(ReminderFilter.UPCOMING) }
    var editor by remember { mutableStateOf<ReminderEditorState?>(null) }
    var pendingDelete by remember { mutableStateOf<ReminderEntity?>(null) }

    BackHandler { onBack() }

    val visible = remember(reminders, filter) {
        reminders.filter { reminder ->
            when (filter) {
                ReminderFilter.UPCOMING -> reminder.status == ReminderStatus.PENDING
                ReminderFilter.COMPLETED -> reminder.status == ReminderStatus.COMPLETED
                ReminderFilter.CANCELLED -> reminder.status == ReminderStatus.CANCELLED
            }
        }
    }
    val counts = remember(reminders) {
        val upcoming = reminders.count { it.status == ReminderStatus.PENDING }
        "$upcoming upcoming"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF02040A), Color(0xFF07111F), Color(0xFF030712))),
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color(0xFFDCE8F5))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "REMINDERS",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                    )
                    Text(counts, color = Muted, fontSize = 10.sp)
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh reminders", tint = Color(0xFFDCE8F5))
                }
                IconButton(
                    onClick = { editor = ReminderEditorState(null, "", defaultTime()) },
                    modifier = Modifier
                        .size(38.dp)
                        .background(Brush.linearGradient(listOf(Cyan, Blue)), CircleShape),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add reminder", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }

            if (!notificationsAllowed) {
                WarningCard(
                    icon = Icons.Default.NotificationsOff,
                    text = "Notifications are off for FRIDAY. Reminders cannot alert you until notifications are allowed.",
                    actionLabel = "ALLOW",
                    onAction = onOpenNotificationSettings,
                )
            }

            // Reminder sound is reachable from here as well as from Settings, so a user who
            // manages reminders never has to hunt for the sound option.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .background(Panel.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .clickable(onClick = onPickReminderSound)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Reminder sound", color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Text(
                    reminderSoundName,
                    color = Cyan.copy(alpha = 0.9f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
            if (!exactAlarmsAllowed) {
                WarningCard(
                    icon = Icons.Default.Alarm,
                    text = "Exact alarms are not allowed, so reminders may ring late. Allow alarms & reminders in Android settings.",
                    actionLabel = "SETTINGS",
                    onAction = onOpenExactAlarmSettings,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReminderFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter == option,
                        onClick = { filter = option },
                        label = { Text(option.label, fontSize = 10.sp, letterSpacing = 0.8.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Blue.copy(alpha = 0.35f),
                            selectedLabelColor = Color.White,
                            labelColor = Muted,
                            containerColor = Panel.copy(alpha = 0.6f),
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = filter == option,
                            borderColor = Color.White.copy(alpha = 0.08f),
                            selectedBorderColor = Cyan.copy(alpha = 0.5f),
                        ),
                    )
                }
            }

            if (visible.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        when (filter) {
                            ReminderFilter.UPCOMING ->
                                "No upcoming reminders.\nAsk FRIDAY, or tap + to add one."
                            ReminderFilter.COMPLETED -> "No completed reminders yet."
                            ReminderFilter.CANCELLED -> "No cancelled reminders."
                        },
                        color = Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visible, key = { it.id }) { reminder ->
                        ReminderRow(
                            reminder = reminder,
                            onEdit = {
                                editor = ReminderEditorState(reminder, reminder.title, reminder.scheduledAt)
                            },
                            onComplete = { onComplete(reminder) },
                            onCancel = { onCancel(reminder) },
                            onDelete = { pendingDelete = reminder },
                        )
                    }
                }
            }
        }
    }

    editor?.let { state ->
        ReminderEditorDialog(
            state = state,
            onDismiss = { editor = null },
            onConfirm = { title, scheduledAt ->
                editor = null
                val existing = state.existing
                if (existing == null) onAdd(title, scheduledAt)
                else onEdit(existing.id, title, scheduledAt)
            },
        )
    }

    pendingDelete?.let { reminder ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete reminder?", color = Color.White) },
            text = {
                Text(
                    "\"${reminder.title}\" will be removed permanently. To keep it in history, use Cancel instead.",
                    color = Muted,
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(reminder)
                }) { Text("DELETE", color = Color(0xFFFF8A80)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("CANCEL", color = Muted) }
            },
            containerColor = Panel,
        )
    }
}

private data class ReminderEditorState(
    val existing: ReminderEntity?,
    val initialTitle: String,
    val initialMillis: Long,
)

@Composable
private fun WarningCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .background(Color(0xFF2A1D0B), RoundedCornerShape(14.dp))
            .border(1.dp, Color(0xFFFFBE55).copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color(0xFFFFBE55), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color(0xFFFFD79A), fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction) {
            Text(actionLabel, color = Color(0xFFFFBE55), fontSize = 10.sp, letterSpacing = 0.8.sp)
        }
    }
}

@Composable
private fun ReminderRow(
    reminder: ReminderEntity,
    onEdit: () -> Unit,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val pending = reminder.status == ReminderStatus.PENDING
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(Panel.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
            .border(
                1.dp,
                if (pending) Blue.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.05f),
                RoundedCornerShape(14.dp),
            )
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                reminder.title,
                color = if (pending) Color(0xFFEAF4FF) else Muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ReminderManager.displayTime(reminder.scheduledAt),
                    color = Cyan.copy(alpha = if (pending) 0.9f else 0.45f),
                    fontSize = 10.sp,
                )
                if (!pending) {
                    Text(" · ${reminderStatusLabel(reminder.status)}", color = Muted, fontSize = 10.sp)
                }
            }
        }
        if (pending) {
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = "Edit ${reminder.title}", tint = Color(0xFFDCE8F5), modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onComplete) {
                Icon(Icons.Default.Check, contentDescription = "Mark ${reminder.title} completed", tint = Cyan, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onCancel) {
                Icon(Icons.Default.NotificationsOff, contentDescription = "Cancel ${reminder.title}", tint = Color(0xFFFFBE55), modifier = Modifier.size(19.dp))
            }
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Delete ${reminder.title}", tint = Color(0xFFFF8A80).copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
        }
    }
}

private fun reminderStatusLabel(status: String): String =
    com.jarvis.assistant.reminder.ReminderAlertService.statusLabel(status)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderEditorDialog(
    state: ReminderEditorState,
    onDismiss: () -> Unit,
    onConfirm: (title: String, scheduledAt: Long) -> Unit,
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(state.initialTitle) }
    var millis by remember { mutableStateOf(state.initialMillis) }
    val is24Hour = remember { DateFormat.is24HourFormat(context) }

    fun pickDate() {
        val current = Calendar.getInstance().apply { timeInMillis = millis }
        android.app.DatePickerDialog(
            context,
            { _, year, month, day ->
                val updated = Calendar.getInstance().apply {
                    timeInMillis = millis
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, day)
                }
                millis = updated.timeInMillis
            },
            current.get(Calendar.YEAR),
            current.get(Calendar.MONTH),
            current.get(Calendar.DAY_OF_MONTH),
        ).show()
    }

    fun pickTime() {
        val current = Calendar.getInstance().apply { timeInMillis = millis }
        TimePickerDialog(
            context,
            { _, hour, minute ->
                val updated = Calendar.getInstance().apply {
                    timeInMillis = millis
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                }
                millis = updated.timeInMillis
            },
            current.get(Calendar.HOUR_OF_DAY),
            current.get(Calendar.MINUTE),
            is24Hour,
        ).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (state.existing == null) "NEW REMINDER" else "EDIT REMINDER",
                color = Cyan,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(120) },
                    label = { Text("What should FRIDAY remind you about?", fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Cyan,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                        focusedLabelColor = Cyan,
                        unfocusedLabelColor = Muted,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = ::pickDate) {
                        Text(DateFormat.getDateFormat(context).format(millis), color = Cyan, fontSize = 12.sp)
                    }
                    TextButton(onClick = ::pickTime) {
                        Text(DateFormat.getTimeFormat(context).format(millis), color = Cyan, fontSize = 12.sp)
                    }
                }
                Text(
                    "Saved on this device and alerts you even when FRIDAY is closed.",
                    color = Muted,
                    fontSize = 10.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title.trim(), millis) },
                enabled = title.isNotBlank() && millis > System.currentTimeMillis(),
            ) {
                Text(if (state.existing == null) "ADD" else "SAVE", color = Cyan)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = Muted) } },
        containerColor = Panel,
    )
}

/** Next round hour, a sensible default for a new reminder. */
private fun defaultTime(): Long {
    val calendar = Calendar.getInstance()
    calendar.add(Calendar.HOUR_OF_DAY, 1)
    calendar.set(Calendar.MINUTE, 0)
    calendar.set(Calendar.SECOND, 0)
    calendar.set(Calendar.MILLISECOND, 0)
    return calendar.timeInMillis
}

/** Opens the system page that lets FRIDAY schedule exact alarms (Android 12+). */
fun exactAlarmSettingsIntent(packageName: String): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
}
