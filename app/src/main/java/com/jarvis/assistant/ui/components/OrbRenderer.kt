package com.jarvis.assistant.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The single holographic-orb renderer.
 *
 * FRIDAY has exactly one orb design, painted here once. [FridayOrb] draws it large in the app and
 * [com.jarvis.assistant.overlay.FloatingFridaySymbol] draws it small above other apps from this
 * same code, so the shortcut *cannot* drift into a second, unrelated look: the only differences
 * are the diameter and, below a threshold, how much detail is drawn.
 *
 * ## Layout, outermost first
 *
 * 1. **Outer shell** — a dim, large translucent ring and an inner "moon" crescent: depth, and the
 *    reason the orb reads as a sphere inside a glow instead of a flat disc.
 * 2. **Atmosphere** — three stacked radial gradients (wide bloom, hot bloom, core white) so the
 *    light has a physical falloff.
 * 3. **Orbit rings** — tilted, slowly rotating ellipses that give the whole thing 3-D structure.
 * 4. **Satellites** — small glowing particles on those orbits, brighter on the near side, with a
 *    short fading trail.
 * 5. **Glass body** — a dark lens with a lit inner edge and a specular highlight.
 * 6. **Core** — a white-hot centre with two counter-rotating plasma arcs.
 * 7. **State motion** — ripples (listening / speaking), a sweeping band (processing), a ruffled
 *    voice rim (speaking).
 *
 * Everything is a pure function of `t` (seconds) and `level` (0..1), so the animation never
 * freezes when the state changes: only the palette and the amplitude of the motion change.
 */

/**
 * Colour family of the orb.
 *
 * Two families only, on purpose: blue means *FRIDAY is not listening to you* and pink means it
 * *is*. The four listening/thinking/speaking sub-states share the pink family and differ by
 * motion, so the answer to "is the microphone open?" never requires reading text.
 */
enum class OrbTheme {
    /** Waiting: deep blue, cyan, a blue-white core. Alive, but calm. */
    BLUE,

    /** Activated: pink, magenta, purple highlights, a hot pink/white core. */
    PINK,
}

/** Palette for one theme. Cyan-ish core for blue, magenta-white core for pink. */
internal object OrbColors {
    val BluePrimary = Color(0xFF1A5CFF)
    val BlueAccent = Color(0xFF57E5FF)
    val BlueDeep = Color(0xFF060E28)
    val BlueCore = Color(0xFFD8F6FF)

    val PinkPrimary = Color(0xFFFF2E86)
    val PinkAccent = Color(0xFFFF7BD1)
    val PinkViolet = Color(0xFFB06BFF)
    val PinkDeep = Color(0xFF160516)
    val PinkCore = Color(0xFFFFE2F4)

    val NearBlack = Color(0xFF010208)

    fun primary(theme: OrbTheme): Color = when (theme) {
        OrbTheme.BLUE -> BluePrimary
        OrbTheme.PINK -> PinkPrimary
    }

    fun accent(theme: OrbTheme): Color = when (theme) {
        OrbTheme.BLUE -> BlueAccent
        OrbTheme.PINK -> PinkAccent
    }

    /** Third hue for depth: the blue moon/halo, or magenta/purple for pink. */
    fun secondary(theme: OrbTheme): Color = when (theme) {
        OrbTheme.BLUE -> Color(0xFF0A3AA8)
        OrbTheme.PINK -> PinkViolet
    }

    fun deep(theme: OrbTheme): Color = when (theme) {
        OrbTheme.BLUE -> BlueDeep
        OrbTheme.PINK -> PinkDeep
    }

    fun core(theme: OrbTheme): Color = when (theme) {
        OrbTheme.BLUE -> BlueCore
        OrbTheme.PINK -> PinkCore
    }

    /**
     * How lit the orb is. The blue waiting orb is dim but never dark (the user asked for "alive
     * even when FRIDAY is waiting"); the pink states are bright and follow the voice level.
     */
    fun brightness(theme: OrbTheme, motion: OrbMotion, level: Float): Float {
        val voice = level.coerceIn(0f, 1f)
        return when (theme) {
            // The waiting orb is dimmer than the active one but still clearly lit, and it
            // brightens a little with the real microphone level so it feels alive in silence.
            OrbTheme.BLUE -> 0.52f + voice * 0.18f
            OrbTheme.PINK -> when (motion) {
                OrbMotion.LISTENING -> 0.70f + voice * 0.30f
                OrbMotion.PROCESSING -> 0.72f
                OrbMotion.SPEAKING -> 0.72f + voice * 0.28f
                OrbMotion.IDLE -> 0.62f
            }
        }
    }
}

/** The motion layer on top of the palette: what FRIDAY is doing inside its colour family. */
enum class OrbMotion { IDLE, LISTENING, PROCESSING, SPEAKING }

/** Deterministic satellites: a seeded list so particles never jump on recomposition. */
internal data class OrbParticle(
    val orbit: Float,
    val size: Float,
    val speed: Float,
    val phase: Float,
    val squash: Float,
    val tilt: Float,
    val opacity: Float,
)

internal object OrbParticles {
    /** 13 particles: enough to feel alive at 232 dp, still readable at 56 dp. */
    val all: List<OrbParticle> = buildList {
        var seed = 0x5EEDBEEFL
        fun next(): Float {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            return ((seed ushr 33) % 10_000L).toFloat() / 10_000f
        }
        repeat(13) { index ->
            add(
                OrbParticle(
                    // Two families of orbits: tight inner motes and a wide outer belt.
                    orbit = if (index < 5) 0.52f + next() * 0.16f else 0.80f + next() * 0.32f,
                    size = 0.010f + next() * 0.022f,
                    speed = (0.09f + next() * 0.20f) * if (index % 2 == 0) 1f else -1f,
                    phase = next() * 2f * PI.toFloat(),
                    squash = 0.30f + next() * 0.55f,
                    tilt = -0.55f + next() * 1.1f,
                    opacity = 0.45f + next() * 0.55f,
                ),
            )
        }
    }

    /** Below this diameter the fine trails are skipped: they would be sub-pixel noise. */
    const val DETAIL_DIAMETER_DP = 96f
}

/**
 * Paints one orb frame.
 *
 * @param theme blue (waiting) or pink (activated).
 * @param motion idle / listening / processing / speaking, used for the pink family's extra
 *   move. The blue family never draws ripples or sweeps: waiting must stay calm.
 * @param level 0..1 microphone or speech amplitude.
 * @param t seconds since start; keeps growing while the app is open.
 * @param breath 0..1..0 breathing value (a slow sine), passed in so both callers share it.
 * @param mix 0..1 blend from the blue palette to [theme]. Animating this is what makes the
 *   blue-to-pink activation a smooth cross-fade rather than a colour switch.
 */
internal fun DrawScope.drawHolographicOrb(
    theme: OrbTheme,
    motion: OrbMotion,
    level: Float,
    t: Float,
    breath: Float,
    detail: Boolean,
    mix: Float = 1f,
) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val maxRadius = size.minDimension / 2f
    val voice = level.coerceIn(0f, 1f)
    val blend = mix.coerceIn(0f, 1f)
    // Every colour is interpolated from the waiting blue, so a mid-transition frame is a real
    // purple orb rather than a hard cut between two designs.
    val lit = lerp(
        OrbColors.brightness(OrbTheme.BLUE, OrbMotion.IDLE, voice),
        OrbColors.brightness(theme, motion, voice),
        blend,
    )
    val primary = lerp(OrbColors.primary(OrbTheme.BLUE), OrbColors.primary(theme), blend)
    val accent = lerp(OrbColors.accent(OrbTheme.BLUE), OrbColors.accent(theme), blend)
    val secondary = lerp(OrbColors.secondary(OrbTheme.BLUE), OrbColors.secondary(theme), blend)
    val body = maxRadius * (0.62f + breath * 0.014f + voice * 0.022f)

    drawShell(center, maxRadius, primary, accent, secondary, lit, t, theme, blend)
    drawAtmosphere(center, maxRadius, primary, accent, lit, t)
    // While waiting (blue), layered translucent rings pulse outward slowly, so the inactive
    // orb visibly breathes even with no voice in the room.
    if (blend < 0.98f) drawWaitingHalo(center, body, maxRadius, primary, accent, lit, t, 1f - blend)

    val active = theme == OrbTheme.PINK && blend > 0.30f
    if (active && (motion == OrbMotion.LISTENING || motion == OrbMotion.SPEAKING)) {
        drawRipples(center, body, maxRadius, accent, primary, lit, t, motion == OrbMotion.SPEAKING, blend)
    }

    if (detail) drawOrbitRings(center, maxRadius, primary, accent, secondary, lit, t)
    drawGlassBody(center, body, primary, theme, lit, blend)
    drawInnerLight(center, body, primary, accent, lit, t, motion, theme, blend)
    drawRimAndHighlights(center, body, maxRadius, primary, accent, lit)
    if (active && motion == OrbMotion.PROCESSING) {
        drawSweep(center, body, maxRadius, accent, secondary, t, blend)
    }
    if (active && motion == OrbMotion.SPEAKING) {
        drawVoiceRim(center, body, maxRadius, accent, voice, t, blend)
    }
    drawSatellites(center, maxRadius, accent, primary, secondary, t, voice, theme, detail, breath, blend)
    drawGroundReflection(center, body, maxRadius, primary, lit)
}

/** Component-wise colour interpolation, clamped, used for the blue-to-pink transition. */
internal fun lerp(from: Color, to: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = from.red + (to.red - from.red) * f,
        green = from.green + (to.green - from.green) * f,
        blue = from.blue + (to.blue - from.blue) * f,
        alpha = from.alpha + (to.alpha - from.alpha) * f,
    )
}

internal fun lerp(from: Float, to: Float, fraction: Float): Float =
    from + (to - from) * fraction.coerceIn(0f, 1f)

/**
 * The outer shell: a huge [0.94..1.0] faint ring plus a crescent "moon" of the same hue, so the
 * sphere sits inside a visible sphere of light (the reference orb's outer circle).
 */
private fun DrawScope.drawShell(
    center: Offset,
    maxRadius: Float,
    primary: Color,
    accent: Color,
    secondary: Color,
    lit: Float,
    t: Float,
    theme: OrbTheme,
    blend: Float,
) {
    val shell = maxRadius * (0.94f + sin(t * 0.45f) * 0.012f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.Transparent,
                primary.copy(alpha = 0.05f + lit * 0.07f),
                accent.copy(alpha = 0.10f + lit * 0.12f),
                Color.Transparent,
            ),
            center = center,
            radius = shell,
        ),
        radius = shell,
        center = center,
    )
    // Two rings at slightly different radii and rotation speeds read as a glass shell.
    rotate(degrees = t * (6f + blend * 5f) + 40f, pivot = center) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.45f + lit * 0.35f),
                    Color.White.copy(alpha = 0.62f + lit * 0.30f),
                    secondary.copy(alpha = 0.30f),
                    Color.Transparent,
                ),
                center = center,
            ),
            startAngle = 0f,
            sweepAngle = 235f,
            useCenter = false,
            topLeft = Offset(center.x - shell, center.y - shell),
            size = Size(shell * 2f, shell * 2f),
            style = Stroke(width = maxRadius * 0.008f),
        )
    }
    rotate(degrees = -t * 9f, pivot = center) {
        drawArc(
            color = accent.copy(alpha = 0.10f + lit * 0.13f),
            startAngle = 30f,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(center.x - shell * 0.995f, center.y - shell * 0.995f),
            size = Size(shell * 1.99f, shell * 1.99f),
            style = Stroke(width = maxRadius * 0.003f),
        )
    }
}

/**
 * Layered, slowly pulsing translucent rings for the blue waiting state.
 *
 * Three rings at different radii drift outward on independent phases while their alpha
 * fades with the breath, giving the idle orb depth and visible life without the pink
 * states' voice-reactive ripples. The strength fades to zero as the orb turns pink.
 */
private fun DrawScope.drawWaitingHalo(
    center: Offset,
    body: Float,
    maxRadius: Float,
    primary: Color,
    accent: Color,
    lit: Float,
    t: Float,
    strength: Float,
) {
    val base = strength.coerceIn(0f, 1f)
    if (base <= 0f) return
    repeat(3) { index ->
        val phase = ((t * 0.085f) + index / 3f) % 1f
        val radius = body * (1.06f + phase * 0.40f)
        val alpha = (1f - phase) * (0.10f + lit * 0.16f) * base
        val tint = if (index % 2 == 0) accent else primary
        drawCircle(
            color = tint.copy(alpha = alpha),
            radius = radius,
            center = center,
            style = Stroke(width = maxRadius * 0.004f),
        )
    }
    // A soft inner secondary glow gives the waiting sphere a second layer of light.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                accent.copy(alpha = 0.10f * base + lit * 0.08f * base),
                Color.Transparent,
            ),
            center = center,
            radius = body * 1.18f,
        ),
        radius = body * 1.18f,
        center = center,
    )
}

/** Wide, soft bloom behind the sphere. Its radius and alpha are the main "brightness" cue. */
private fun DrawScope.drawAtmosphere(
    center: Offset,
    maxRadius: Float,
    primary: Color,
    accent: Color,
    lit: Float,
    t: Float,
) {
    val pulse = 1f + sin(t * 0.85f) * 0.022f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                primary.copy(alpha = 0.16f + lit * 0.40f),
                accent.copy(alpha = 0.07f + lit * 0.20f),
                Color.Transparent,
            ),
            center = center,
            radius = maxRadius * 0.92f * pulse,
        ),
        radius = maxRadius * 0.92f * pulse,
        center = center,
    )
    // Tighter bloom for a physical falloff: one flat disc reads as a sticker, not light.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.05f + lit * 0.16f),
                primary.copy(alpha = 0.12f + lit * 0.16f),
                Color.Transparent,
            ),
            center = Offset(center.x - maxRadius * 0.06f, center.y - maxRadius * 0.08f),
            radius = maxRadius * 0.55f,
        ),
        radius = maxRadius * 0.55f,
        center = center,
    )
}

/** Tilted, counter-rotating orbit ellipses: the 3-D structure the satellites travel along. */
private fun DrawScope.drawOrbitRings(
    center: Offset,
    maxRadius: Float,
    primary: Color,
    accent: Color,
    secondary: Color,
    lit: Float,
    t: Float,
) {
    listOf(0.86f, 1.02f, 0.70f).forEachIndexed { index, ring ->
        val tilt = -0.42f + index * 0.42f
        val speed = (if (index % 2 == 0) 1f else -1f) * (7f + index * 3f)
        rotate(degrees = t * speed + index * 65f, pivot = center) {
            val radius = maxRadius * ring
            drawOval(
                color = (if (index == 1) secondary else accent).copy(alpha = 0.10f + lit * 0.18f),
                topLeft = Offset(center.x - radius, center.y - radius * (0.55f - tilt * 0.3f)),
                size = Size(radius * 2f, radius * 2f * (0.55f - tilt * 0.3f)),
                style = Stroke(width = maxRadius * 0.0045f),
            )
        }
    }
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
    mix: Float,
) {
    val period = if (fast) 1.15f else 1.7f
    repeat(3) { index ->
        val phase = ((t / period) + index / 3f) % 1f
        val radius = body * (1.02f + phase * 0.52f)
        val alpha = (1f - phase) * (0.30f + lit * 0.40f) * mix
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
    theme: OrbTheme,
    lit: Float,
    blend: Float,
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                lerp(OrbColors.deep(OrbTheme.BLUE), OrbColors.deep(theme), blend).copy(alpha = 0.70f),
                OrbColors.NearBlack.copy(alpha = 0.94f),
            ),
            center = Offset(center.x - body * 0.22f, center.y - body * 0.26f),
            radius = body * 1.15f,
        ),
        radius = body,
        center = center,
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                primary.copy(alpha = 0.26f + lit * 0.42f),
                Color.Transparent,
            ),
            center = Offset(center.x + body * 0.30f, center.y + body * 0.28f),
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
    motion: OrbMotion,
    theme: OrbTheme,
    blend: Float,
) {
    val coreColor = lerp(OrbColors.core(OrbTheme.BLUE), OrbColors.core(theme), blend)
    val coreCenter = Offset(center.x - body * 0.08f, center.y - body * 0.10f)
    val coreRadius = body * (0.38f + lit * 0.10f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                coreColor.copy(alpha = 0.48f + lit * 0.38f),
                accent.copy(alpha = 0.20f + lit * 0.26f),
                Color.Transparent,
            ),
            center = coreCenter,
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = coreCenter,
    )
    val fast = motion == OrbMotion.PROCESSING
    val speed = if (fast) 1.9f else 0.38f
    rotate(degrees = t * 24f * speed, pivot = center) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.10f + lit * 0.28f),
                    Color.White.copy(alpha = 0.32f + lit * 0.34f),
                    primary.copy(alpha = 0.14f + lit * 0.30f),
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
    drawArc(
        brush = Brush.sweepGradient(
            listOf(
                Color.White.copy(alpha = 0.10f + lit * 0.32f),
                Color.White.copy(alpha = 0.55f + lit * 0.40f),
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
    drawOval(
        brush = Brush.radialGradient(
            listOf(
                Color.White.copy(alpha = 0.52f + lit * 0.24f),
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
    secondary: Color,
    t: Float,
    mix: Float,
) {
    rotate(degrees = (t * 220f) % 360f, pivot = center) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    secondary.copy(alpha = 0.08f),
                    accent.copy(alpha = 0.72f),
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
    // A second, slower band at half the radius reads as "a ring closing in".
    rotate(degrees = (-t * 130f) % 360f, pivot = center) {
        drawArc(
            color = accent.copy(alpha = 0.35f * mix),
            startAngle = 0f,
            sweepAngle = 60f,
            useCenter = false,
            topLeft = Offset(center.x - body * 0.66f, center.y - body * 0.66f),
            size = Size(body * 1.32f, body * 1.32f),
            style = Stroke(width = maxRadius * 0.010f),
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
    mix: Float,
) {
    val points = 96
    val path = Path()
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
    drawPath(path, accent.copy(alpha = (0.10f + level * 0.22f) * mix))
}

/** A faint contact reflection so the orb sits in space instead of floating flat. */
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

/**
 * Glowing motes on tilted elliptical orbits.
 *
 * Blue: a steady drift, a touch faster while something is happening, so the waiting orb still
 * moves. Pink: they also swell with the voice, which is what makes "listening to speech" visible.
 */
private fun DrawScope.drawSatellites(
    center: Offset,
    maxRadius: Float,
    accent: Color,
    primary: Color,
    secondary: Color,
    t: Float,
    level: Float,
    theme: OrbTheme,
    detail: Boolean,
    breath: Float,
    blend: Float,
) {
    val speedBoost = if (blend < 0.5f) 0.45f + breath * 0.20f else 1f
    val swell = if (theme == OrbTheme.PINK) 0.85f + level * 0.60f else 0.85f + breath * 0.12f
    OrbParticles.all.forEachIndexed { index, particle ->
        val angle = particle.phase + t * particle.speed * 2f * PI.toFloat() * speedBoost
        val orbit = maxRadius * particle.orbit
        // Tilt turns the circular path into an ellipse, so the orbit reads as 3-D.
        val x = cos(angle) * orbit
        val y = sin(angle) * orbit * particle.squash + orbit * 0.10f * cos(angle + particle.tilt)
        val depth = 0.55f + 0.45f * sin(angle) // the front of the orbit is brighter
        val radius = maxRadius * particle.size * swell
        val tint = when {
            index % 3 == 0 -> accent
            index % 3 == 1 -> primary
            else -> secondary
        }
        val position = Offset(center.x + x, center.y + y)
        val glow = radius * (if (detail) 2.8f else 2.2f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color.White.copy(alpha = particle.opacity * depth * 0.95f),
                    tint.copy(alpha = particle.opacity * depth * 0.75f),
                    Color.Transparent,
                ),
                center = position,
                radius = glow,
            ),
            radius = glow,
            center = position,
        )
        drawCircle(
            color = Color.White.copy(alpha = (0.52f + depth * 0.46f) * particle.opacity),
            radius = radius,
            center = position,
        )
        if (!detail) return
        // Light trail: a short, fading tail behind the mote.
        val trailPoints = 7
        for (step in 1..trailPoints) {
            val a = angle - (step.toFloat() / trailPoints) * 0.34f
            val tx = center.x + cos(a) * orbit
            val ty = center.y + sin(a) * orbit * particle.squash + orbit * 0.10f * cos(a + particle.tilt)
            drawCircle(
                color = tint.copy(alpha = 0.16f * (1f - step / trailPoints.toFloat()) * particle.opacity),
                radius = radius * (0.30f + (1f - step / trailPoints.toFloat()) * 0.5f),
                center = Offset(tx, ty),
            )
        }
    }
    // A slow breathing halo confirms liveness even in silence.
    val halo = accent.copy(alpha = 0.14f + 0.10f * breath)
    drawCircle(
        color = halo,
        radius = maxRadius * (0.62f + breath * 0.10f + level * 0.06f),
        center = center,
        style = Stroke(width = maxRadius * 0.006f),
    )
}

/** Small helper used by both callers: a smooth 0..1..0 breathing value from the clock. */
internal fun breathAt(t: Float, periodSeconds: Float = 4.6f): Float =
    (0.5f + 0.5f * sin(2f * PI.toFloat() * (t / periodSeconds))).coerceIn(0f, 1f)

/** Minimum dimension in dp, used to decide whether fine detail is worth drawing. */
internal fun detailFor(diameterDp: Float): Boolean = diameterDp >= OrbParticles.DETAIL_DIAMETER_DP

/** Kept so callers can size the body identically to the renderer (e.g. hit targets). */
internal fun bodyRadius(maxRadius: Float, breath: Float, voice: Float): Float =
    min(maxRadius, maxRadius * (0.62f + breath * 0.014f + voice * 0.022f))
