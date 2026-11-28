package com.hlz7.jiuli.ui.glass

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class GlassTokens(
    val blurRadius: Dp = 18.dp,
    val glassOpacity: Float = 0.50f,
    val fallbackOpacity: Float = 0.92f,
    val highlightStrength: Float = 0.72f,
    val noiseOpacity: Float = 0.022f,
    val cardRadius: Dp = 26.dp,
    val barRadius: Dp = 28.dp,
    val padding: Dp = 20.dp,
    val gap: Dp = 8.dp,
    val outerMargin: Dp = 16.dp,
    val shadow: Dp = 12.dp,
    val floatDistance: Dp = 2.dp,
    val entryDistance: Dp = 12.dp,
    val border: Dp = 1.dp,
    val innerBorder: Dp = 0.5.dp,
    val innerInset: Dp = 2.dp,
    val noiseSpacing: Dp = 7.dp,
    val noiseSize: Dp = 0.5.dp,
    val touchSize: Dp = 48.dp,
    val iconSize: Dp = 22.dp,
    val enterMillis: Int = 360,
    val pressMillis: Int = 180,
    val driftMillis: Int = 24_000,
) {
    init {
        require(blurRadius >= 0.dp && cardRadius >= 0.dp && barRadius >= 0.dp)
        require(listOf(glassOpacity, fallbackOpacity, highlightStrength, noiseOpacity).all { it in 0f..1f })
        require(fallbackOpacity >= glassOpacity && noiseSpacing > 0.dp)
        require(enterMillis >= 0 && pressMillis >= 0 && driftMillis > 0)
    }
}

@Immutable
data class GlassPalette(
    val accent: Color,
    val text: Color,
    val secondaryText: Color,
    val glass: Color,
    val background: Color,
    val blue: Color,
    val pink: Color,
    val violet: Color,
    val highlight: Color = Color.White,
    val shadow: Color = Color(0xFF273657),
)

private fun palette(dark: Boolean, accent: Color) = if (dark) GlassPalette(
    accent, Color(0xFFF4F5FF), Color(0xFFC6CBE1), Color(0xFF182139),
    Color(0xFF0F1428), Color(0xFF263D72), Color(0xFF55354F), Color(0xFF38305C),
) else GlassPalette(
    accent, Color(0xFF1B2440), Color(0xFF465270), Color.White,
    Color(0xFFF6F8FF), Color(0xFFD4E7FF), Color(0xFFF9DFED), Color(0xFFE8DFFF),
)

val LocalGlassTokens = staticCompositionLocalOf { GlassTokens() }
val LocalGlassPalette = staticCompositionLocalOf { palette(false, Color(0xFF5261C9)) }
internal val LocalGlassMotion = staticCompositionLocalOf { true }

/** Opt-in theme host: existing business pages remain unchanged until they use glass components. */
@Composable
fun LiquidGlassTheme(
    darkTheme: Boolean = false,
    accent: Color = Color(0xFF5261C9),
    tokens: GlassTokens = remember { GlassTokens() },
    motionEnabled: Boolean = true,
    blurEnabled: Boolean = true,
    backgroundLayer: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = remember(darkTheme, accent) { palette(darkTheme, accent) }
    val scheme = remember(darkTheme, colors, tokens.glassOpacity) {
        val onAccent = if (colors.accent.luminance() > 0.179f) Color.Black else Color.White
        if (darkTheme) darkColorScheme(
            primary = colors.accent, onPrimary = onAccent, background = colors.background,
            primaryContainer = lerp(colors.accent, colors.background, 0.78f), onPrimaryContainer = colors.text,
            secondary = colors.accent, secondaryContainer = lerp(colors.accent, colors.background, 0.88f), onSecondaryContainer = colors.text,
            surface = colors.glass.copy(alpha = tokens.glassOpacity), onSurface = colors.text, onBackground = colors.text,
            surfaceContainer = colors.glass.copy(alpha = 0.75f), surfaceContainerLow = colors.glass.copy(alpha = 0.65f),
            surfaceContainerHigh = colors.blue.copy(alpha = 0.75f), outlineVariant = colors.text.copy(alpha = 0.16f),
            onSurfaceVariant = colors.secondaryText,
        ) else lightColorScheme(
            primary = colors.accent, onPrimary = onAccent, background = colors.background,
            primaryContainer = lerp(colors.accent, colors.background, 0.85f), onPrimaryContainer = colors.text,
            secondary = colors.accent, secondaryContainer = lerp(colors.accent, colors.background, 0.91f), onSecondaryContainer = colors.text,
            surface = colors.glass.copy(alpha = tokens.glassOpacity), onSurface = colors.text, onBackground = colors.text,
            surfaceContainer = colors.glass.copy(alpha = 0.75f), surfaceContainerLow = colors.glass.copy(alpha = 0.65f),
            surfaceContainerHigh = colors.blue.copy(alpha = 0.75f), outlineVariant = colors.text.copy(alpha = 0.16f),
            onSurfaceVariant = colors.secondaryText,
        )
    }
    CompositionLocalProvider(
        LocalGlassTokens provides tokens,
        LocalGlassPalette provides colors,
        LocalGlassMotion provides (motionEnabled && ValueAnimator.areAnimatorsEnabled()),
    ) {
        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(LocalContentColor provides colors.text) {
                GlassBackdrop(blurEnabled = blurEnabled, backgroundLayer = backgroundLayer, content = content)
            }
        }
    }
}
