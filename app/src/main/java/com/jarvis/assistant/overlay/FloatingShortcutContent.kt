package com.jarvis.assistant.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.voice.ShortcutMode
import com.jarvis.assistant.voice.ShortcutRuntime

/**
 * Bubble contents. The service's `View.setOnTouchListener` handles dragging and tapping so a
 * drag is never mistaken for an activation; this composable only renders the current state.
 *
 * The caption ("Listening…", "Working…") is shown *below* the bubble rather than inside it, so
 * the symbol itself stays exactly [FloatingShortcutService]'s small touch target.
 */
@Composable
fun FloatingShortcutContent(
    onClick: () -> Unit,
    onDrag: (Int, Int) -> Unit,
    onDragEnd: (Int, Int) -> Unit,
) {
    val state by ShortcutRuntime.state.collectAsState()
    val visual = when (state.mode) {
        ShortcutMode.HIDDEN, ShortcutMode.IDLE -> ShortcutState.Idle
        ShortcutMode.LISTENING -> ShortcutState.Listening
        ShortcutMode.PROCESSING -> ShortcutState.Processing
        ShortcutMode.SPEAKING -> ShortcutState.Speaking
    }
    Box(modifier = Modifier.fillMaxSize()) {
        FloatingFridaySymbol(
            state = visual,
            level = state.level,
            modifier = Modifier
                .fillMaxSize()
                // The accessibility action; the real tap handling lives in the View layer so
                // movement can be measured, but this keeps TalkBack and performClick working.
                .pointerInput(Unit) { detectTapGestures(onTap = { onClick() }) },
        )
        val caption = state.caption
        AnimatedVisibility(
            visible = caption != null && state.mode != ShortcutMode.IDLE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 0.dp),
        ) {
            if (caption != null) {
                Column(
                    modifier = Modifier
                        .background(Color(0xE6081322), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        caption,
                        color = Color(0xFFE9D7FF),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
