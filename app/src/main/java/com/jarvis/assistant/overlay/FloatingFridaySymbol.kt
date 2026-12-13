package com.jarvis.assistant.overlay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the floating shortcut is showing.
 *
 * The shortcut is compact by design, so its state signal is colour plus motion:
 * - [Idle] blue, one still ring, no particles;
 * - [Listening] violet/pink, orbiting particles, animated ring - unmistakable;
 * - [Processing] rotating arc;
 * - [Speaking] pulsing rings.
 */
enum class ShortcutState { Idle, Listening, Processing, Speaking }

private val IdleBlue = Color(0xFF2E86FF)
private val IdleCyan = Color(0xFF6BF0FF)
private val ListenViolet = Color(0xFFB26BFF)
private val ListenPink = Color(0xFFFF5CC8)
private val SpeakPink = Color(0xFFFF8ADC)

private fun primary(state: ShortcutState): Color = when (state) {
    ShortcutState.Idle -> IdleBlue
    ShortcutState.Listening -> ListenViolet
    ShortcutState.Processing -> IdleCyan
    ShortcutState.Speaking -> SpeakPink
}

private fun accent(state: ShortcutState): Color = when (state) {
    ShortcutState.Idle -> IdleCyan
    ShortcutState.Listening -> ListenPink
    ShortcutState.Processing -> Color(0xFF5B2BFF)
    ShortcutState.Speaking -> ListenViolet
}

/**
 * The floating FRIDAY symbol.
 *
 * The glyph is the same ring-and-star mark used for the shortcut icon, drawn natively so it
 * stays crisp at 56 dp and never depends on a raster asset.
 *
 * @param level 0..1 microphone or speech amplitude.
 * @param diameter the touch target. Small on purpose: it must not cover other apps' content.
 */
@Composable
fun FloatingFridaySymbol(
    state: ShortcutState,
    level: Float,
    diameter: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val clock = rememberInfiniteTransition(label = "shortcut")
    val seconds by clock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(30_000, easing = LinearEasing)),
        label = "seconds",
    )
    val swell by clock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(2_400, easing = LinearEasing),
            RepeatMode.Reverse,
        ),
        label = "swell",
    )
    val intensity = level.coerceIn(0f, 1f)
    val key = primary(state)
    val accentColor = accent(state)
    val active = state != ShortcutState.Idle

    Box(modifier = modifier.size(diameter)) {
        Canvas(modifier = Modifier.size(diameter)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f
            val disc = maxRadius * (0.62f + if (active) swell * 0.02f else 0f)
            val t = seconds * 30f

            // Glow. Dim and cool when idle; bright and violet/pink when active.
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        key.copy(alpha = if (active) 0.45f + intensity * 0.25f else 0.18f),
                        accentColor.copy(alpha = if (active) 0.20f else 0.06f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxRadius,
                ),
                radius = maxRadius,
                center = center,
            )

            // Glass disc the symbol sits on.
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFF10203A).copy(alpha = 0.88f),
                        Color(0xFF04070F).copy(alpha = 0.94f),
                    ),
                    center = Offset(center.x - disc * 0.3f, center.y - disc * 0.3f),
                    radius = disc * 1.2f,
                ),
                radius = disc,
                center = center,
            )

            // Outer ring: still when idle, rotating and brighter when active.
            val ringWidth = maxRadius * if (active) 0.075f else 0.055f
            drawCircle(
                color = accentColor.copy(alpha = if (active) 0.35f + intensity * 0.35f else 0.5f),
                radius = disc * 0.98f,
                center = center,
                style = Stroke(width = ringWidth),
            )

            if (active) {
                // A bright sweep around the rim while the microphone is open.
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color.Transparent,
                            accentColor.copy(alpha = 0.9f),
                            Color.White.copy(alpha = 0.95f),
                            key.copy(alpha = 0.2f),
                            Color.Transparent,
                        ),
                        center = center,
                    ),
                    startAngle = (t * 120f) % 360f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(center.x - disc * 0.98f, center.y - disc * 0.98f),
                    size = Size(disc * 1.96f, disc * 1.96f),
                    style = Stroke(width = ringWidth * 1.6f),
                )
            }

            drawGlyph(center, disc, key, accentColor)
            if (active) drawParticles(center, maxRadius, disc, accentColor, key, t, intensity)
        }
    }
}

/**
 * The FRIDAY mark: a vertical bar with a lens ring, the same silhouette as the app icon's
 * centre. Drawn with primitives so it needs no asset and scales cleanly.
 */
private fun DrawScope.drawGlyph(center: Offset, disc: Float, key: Color, accentColor: Color) {
    // Lens: an open ring.
    drawCircle(
        brush = Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.95f), accentColor),
            start = Offset(center.x - disc * 0.3f, center.y - disc * 0.3f),
            end = Offset(center.x + disc * 0.3f, center.y + disc * 0.3f),
        ),
        radius = disc * 0.34f,
        center = center,
        style = Stroke(width = disc * 0.10f),
    )
    // Core: a small bright centre so the symbol reads at 56 dp.
    drawCircle(
        color = key.copy(alpha = 0.95f),
        radius = disc * 0.13f,
        center = center,
    )
    // Vertical stroke, the "F" stem of the mark.
    drawLine(
        color = Color.White.copy(alpha = 0.92f),
        start = Offset(center.x, center.y - disc * 0.62f),
        end = Offset(center.x, center.y - disc * 0.40f),
        strokeWidth = disc * 0.10f,
    )
    drawLine(
        color = Color.White.copy(alpha = 0.92f),
        start = Offset(center.x, center.y + disc * 0.40f),
        end = Offset(center.x, center.y + disc * 0.62f),
        strokeWidth = disc * 0.10f,
    )
}

/** Small circular light particles revolving around the shortcut while it is active. */
private fun DrawScope.drawParticles(
    center: Offset,
    maxRadius: Float,
    disc: Float,
    accentColor: Color,
    key: Color,
    t: Float,
    intensity: Float,
) {
    val count = 5
    for (index in 0 until count) {
        val direction = if (index % 2 == 0) 1f else -1f
        val speed = 0.55f + index * 0.13f
        val angle = (index.toFloat() / count) * 2f * PI.toFloat() + t * speed * direction
        val orbit = disc * (1.18f + (index % 3) * 0.08f)
        val x = center.x + cos(angle) * orbit
        val y = center.y + sin(angle) * orbit * 0.72f
        val depth = 0.55f + 0.45f * sin(angle)
        val radius = maxRadius * (0.055f + (index % 2) * 0.015f) * (0.85f + intensity * 0.4f)
        val tint = if (index % 2 == 0) accentColor else key
        val position = Offset(x, y)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color.White.copy(alpha = depth),
                    tint.copy(alpha = depth * 0.6f),
                    Color.Transparent,
                ),
                center = position,
                radius = radius * 2.4f,
            ),
            radius = radius * 2.4f,
            center = position,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.5f + depth * 0.5f),
            radius = radius,
            center = position,
        )
        // Short fading trail behind each particle.
        for (step in 1..5) {
            val a = angle - direction * (step / 5f) * 0.22f
            val tx = center.x + cos(a) * orbit
            val ty = center.y + sin(a) * orbit * 0.72f
            drawCircle(
                color = tint.copy(alpha = 0.10f * (step / 5f)),
                radius = radius * 0.7f,
                center = Offset(tx, ty),
            )
        }
    }
    // A slow breathing halo confirms liveness even in silence.
    drawCircle(
        color = accentColor.copy(alpha = 0.20f + abs(sin(t)) * 0.12f),
        radius = disc * (1.30f + abs(sin(t)) * 0.10f),
        center = center,
        style = Stroke(width = maxRadius * 0.035f),
    )
}
