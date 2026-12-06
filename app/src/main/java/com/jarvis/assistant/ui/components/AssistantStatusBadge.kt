package com.jarvis.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.viewmodel.AssistantStatus

@Composable
fun AssistantStatusBadge(status: AssistantStatus) {
    val active = status != AssistantStatus.READY
    val label = when (status) {
        AssistantStatus.READY -> "READY"
        AssistantStatus.LISTENING -> "LISTENING"
        AssistantStatus.PROCESSING -> "PROCESSING"
        AssistantStatus.SPEAKING -> "SPEAKING"
    }
    Row(
        modifier = Modifier
            .background(Cyan.copy(alpha = if (active) 0.12f else 0.06f), CircleShape)
            .border(1.dp, Cyan.copy(alpha = if (active) 0.42f else 0.18f), CircleShape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("●", color = if (active) Cyan else Muted, fontSize = 9.sp)
        Text(
            label,
            color = if (active) Cyan else Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.5.sp,
        )
    }
}
