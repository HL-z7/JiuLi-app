package com.hlz7.jiuli.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Animate a single destination in its draw layer; never retain an outgoing WebView or blurred page. */
@Composable
internal fun entranceMotion(key: Any): Modifier {
    val enabled = LocalMotionEnabled.current
    val progress = remember(key) { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(key, enabled) { progress.animateTo(1f, tween(if (enabled) 180 else 0, easing = FastOutSlowInEasing)) }
    return Modifier.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 8.dp.toPx()
    }
}
