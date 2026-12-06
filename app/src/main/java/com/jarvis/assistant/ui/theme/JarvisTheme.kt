package com.jarvis.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Navy = Color(0xFF070B14)
val Panel = Color(0xFF101927)
val Cyan = Color(0xFF4DEBFF)
val Blue = Color(0xFF2688FF)
val SoftWhite = Color(0xFFEAF4FF)
val Muted = Color(0xFF8797AA)

private val JarvisColors = darkColorScheme(
    primary = Cyan,
    secondary = Blue,
    background = Navy,
    surface = Panel,
    onPrimary = Navy,
    onBackground = SoftWhite,
    onSurface = SoftWhite,
)

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = JarvisColors,
        content = content,
    )
}
