package com.hlz7.jiuli.ui.glass

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.random.Random

internal val LocalGlassSource = staticCompositionLocalOf<HazeState?> { null }
internal val LocalGlassDrift = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

@Composable
internal fun GlassBackdrop(blurEnabled: Boolean, animateBackground: Boolean = true, backgroundLayer: @Composable BoxScope.() -> Unit, content: @Composable BoxScope.() -> Unit) {
    val tokens = LocalGlassTokens.current
    val colors = LocalGlassPalette.current
    val state = rememberHazeState(
        blurEnabled = blurEnabled && Build.VERSION.SDK_INT >= 31 && HazeDefaults.blurEnabled(),
    )
    val phase: State<Float> = if (LocalGlassMotion.current && animateBackground) {
        rememberInfiniteTransition(label = "glass-drift").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(tokens.driftMillis, easing = LinearEasing), RepeatMode.Reverse),
            label = "glass-background-position",
        )
    } else remember { mutableFloatStateOf(0f) }
    CompositionLocalProvider(LocalGlassSource provides state, LocalGlassDrift provides phase) {
        Box(Modifier.fillMaxSize()) {
            // hazeSource captures only this background sibling, never the foreground text/icons.
            // Haze owns/caches Android RenderEffects; no RenderEffect is recreated by our animation.
            Box(Modifier.matchParentSize().hazeSource(state).drawWithCache {
                val base = Brush.linearGradient(listOf(colors.blue, colors.background, colors.pink, colors.violet))
                val blueCenter = Offset(size.width * 0.12f, size.height * 0.30f)
                val pinkCenter = Offset(size.width * 0.95f, size.height * 0.58f)
                val radius = size.maxDimension * 0.72f
                val blue = Brush.radialGradient(listOf(colors.blue, Color.Transparent), blueCenter, radius)
                val pink = Brush.radialGradient(listOf(colors.pink, Color.Transparent), pinkCenter, radius)
                onDrawBehind {
                    val travel = phase.value - 0.5f
                    drawRect(base)
                    translate(size.width * 0.18f * travel, size.height * 0.12f * travel) {
                        drawCircle(blue, radius, blueCenter)
                    }
                    translate(-size.width * 0.15f * travel, -size.height * 0.10f * travel) {
                        drawCircle(pink, radius, pinkCenter)
                    }
                }
            }.glassGrain(colors.text, tokens.noiseOpacity * 0.5f, tokens.noiseSpacing, tokens.noiseSize), content = backgroundLayer)
            Box(Modifier.matchParentSize(), content = content)
        }
    }
}

/** Fixed seed + draw cache: allocate the bounded point cloud only when size/style changes. */
internal fun Modifier.glassGrain(color: Color, opacity: Float, spacing: Dp, pointSize: Dp): Modifier = drawWithCache {
    val random = Random(1977)
    val step = spacing.toPx()
    val count = (size.width * size.height / (step * step)).toInt().coerceIn(0, 512)
    val points = List(count) { Offset(random.nextFloat() * size.width, random.nextFloat() * size.height) }
    val pointWidth = pointSize.toPx()
    onDrawWithContent {
        drawPoints(points, PointMode.Points, color.copy(alpha = opacity), strokeWidth = pointWidth)
        drawContent()
    }
}
