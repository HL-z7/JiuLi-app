package com.hlz7.jiuli.ui.glass

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.hazeEffect

@Composable
private fun GlassSurface(
    modifier: Modifier,
    radius: Dp,
    pill: Boolean = false,
    floating: Boolean = false,
    enter: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val tokens = LocalGlassTokens.current
    val colors = LocalGlassPalette.current
    val source = LocalGlassSource.current
    val motion = LocalGlassMotion.current
    val drift = LocalGlassDrift.current
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val press = animateFloatAsState(if (pressed && enabled) 1f else 0f,
        tween(if (motion) tokens.pressMillis else 0), label = "glass-press")
    var entered by remember { mutableStateOf(!enter || !motion) }
    LaunchedEffect(Unit) { entered = true }
    val entrance = animateFloatAsState(if (entered) 1f else 0f,
        tween(if (motion) tokens.enterMillis else 0), label = "glass-entry")
    val shape = remember(pill, radius) { if (pill) CircleShape else RoundedCornerShape(radius) }
    val realBlur = Build.VERSION.SDK_INT >= 31 && source?.blurEnabled == true && tokens.blurRadius.value > 0f &&
        (tokens.blurCards || radius == tokens.barRadius || pill)
    // Real backdrop sampling uses the source-state overload, not Modifier.blur()/content blur.
    // API < 31, disabled blur, or a missing host use the explicit opaque fallback.
    val style = remember(tokens, colors) {
        HazeStyle(backgroundColor = colors.background, blurRadius = tokens.blurRadius,
            tint = HazeTint(colors.glass.copy(alpha = tokens.glassOpacity)), noiseFactor = 0f,
            fallbackTint = HazeTint(colors.glass.copy(alpha = tokens.fallbackOpacity)))
    }
    val frosting = if (realBlur) Modifier.hazeEffect(state = source, style = style) {
        // Small glass controls only need a half-resolution input. Avoid a full-screen
        // offscreen allocation when the navigation source contains a scrolling page.
        inputScale = HazeInputScale.Fixed(0.5f)
        expandLayerBounds = false
    }
        else Modifier.background(colors.glass.copy(alpha = if (source?.blurEnabled == true) tokens.glassOpacity else tokens.fallbackOpacity))
    val interaction = if (onClick == null) Modifier else Modifier.clickable(
        interactionSource = interactions, indication = LocalIndication.current,
        enabled = enabled, role = Role.Button, onClick = onClick,
    )
    Box(modifier.graphicsLayer {
        scaleX = 1f - 0.02f * press.value
        scaleY = scaleX
        alpha = entrance.value * if (enabled) 1f else 0.55f
        translationY = tokens.entryDistance.toPx() * (1f - entrance.value) -
            if (floating && motion) tokens.floatDistance.toPx() * drift.value else 0f
    }.shadow(tokens.shadow, shape, clip = false,
        ambientColor = colors.shadow.copy(alpha = 0.12f), spotColor = colors.shadow.copy(alpha = 0.16f))
        .clip(shape).then(frosting).glassGrain(colors.text, tokens.noiseOpacity, tokens.noiseSpacing, tokens.noiseSize)
        .drawWithCache {
            val outer = tokens.border.toPx()
            val inset = tokens.innerInset.toPx()
            val inner = tokens.innerBorder.toPx()
            val corner = if (pill) size.minDimension / 2f else radius.toPx().coerceAtMost(size.minDimension / 2f)
            onDrawWithContent {
                val strength = tokens.highlightStrength
                val progress = press.value
                val x = size.width * (progress * 1.8f - 0.8f)
                val shimmer = Brush.linearGradient(
                    listOf(Color.Transparent, colors.highlight.copy(alpha = strength * (0.04f + progress * 0.18f)), Color.Transparent),
                    Offset(x, 0f), Offset(x + size.width * 0.6f, size.height),
                )
                drawRect(shimmer)
                drawContent()
                val edge = Brush.linearGradient(listOf(
                    colors.highlight.copy(alpha = strength),
                    colors.highlight.copy(alpha = strength * 0.12f),
                    colors.highlight.copy(alpha = strength * (0.40f + progress * 0.45f))),
                    Offset(x, 0f), Offset(size.width + x, size.height))
                drawRoundRect(edge, Offset(outer / 2, outer / 2),
                    Size((size.width - outer).coerceAtLeast(0f), (size.height - outer).coerceAtLeast(0f)),
                    CornerRadius((corner - outer / 2).coerceAtLeast(0f)), style = Stroke(outer))
                drawRoundRect(Brush.verticalGradient(listOf(colors.highlight.copy(alpha = strength * 0.32f), Color.Transparent)),
                    Offset(inset, inset),
                    Size((size.width - inset * 2).coerceAtLeast(0f), (size.height - inset * 2).coerceAtLeast(0f)),
                    CornerRadius((corner - inset).coerceAtLeast(0f)), style = Stroke(inner))
            }
        }.then(interaction)) {
        CompositionLocalProvider(LocalContentColor provides colors.text) { content() }
    }
}

@Composable
fun GlassContainer(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable BoxScope.() -> Unit) {
    GlassSurface(modifier, LocalGlassTokens.current.cardRadius, enter = true, onClick = onClick, content = content)
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val tokens = LocalGlassTokens.current
    GlassSurface(modifier, tokens.cardRadius, floating = true, enter = true, onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(tokens.padding), verticalArrangement = Arrangement.spacedBy(tokens.gap), content = content)
    }
}

@Composable
fun GlassButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                content: @Composable RowScope.() -> Unit) {
    val tokens = LocalGlassTokens.current
    GlassSurface(modifier.heightIn(min = tokens.touchSize), tokens.cardRadius, pill = true, onClick = onClick, enabled = enabled) {
        Row(Modifier.align(Alignment.Center).padding(horizontal = tokens.padding, vertical = tokens.gap),
            horizontalArrangement = Arrangement.spacedBy(tokens.gap), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Immutable
data class GlassNavItem(val label: String, val icon: ImageVector, val unread: Boolean = false)

@Composable
fun GlassBottomBar(items: List<GlassNavItem>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    require(items.isNotEmpty() && items.size <= 6 && selectedIndex in items.indices)
    val tokens = LocalGlassTokens.current
    val colors = LocalGlassPalette.current
    val select by rememberUpdatedState(onSelect)
    GlassSurface(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = tokens.outerMargin, vertical = tokens.gap)
        .pointerInput(items.size) {
            detectHorizontalDragGestures { change, _ ->
                select((change.position.x / size.width * items.size).toInt().coerceIn(items.indices))
                change.consume()
            }
        }, tokens.barRadius) {
        Row(Modifier.fillMaxWidth().selectableGroup().padding(tokens.gap), horizontalArrangement = Arrangement.spacedBy(tokens.gap)) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val tint by animateColorAsState(if (selected) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                    tween(if (LocalGlassMotion.current) tokens.pressMillis else 0), label = "glass-tab")
                Column(Modifier.weight(1f).heightIn(min = tokens.touchSize).clip(CircleShape).background(tint)
                    .selectable(selected, onClick = { onSelect(index) }, role = Role.Tab).padding(vertical = tokens.gap),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(tokens.gap / 2)) {
                    androidx.compose.material3.BadgedBox(badge = { if (item.unread) com.hlz7.jiuli.ui.UpdateDot() }) {
                        Icon(item.icon, null, Modifier.size(tokens.iconSize), tint = colors.text)
                    }
                    Text(item.label, style = MaterialTheme.typography.labelSmall, color = colors.text)
                }
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 760)
@Composable
fun LiquidGlassPreview() {
    LiquidGlassTheme {
        val tokens = LocalGlassTokens.current
        var selected by remember { mutableIntStateOf(0) }
        var active by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(tokens.outerMargin),
            verticalArrangement = Arrangement.spacedBy(tokens.outerMargin)) {
            Text("JiuLi", style = MaterialTheme.typography.headlineLarge)
            GlassCard {
                Text("你的控制台", style = MaterialTheme.typography.titleLarge)
                Text(if (active) "预览状态：已开启" else "透明磨砂玻璃，文字与内容保持清晰。", color = LocalGlassPalette.current.secondaryText)
                GlassButton(onClick = { active = !active }) {
                    Icon(Icons.Rounded.Terminal, null, Modifier.size(tokens.iconSize))
                    Text("切换预览状态")
                }
            }
        }
        GlassBottomBar(listOf(GlassNavItem("首页", Icons.Rounded.Home), GlassNavItem("终端", Icons.Rounded.Terminal),
            GlassNavItem("设置", Icons.Rounded.Settings)), selected, { selected = it }, Modifier.align(Alignment.BottomCenter))
    }
}
