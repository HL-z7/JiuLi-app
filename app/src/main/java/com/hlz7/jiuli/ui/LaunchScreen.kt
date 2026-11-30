package com.hlz7.jiuli.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import coil3.compose.AsyncImage
import com.hlz7.jiuli.R
import java.io.File
import kotlinx.coroutines.delay

/** Single overlay. The app composes once beneath it, so the exit does not rebuild navigation or WebViews. */
@Composable
fun LaunchTransition(appearance: Appearance, content: @Composable () -> Unit) {
    var visible by rememberSaveable { mutableStateOf(appearance.splashEnabled && !appearance.reduceMotion && appearance.motion != MotionLevel.OFF) }
    Box(Modifier.fillMaxSize()) {
        content()
        if (visible) LaunchArtwork(appearance) { visible = false }
    }
}

@Composable
internal fun LaunchArtwork(appearance: Appearance, finished: () -> Unit) {
    val context = LocalContext.current
    val enter = remember { Animatable(if (appearance.reduceMotion) 1f else 0f) }
    val exit = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        enter.animateTo(1f, tween(if (appearance.reduceMotion) 0 else (360 * appearance.motion.speed).toInt()))
        delay(if (appearance.reduceMotion) 100 else 320)
        exit.animateTo(0f, tween(if (appearance.reduceMotion) 0 else (240 * appearance.motion.speed).toInt()))
        finished()
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = exit.value }.background(
        Brush.linearGradient(listOf(Color(0xFFE9EEFF), Color(0xFFF5E9F6), Color(0xFFDFEFFF)))),
        contentAlignment = Alignment.Center) {
        appearance.splashBackgroundName?.takeIf { it.matches(Regex("[a-fA-F0-9-]+\\.jpg")) }?.let { name ->
            AsyncImage(File(context.filesDir, "backgrounds/$name"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = .20f)))
        }
        Column(Modifier.graphicsLayer {
            alpha = enter.value
            translationY = (1f - enter.value) * 18.dp.toPx()
            scaleX = .92f + .08f * enter.value; scaleY = scaleX
        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Image(painterResource(R.drawable.ic_jiuli), "JiuLi 九曜图标",
                Modifier.size(104.dp).clip(RoundedCornerShape(28.dp)))
            Text("JiuLi", style = MaterialTheme.typography.headlineLarge, color = Color(0xFF202847))
            Text("连接 · 创造 · 自由生长", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF343D5B))
        }
    }
}
