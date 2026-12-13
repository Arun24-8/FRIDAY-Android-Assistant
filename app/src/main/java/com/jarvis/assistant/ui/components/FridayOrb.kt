package com.jarvis.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.ui.viewmodel.AssistantStatus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Visual state of the assistant orb.
 *
 * Four states, each with a different *colour family*, not only a different brightness: the user
 * must be able to tell at a glance whether the microphone is open.
 */
enum class OrbState {
    /** Calm blue glass. No microphone in use. */
    IDLE,

    /** Bright violet/pink, orbiting satellites and animated rings. The microphone is open. */
    LISTENING,

    /** Bright, a rotating light band sweeps the glass. FRIDAY is working. */
    PROCESSING,

    /** Blue-pink, rings ripple with the voice level. FRIDAY is speaking. */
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

/** Palette. Idle is blue; every active state pulls in violet/pink so it cannot be mistaken. */
internal object OrbPalette {
    val CoreWhite = Color(0xFFF2FDFF)
    val Azure = Color(0xFF1E6BFF)
    val Cyan = Color(0xFF6BF0FF)
    val DeepBlue = Color(0xFF0A1B4A)
    val NearBlack = Color(0xFF02050E)

    val Violet = Color(0xFFB26BFF)
    val Pink = Color(0xFFFF5CC8)
    val HotPink = Color(0xFFFF8ADC)
    val Indigo = Color(0xFF5B2BFF)

    /** Primary glow colour for a state: this is the "is it listening?" signal. */
    fun primary(state: OrbState): Color = when (state) {
        OrbState.IDLE -> Azure
        OrbState.LISTENING -> Violet
        OrbState.PROCESSING -> Indigo
        OrbState.SPEAKING -> Pink
    }

    fun accent(state: OrbState): Color = when (state) {
        OrbState.IDLE -> Cyan
        OrbState.LISTENING -> HotPink
        OrbState.PROCESSING -> Cyan
        OrbState.SPEAKING -> Violet
    }

    /** 0 = deep navy/black, 1 = lit. Drives glow radius, alpha and rim strength. */
    fun brightness(state: OrbState, level: Float): Float = when (state) {
        OrbState.IDLE -> 0.18f
        OrbState.LISTENING -> 0.78f + level.coerceIn(0f, 1f) * 0.22f
        OrbState.PROCESSING -> 0.66f
        OrbState.SPEAKING -> 0.80f + level.coerceIn(0f, 1f) * 0.20f
    }
}

/** A deterministic orbit ring so satellites never jump between recompositions. */
private data class Satellite(
    val radius: Float,
    val size: Float,
    val speed: Float,
    val phase: Float,
    val tilt: Float,
    val opacity: Float,
)

private val satellites: List<Satellite> = buildList {
    var seed = 0x5EEDBEEFL
    fun next(): Float {
        seed = seed * 6364136223846793005L + 1442695040888963407L
        return ((seed ushr 33) % 10_000L).toFloat() / 10_000f
    }
    repeat(7) { index ->
        add(
            Satellite(
                radius = 0.78f + next() * 0.22f,
                size = 0.020f + next() * 0.030f,
                speed = (0.10f + next() * 0.22f) * if (index % 2 == 0) 1f else -1f,
                phase = next() * 2f * PI.toFloat(),
                tilt = -0.45f + next() * 0.9f,
                opacity = 0.55f + next() * 0.45f,
            ),
        )
    }
}

/**
 * The FRIDAY orb: a glass sphere with a lit interior, a rim highlight, an inner caustic and a
 * soft ground reflection.
 *
 * Every frame is computed from one [clock], so the drawing code is a pure function of time and
 * never freezes when a state changes - the animation runs continuously and only its amplitude,
 * palette and satellite/ring visibility change with [state].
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
    val breath by clock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(4_600, easing = LinearEasing),
            RepeatMode.Reverse,
        ),
        label = "breath",
    )

    val intensity = level.coerceIn(0f, 1f)
    val primary = OrbPalette.primary(state)
    val accent = OrbPalette.accent(state)
    val lit = OrbPalette.brightness(state, intensity)

    Box(
        modifier = modifier
            .size(diameter)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Canvas(modifier = Modifier.size(diameter)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f
            val body = maxRadius * (0.60f + breath * 0.012f + (if (state == OrbState.LISTENING) intensity * 0.03f else 0f))
            val t = seconds * 60f // seconds within the minute

            drawAtmosphere(center, maxRadius, primary, accent, lit, t)
            if (state == OrbState.LISTENING || state == OrbState.SPEAKING) {
                drawRipples(center, body, maxRadius, accent, primary, lit, t, state == OrbState.SPEAKING)
            }
            drawGlassBody(center, body, primary, lit)
            drawInnerLight(center, body, primary, accent, lit, t, state)
            drawRimAndHighlights(center, body, maxRadius, primary, accent, lit)
            if (state == OrbState.PROCESSING) drawSweep(center, body, maxRadius, accent, t)
            if (state == OrbState.SPEAKING) drawVoiceRim(center, body, maxRadius, accent, intensity, t)
            drawGroundReflection(center, body, maxRadius, primary, lit)
            if (state == OrbState.LISTENING || state == OrbState.SPEAKING) {
                drawSatellites(center, maxRadius, accent, primary, t, intensity)
            }
        }
    }
}

/** Wide, soft glow behind the sphere. Its radius and alpha are the main "brightness" cue. */
private fun DrawScope.drawAtmosphere(
    center: Offset,
    maxRadius: Float,
    primary: Color,
    accent: Color,
    lit: Float,
    t: Float,
) {
    val pulse = 1f + sin(t * 0.9f) * 0.02f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                primary.copy(alpha = 0.10f + lit * 0.42f),
                accent.copy(alpha = 0.04f + lit * 0.16f),
                Color.Transparent,
            ),
            center = center,
            radius = maxRadius * pulse,
        ),
        radius = maxRadius * pulse,
        center = center,
    )
    // A second, tighter bloom gives the light a physical falloff rather than one flat disc.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.05f + lit * 0.18f),
                primary.copy(alpha = 0.10f + lit * 0.10f),
                Color.Transparent,
            ),
            center = center,
            radius = maxRadius * 0.62f,
        ),
        radius = maxRadius * 0.62f,
        center = center,
    )
}

/** Expanding, fading rings: the unmistakable "the microphone is open" motion. */
private fun DrawScope.drawRipples(
    center: Offset,
    body: Float,
    maxRadius: Float,
    accent: Color,
    primary: Color,
    lit: Float,
    t: Float,
    fast: Boolean,
) {
    val period = if (fast) 1.15f else 1.7f
    repeat(3) { index ->
        val phase = ((t / period) + index / 3f) % 1f
        val radius = body * (1.02f + phase * 0.52f)
        val alpha = (1f - phase) * (0.30f + lit * 0.40f)
        val tint = if (index % 2 == 0) accent else primary
        drawCircle(
            color = tint.copy(alpha = alpha),
            radius = radius,
            center = center,
            style = Stroke(width = maxRadius * (0.006f + (1f - phase) * 0.008f)),
        )
    }
}

/** Dark glass with a lit interior edge: reads as a translucent sphere, not a flat circle. */
private fun DrawScope.drawGlassBody(
    center: Offset,
    body: Float,
    primary: Color,
    lit: Float,
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                OrbPalette.DeepBlue.copy(alpha = 0.55f),
                OrbPalette.NearBlack.copy(alpha = 0.96f),
            ),
            center = Offset(center.x - body * 0.22f, center.y - body * 0.26f),
            radius = body * 1.15f,
        ),
        radius = body,
        center = center,
    )
    // Inner edge light: the sphere is lit from within, strongest where the light enters.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                primary.copy(alpha = 0.30f + lit * 0.45f),
                Color.Transparent,
            ),
            center = Offset(center.x + body * 0.35f, center.y + body * 0.30f),
            radius = body * 0.95f,
        ),
        radius = body,
        center = center,
    )
}

/** A slowly rotating core: white heat in the middle, coloured plasma around it. */
private fun DrawScope.drawInnerLight(
    center: Offset,
    body: Float,
    primary: Color,
    accent: Color,
    lit: Float,
    t: Float,
    state: OrbState,
) {
    val coreRadius = body * (0.34f + lit * 0.10f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                OrbPalette.CoreWhite.copy(alpha = 0.55f + lit * 0.40f),
                accent.copy(alpha = 0.22f + lit * 0.28f),
                Color.Transparent,
            ),
            center = Offset(center.x - body * 0.10f, center.y - body * 0.12f),
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = Offset(center.x - body * 0.10f, center.y - body * 0.12f),
    )
    // Two counter-rotating arcs read as plasma moving inside the glass.
    val speed = if (state == OrbState.PROCESSING) 1.8f else 0.35f
    rotate(degrees = t * 24f * speed, pivot = center) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.10f + lit * 0.30f),
                    Color.White.copy(alpha = 0.35f + lit * 0.35f),
                    primary.copy(alpha = 0.12f + lit * 0.30f),
                    Color.Transparent,
                ),
                center = center,
            ),
            startAngle = 0f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(center.x - body * 0.72f, center.y - body * 0.72f),
            size = Size(body * 1.44f, body * 1.44f),
            style = Stroke(width = body * 0.16f),
        )
    }
    rotate(degrees = -t * 16f * speed + 120f, pivot = center) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    primary.copy(alpha = 0.08f + lit * 0.20f),
                    accent.copy(alpha = 0.06f + lit * 0.16f),
                    Color.Transparent,
                ),
                center = center,
            ),
            startAngle = 0f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(center.x - body * 0.90f, center.y - body * 0.90f),
            size = Size(body * 1.80f, body * 1.80f),
            style = Stroke(width = body * 0.07f),
        )
    }
}

/** Specular rim and the small bright highlight that makes the sphere read as glass. */
private fun DrawScope.drawRimAndHighlights(
    center: Offset,
    body: Float,
    maxRadius: Float,
    primary: Color,
    accent: Color,
    lit: Float,
) {
    drawCircle(
        color = accent.copy(alpha = 0.22f + lit * 0.48f),
        radius = body,
        center = center,
        style = Stroke(width = maxRadius * 0.010f),
    )
    // Fresnel edge: brighter at the top-left where the key light sits.
    drawArc(
        brush = Brush.sweepGradient(
            listOf(
                Color.White.copy(alpha = 0.10f + lit * 0.32f),
                Color.White.copy(alpha = 0.55f + lit * 0.42f),
                primary.copy(alpha = 0.05f),
                Color.Transparent,
                Color.White.copy(alpha = 0.18f),
            ),
            center = center,
        ),
        startAngle = 150f,
        sweepAngle = 150f,
        useCenter = false,
        topLeft = Offset(center.x - body, center.y - body),
        size = Size(body * 2f, body * 2f),
        style = Stroke(width = maxRadius * 0.016f),
    )
    // Soft specular spot.
    drawOval(
        brush = Brush.radialGradient(
            listOf(
                Color.White.copy(alpha = 0.55f + lit * 0.25f),
                Color.Transparent,
            ),
            center = Offset(center.x - body * 0.34f, center.y - body * 0.44f),
            radius = body * 0.34f,
        ),
        topLeft = Offset(center.x - body * 0.58f, center.y - body * 0.66f),
        size = Size(body * 0.52f, body * 0.30f),
    )
}

/** Processing: a bright band sweeps around the sphere. Never freezes. */
private fun DrawScope.drawSweep(
    center: Offset,
    body: Float,
    maxRadius: Float,
    accent: Color,
    t: Float,
) {
    rotate(degrees = (t * 220f) % 360f, pivot = center) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.05f),
                    accent.copy(alpha = 0.75f),
                    Color.White.copy(alpha = 0.95f),
                    accent.copy(alpha = 0.10f),
                    Color.Transparent,
                ),
                center = center,
            ),
            startAngle = 0f,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(center.x - body, center.y - body),
            size = Size(body * 2f, body * 2f),
            style = Stroke(width = maxRadius * 0.030f),
        )
    }
}

/** Speaking: a ruffled rim whose amplitude follows real TTS / microphone level. */
private fun DrawScope.drawVoiceRim(
    center: Offset,
    body: Float,
    maxRadius: Float,
    accent: Color,
    level: Float,
    t: Float,
) {
    val points = 96
    val path = androidx.compose.ui.graphics.Path()
    for (i in 0..points) {
        val angle = (i.toFloat() / points) * 2f * PI.toFloat()
        val wave = sin(angle * 7f + t * 9f) * 0.6f + sin(angle * 13f - t * 6f) * 0.4f
        val amplitude = (0.15f + level * 0.85f) * maxRadius * 0.05f
        val radius = body + amplitude * (0.25f + 0.75f * abs(wave))
        val x = center.x + cos(angle) * radius
        val y = center.y + sin(angle) * radius
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, accent.copy(alpha = 0.10f + level * 0.22f))
}

/** A faint contact shadow/reflection so the orb sits in space instead of floating flat. */
private fun DrawScope.drawGroundReflection(
    center: Offset,
    body: Float,
    maxRadius: Float,
    primary: Color,
    lit: Float,
) {
    drawOval(
        brush = Brush.radialGradient(
            listOf(
                primary.copy(alpha = 0.16f + lit * 0.26f),
                Color.Transparent,
            ),
            center = Offset(center.x, center.y + body * 1.08f),
            radius = body * 0.55f,
        ),
        topLeft = Offset(center.x - body * 0.62f, center.y + body * 0.86f),
        size = Size(body * 1.24f, maxRadius * 0.26f),
    )
}

/** Small glowing orbs revolving around the main sphere, in tilted elliptical orbits. */
private fun DrawScope.drawSatellites(
    center: Offset,
    maxRadius: Float,
    accent: Color,
    primary: Color,
    t: Float,
    level: Float,
) {
    satellites.forEachIndexed { index, satellite ->
        val angle = satellite.phase + t * satellite.speed * 2f * PI.toFloat()
        val orbiting = maxRadius * satellite.radius
        // Tilt turns the circular path into an ellipse, so the orbit reads as 3-D.
        val x = cos(angle) * orbiting
        val y = sin(angle) * orbiting * (0.32f + abs(satellite.tilt))
        val depth = 0.55f + 0.45f * sin(angle) // front of the orbit is brighter
        val radius = maxRadius * satellite.size * (0.85f + level * 0.35f)
        val tint = if (index % 3 == 0) primary else accent
        val position = Offset(center.x + x, center.y + y)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color.White.copy(alpha = satellite.opacity * depth),
                    tint.copy(alpha = satellite.opacity * depth * 0.75f),
                    Color.Transparent,
                ),
                center = position,
                radius = radius * 2.6f,
            ),
            radius = radius * 2.6f,
            center = position,
        )
        drawCircle(
            color = Color.White.copy(alpha = (0.55f + depth * 0.45f) * satellite.opacity),
            radius = radius,
            center = position,
        )
        // Light trail: a short, fading arc behind the satellite.
        val trailPoints = 8
        for (step in 1..trailPoints) {
            val a = angle - (step.toFloat() / trailPoints) * 0.32f
            val tx = center.x + cos(a) * orbiting
            val ty = center.y + sin(a) * orbiting * (0.32f + abs(satellite.tilt))
            drawCircle(
                color = tint.copy(alpha = 0.16f * (step / trailPoints.toFloat()) * satellite.opacity),
                radius = radius * (0.35f + step / trailPoints.toFloat() * 0.5f),
                center = Offset(tx, ty),
            )
        }
    }
}
