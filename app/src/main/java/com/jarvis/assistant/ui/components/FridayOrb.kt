package com.jarvis.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.ui.viewmodel.AssistantStatus

/**
 * Visual state of the assistant orb.
 *
 * Two colour families, four states. The family is the answer to the only question that matters
 * at a glance - *is the microphone open?* - and the state inside a family only changes motion:
 *
 * - [IDLE] blue: waiting for "FRIDAY". Layered blue/cyan glow, orbiting motes, breathing.
 * - [LISTENING] pink: the microphone is open. Expanding ripples, motes swell with the voice.
 * - [PROCESSING] pink: FRIDAY is working. Fast plasma core plus a sweeping band.
 * - [SPEAKING] pink: a ruffled rim that follows the speech level.
 *
 * Both the main orb and the floating shortcut are drawn from the same renderer
 * ([drawHolographicOrb]); they only differ in size.
 */
enum class OrbState {
    /** Calm blue. No microphone in use. */
    IDLE,

    /** Pink, ripples and voice-reactive motes. The microphone is open. */
    LISTENING,

    /** Pink, a rotating light band sweeps the glass. FRIDAY is working. */
    PROCESSING,

    /** Pink, the rim ripples with the voice level. FRIDAY is speaking. */
    SPEAKING,
}

fun AssistantStatus.toOrbState(): OrbState = when (this) {
    AssistantStatus.READY -> OrbState.IDLE
    AssistantStatus.LISTENING -> OrbState.LISTENING
    AssistantStatus.PROCESSING -> OrbState.PROCESSING
    AssistantStatus.SPEAKING -> OrbState.SPEAKING
}

/** Maps a wake-word mode onto an orb state so background activation uses the same visuals. */
fun com.jarvis.assistant.voice.WakeWordMode.toOrbState(): OrbState = when (this) {
    com.jarvis.assistant.voice.WakeWordMode.OFF,
    com.jarvis.assistant.voice.WakeWordMode.WAITING_FOR_WAKE_WORD -> OrbState.IDLE
    com.jarvis.assistant.voice.WakeWordMode.STARTING -> OrbState.PROCESSING
    com.jarvis.assistant.voice.WakeWordMode.COMMAND_LISTENING -> OrbState.LISTENING
    com.jarvis.assistant.voice.WakeWordMode.PROCESSING -> OrbState.PROCESSING
    com.jarvis.assistant.voice.WakeWordMode.SPEAKING -> OrbState.SPEAKING
    com.jarvis.assistant.voice.WakeWordMode.ERROR -> OrbState.IDLE
}

/** Which palette a state lives in. Idle is the only blue state. */
internal fun OrbState.theme(): OrbTheme = when (this) {
    OrbState.IDLE -> OrbTheme.BLUE
    else -> OrbTheme.PINK
}

internal fun OrbState.motion(): OrbMotion = when (this) {
    OrbState.IDLE -> OrbMotion.IDLE
    OrbState.LISTENING -> OrbMotion.LISTENING
    OrbState.PROCESSING -> OrbMotion.PROCESSING
    OrbState.SPEAKING -> OrbMotion.SPEAKING
}

/** Palette kept for callers that only need a colour (status text, glow, tests). */
internal object OrbPalette {
    fun primary(state: OrbState): Color = OrbColors.primary(state.theme())
    fun accent(state: OrbState): Color = OrbColors.accent(state.theme())
}

/**
 * The FRIDAY orb.
 *
 * A holographic sphere: outer glass shell, moon crescent, layered bloom, tilted orbit rings,
 * glowing motes with trails, a lit glass body and a white-hot core. Blue while FRIDAY waits,
 * pink the moment it is activated, with a 900 ms colour cross-fade between the two
 * ([drawHolographicOrb]'s `mix`) so activation never snaps.
 *
 * Every frame is computed from one [clock], so the drawing is a pure function of time and never
 * freezes when the state changes: only the palette and the amplitude of the motion change.
 *
 * @param level 0..1, microphone or speech amplitude. Used by LISTENING and SPEAKING.
 */
@Composable
fun FridayOrb(
    state: OrbState,
    level: Float,
    modifier: Modifier = Modifier,
    diameter: Dp = 232.dp,
    onClick: (() -> Unit)? = null,
) {
    val clock = rememberInfiniteTransition(label = "friday-orb")
    val seconds by clock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(60_000, easing = LinearEasing)),
        label = "seconds",
    )
    val theme = state.theme()
    // 0 = blue waiting palette, 1 = the state's own palette. Animating it is the transition.
    val mix by animateFloatAsState(
        targetValue = if (theme == OrbTheme.BLUE) 0f else 1f,
        animationSpec = tween(durationMillis = 900, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "orb-theme-mix",
    )

    val intensity = level.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .size(diameter)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Canvas(modifier = Modifier.size(diameter)) {
            val t = seconds * 60f // seconds within the minute, so all periods stay in phase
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
