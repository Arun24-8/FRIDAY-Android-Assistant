package com.jarvis.assistant.overlay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.ui.components.OrbMotion
import com.jarvis.assistant.ui.components.OrbTheme
import com.jarvis.assistant.ui.components.breathAt
import com.jarvis.assistant.ui.components.detailFor
import com.jarvis.assistant.ui.components.drawHolographicOrb

/**
 * What the floating shortcut is showing.
 *
 * These map one-to-one onto the main orb's [com.jarvis.assistant.ui.components.OrbState]: the
 * shortcut is the *same* orb, only smaller, so it must never have its own separate look.
 */
enum class ShortcutState { Idle, Listening, Processing, Speaking }

/** True only for the waiting state, which is the blue family. */
private fun ShortcutState.isWaiting(): Boolean = this == ShortcutState.Idle

private fun ShortcutState.theme(): OrbTheme =
    if (isWaiting()) OrbTheme.BLUE else OrbTheme.PINK

private fun ShortcutState.motion(): OrbMotion = when (this) {
    ShortcutState.Idle -> OrbMotion.IDLE
    ShortcutState.Listening -> OrbMotion.LISTENING
    ShortcutState.Processing -> OrbMotion.PROCESSING
    ShortcutState.Speaking -> OrbMotion.SPEAKING
}

/**
 * The floating FRIDAY shortcut: a miniature of the main orb.
 *
 * It calls exactly the same [drawHolographicOrb] renderer as [com.jarvis.assistant.ui.components.FridayOrb],
 * with the same palette, the same satellites and the same state motion. The only difference is
 * the diameter, and that below [detailFor]'s threshold a few sub-pixel trails are skipped.
 *
 * @param level 0..1 microphone or speech amplitude.
 * @param diameter the touch target. Small on purpose: it must not cover other apps' content.
 */
@Composable
fun FloatingFridaySymbol(
    state: ShortcutState,
    level: Float,
    diameter: Dp = 84.dp,
    modifier: Modifier = Modifier,
) {
    val clock = rememberInfiniteTransition(label = "shortcut")
    val seconds by clock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(60_000, easing = LinearEasing)),
        label = "seconds",
    )
    val theme = state.theme()
    val mix by animateFloatAsState(
        targetValue = if (theme == OrbTheme.BLUE) 0f else 1f,
        animationSpec = tween(durationMillis = 650, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "shortcut-theme-mix",
    )
    val intensity = level.coerceIn(0f, 1f)

    Box(modifier = modifier.size(diameter)) {
        Canvas(modifier = Modifier.size(diameter)) {
            val t = seconds * 60f
            drawHolographicOrb(
                theme = theme,
                motion = state.motion(),
                level = intensity,
                t = t,
                breath = breathAt(t),
                detail = detailFor(diameter.value),
                mix = mix,
            )
        }
    }
}
