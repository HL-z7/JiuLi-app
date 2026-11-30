package com.hlz7.jiuli.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.Alignment

@Composable
internal fun expandingPanelEnter(): EnterTransition {
    val duration = motionDuration(245)
    if (duration == 0) return EnterTransition.None
    val travel = LocalAppearance.current.motion.travel
    return fadeIn(tween(duration)) + expandVertically(tween(duration), expandFrom = Alignment.Bottom) +
        slideInVertically(tween(duration)) { (it * .14f * travel).toInt() }
}

@Composable
internal fun expandingPanelExit(): ExitTransition {
    val duration = motionDuration(185)
    if (duration == 0) return ExitTransition.None
    val travel = LocalAppearance.current.motion.travel
    return fadeOut(tween(duration)) + shrinkVertically(tween(duration), shrinkTowards = Alignment.Bottom) +
        slideOutVertically(tween(duration)) { (it * .1f * travel).toInt() }
}

/** Animate a single destination in its draw layer; never retain an outgoing WebView or blurred page. */
@Composable
internal fun entranceMotion(key: Any, panel: Boolean = false): Modifier {
    val enabled = LocalMotionEnabled.current
    val duration = motionDuration(if (panel) 300 else 230)
    val travel = LocalAppearance.current.motion.travel
    val progress = remember(key) { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(key, duration) { progress.animateTo(1f, tween(duration, easing = FastOutSlowInEasing)) }
    return Modifier.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * (if (panel) 24.dp else 13.dp).toPx() * travel
        val scale = 1f - (1f - progress.value) * if (panel) .022f * travel else 0f
        scaleX = scale
        scaleY = scale
    }
}
