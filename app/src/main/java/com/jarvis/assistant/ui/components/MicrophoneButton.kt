package com.jarvis.assistant.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.ui.theme.Blue
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Navy
import com.jarvis.assistant.ui.viewmodel.AssistantStatus

@Composable
fun MicrophoneButton(
    status: AssistantStatus,
    onClick: () -> Unit,
) {
    val active = status == AssistantStatus.LISTENING
    val transition = rememberInfiniteTransition(label = "mic-pulse")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 1.12f else 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (active) 650 else 1_800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "mic-scale",
    )

    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(160.dp)
                .scale(pulse)
                .border(1.dp, Cyan.copy(alpha = if (active) 0.32f else 0.12f), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(132.dp)
                .border(1.dp, Blue.copy(alpha = 0.32f), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(106.dp)
                .shadow(26.dp, CircleShape, ambientColor = Cyan.copy(alpha = 0.45f))
                .background(
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(if (active) Color(0xFF087D99) else Color(0xFF153D61), Navy),
                    ),
                    shape = CircleShape,
                )
                .border(1.5.dp, Cyan.copy(alpha = 0.8f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (status == AssistantStatus.PROCESSING) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    color = Cyan,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = if (active) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = if (active) "Stop listening" else "Start speaking",
                    tint = Cyan,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
    }
}
