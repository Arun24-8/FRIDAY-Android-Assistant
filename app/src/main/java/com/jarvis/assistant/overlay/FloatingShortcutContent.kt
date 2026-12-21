package com.jarvis.assistant.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.voice.ShortcutMode
import com.jarvis.assistant.voice.ShortcutRuntime
import com.jarvis.assistant.voice.WakeWordMode
import com.jarvis.assistant.voice.WakeWordLevel
import com.jarvis.assistant.voice.WakeWordRuntime

/**
 * Bubble contents: the miniature orb, plus a short caption.
 *
 * The service's `View.setOnTouchListener` handles dragging and tapping so a drag is never
 * mistaken for an activation; this composable only renders the current state. The tap gesture
 * here exists solely so TalkBack / `performClick` work.
 *
 * The caption sits **above** the orb, not inside it, so the orb's glowing shell is never
 * covered by text and the symbol keeps the service's exact touch target.
 */
@Composable
fun FloatingShortcutContent(
    onClick: () -> Unit,
    onDrag: (Int, Int) -> Unit,
    onDragEnd: (Int, Int) -> Unit,
    bubbleSize: Int = 0,
) {
    val shortcut by ShortcutRuntime.state.collectAsState()
    val wakeWord by WakeWordRuntime.state.collectAsState()
    val wakeLevel by WakeWordLevel.state.collectAsState()
    // The shortcut is the same orb as the main one: it shows the shortcut's own interaction,
    // and while that is idle it mirrors a wake-word activation so the bubble turns pink the
    // moment FRIDAY is activated by either path.
    val visual = when (shortcut.mode) {
        ShortcutMode.LISTENING -> ShortcutState.Listening
        ShortcutMode.PROCESSING -> ShortcutState.Processing
        ShortcutMode.SPEAKING -> ShortcutState.Speaking
        ShortcutMode.HIDDEN, ShortcutMode.IDLE -> when (wakeWord.mode) {
            WakeWordMode.COMMAND_LISTENING -> ShortcutState.Listening
            WakeWordMode.PROCESSING -> ShortcutState.Processing
            WakeWordMode.SPEAKING -> ShortcutState.Speaking
            WakeWordMode.OFF, WakeWordMode.STARTING,
            WakeWordMode.WAITING_FOR_WAKE_WORD, WakeWordMode.ERROR -> ShortcutState.Idle
        }
    }
    val level = if (shortcut.mode == ShortcutMode.IDLE || shortcut.mode == ShortcutMode.HIDDEN) {
        // While listening through the wake word, the orb reacts to the live microphone level.
        if (visual == ShortcutState.Listening) wakeLevel else 0f
    } else {
        shortcut.level
    }
    val caption = shortcut.caption ?: wakeWord.message.takeIf {
        shortcut.mode == ShortcutMode.IDLE || shortcut.mode == ShortcutMode.HIDDEN
    }
    Box(modifier = Modifier.fillMaxSize()) {
        // Only the orb is rendered; taps are handled by the View's OnTouchListener so that a tap
        // and a drag cannot both fire for the same gesture (two consumers would activate FRIDAY
        // at the end of every drag).
        FloatingFridaySymbol(
            state = visual,
            level = level,
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(
                visible = caption != null && visual != ShortcutState.Idle,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                val captionText = caption
                if (captionText != null) {
                    Column(
                        modifier = Modifier
                            .background(Color(0xE6081322), RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            captionText,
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
}
