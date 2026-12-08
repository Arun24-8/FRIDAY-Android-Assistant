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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
    val active = status != AssistantStatus.READY
    val transition = rememberInfiniteTransition(label = "mic-pulse")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 1.14f else 1.035f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (active) 680 else 2_000),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "mic-scale",
    )

    Box(
        modifier = Modifier
            .size(176.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(168.dp)
                .scale(pulse)
                .border(1.dp, Cyan.copy(alpha = if (active) 0.45f else 0.16f), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(142.dp)
                .border(1.dp, Blue.copy(alpha = 0.45f), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(116.dp)
                .shadow(28.dp, CircleShape, ambientColor = Cyan.copy(alpha = 0.48f))
                .background(Color(0xFF081322), CircleShape)
                .border(1.5.dp, Cyan.copy(alpha = 0.72f), CircleShape)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(com.jarvis.assistant.R.drawable.friday_launcher_foreground),
                contentDescription = "FRIDAY assistant",
                modifier = Modifier.size(112.dp),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = 3.dp)
                .size(42.dp)
                .shadow(12.dp, CircleShape, ambientColor = Cyan.copy(alpha = 0.4f))
                .background(
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(Cyan, Blue, Color(0xFF7657E8)),
                    ),
                    shape = CircleShape,
                )
                .border(2.dp, Color(0xFF080D18), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when (status) {
                AssistantStatus.PROCESSING -> androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Navy,
                    strokeWidth = 2.dp,
                )
                AssistantStatus.LISTENING -> Icon(
                    Icons.Default.Stop,
                    contentDescription = "Stop listening",
                    tint = Navy,
                    modifier = Modifier.size(20.dp),
                )
                AssistantStatus.SPEAKING -> Icon(
                    Icons.Default.Stop,
                    contentDescription = "Stop speaking",
                    tint = Navy,
                    modifier = Modifier.size(20.dp),
                )
                AssistantStatus.READY -> Icon(
                    Icons.Default.Mic,
                    contentDescription = "Start speaking",
                    tint = Navy,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
