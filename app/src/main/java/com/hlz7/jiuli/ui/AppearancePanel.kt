package com.hlz7.jiuli.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun AppearancePanel(appearance: Appearance, onChange: (Appearance) -> Unit) {
    val context = LocalContext.current
    var colorPicker by remember { mutableStateOf(false) }
    var colorText by remember { mutableStateOf("") }
    var colorError by remember { mutableStateOf<String?>(null) }
    var previewSplash by remember { mutableStateOf(false) }
    val splashPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) context.startActivity(Intent(context, BackgroundCropActivity::class.java).setData(uri)
            .putExtra("image", uri.toString()).putExtra("splash", true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) context.startActivity(Intent(context, BackgroundCropActivity::class.java).setData(uri).putExtra("image", uri.toString())
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    Panel {
        SectionHeading("界面主题", "玻璃透视与温暖纸感，两套独立配色")
        ThemeDesign.entries.forEach { design ->
            Surface(onClick = {
                onChange(appearance.copy(design = design, glassEnabled = design == ThemeDesign.GLASS,
                    theme = if (design == ThemeDesign.WARM) ThemeMode.LIGHT else appearance.theme,
                    accentArgb = if (design == ThemeDesign.WARM) 0xFF0878C1 else 0xFF5261C9))
            }, shape = RoundedCornerShape(16.dp),
                color = if (appearance.design == design) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (design == ThemeDesign.GLASS) Icons.Rounded.BlurOn else Icons.Rounded.WbSunny, null)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(design.label, style = MaterialTheme.typography.titleSmall)
                        Text(if (design == ThemeDesign.WARM) "米色画布 · 白色卡片 · 清爽蓝色重点" else "背景透视 · 柔和磨砂 · 悬浮导航", style = MaterialTheme.typography.bodySmall)
                    }
                    if (appearance.design == design) Icon(Icons.Rounded.CheckCircle, "当前主题", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    Panel {
        SectionHeading("开屏与品牌", "九曜图标 · 独立背景 · 淡入上浮与渐隐衔接")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("显示开屏动画", Modifier.weight(1f))
            Switch(appearance.splashEnabled, { onChange(appearance.copy(splashEnabled = it)) })
        }
        Text("减少动效时跳过开屏；切回后台不会重复播放。", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { splashPicker.launch("image/*") }) { Text("裁剪开屏背景") }
            TextButton(onClick = { previewSplash = true }) { Text("预览") }
            if (appearance.splashBackgroundName != null) TextButton(onClick = { onChange(appearance.copy(splashBackgroundName = null)) }) { Text("重置") }
        }
    }
    if (previewSplash) androidx.compose.ui.window.Dialog({ previewSplash = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        LaunchArtwork(appearance) { previewSplash = false }
    }
    Panel {
        SectionHeading("液态玻璃与自定义背景", "主题设置保存在这台设备")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("磨砂透明玻璃", style = MaterialTheme.typography.titleSmall)
                Text("背景采样 · 高光边缘 · 悬浮底栏", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(appearance.glassEnabled, { onChange(appearance.copy(glassEnabled = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(32.dp).background(Color(appearance.accentArgb.toInt()), CircleShape))
            Column(Modifier.weight(1f)) {
                Text("自定义强调色", style = MaterialTheme.typography.titleSmall)
                Text("#%06X".format(appearance.accentArgb and 0xFFFFFF), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = {
                colorText = "%06X".format(appearance.accentArgb and 0xFFFFFF); colorError = null; colorPicker = true
            }) { Text("配色") }
        }
        if (appearance.glassEnabled) {
            var opacity by remember(appearance.glassOpacity) { mutableFloatStateOf(appearance.glassOpacity) }
            var blur by remember(appearance.blurRadius) { mutableFloatStateOf(appearance.blurRadius) }
            Text("玻璃不透明度 ${(opacity * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
            Slider(opacity, { opacity = it }, valueRange = 0.25f..0.9f,
                onValueChangeFinished = { onChange(appearance.copy(glassOpacity = opacity)) })
            Text("磨砂半径 ${blur.roundToInt()} dp", style = MaterialTheme.typography.bodySmall)
            Slider(blur, { blur = it }, valueRange = 0f..32f, steps = 31,
                onValueChangeFinished = { onChange(appearance.copy(blurRadius = blur)) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { picker.launch("image/*") }) {
                Icon(Icons.Rounded.Crop, null, Modifier.size(18.dp)); Spacer(Modifier.width(7.dp)); Text("选择并裁剪背景")
            }
            if (appearance.backgroundName != null) TextButton(onClick = { onChange(appearance.copy(backgroundName = null)) }) { Text("重置") }
        }
        if (appearance.backgroundName != null) {
            var strength by remember(appearance.backgroundStrength) { mutableFloatStateOf(appearance.backgroundStrength) }
            Text("背景图片强度 ${(strength * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
            Slider(strength, { strength = it }, valueRange = 0f..0.6f,
                onValueChangeFinished = { onChange(appearance.copy(backgroundStrength = strength)) })
        }
    }
    if (colorPicker) AlertDialog(onDismissRequest = { colorPicker = false }, title = { Text("自定义主题配色") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val value = colorText.removePrefix("#").toLongOrNull(16)?.takeIf { colorText.removePrefix("#").length == 6 }
            Box(Modifier.fillMaxWidth().height(54.dp).background(if (value != null) Color((0xFF000000L or value).toInt()) else MaterialTheme.colorScheme.surfaceContainer))
            OutlinedTextField(colorText, { colorText = it; colorError = null }, label = { Text("六位十六进制颜色") }, prefix = { Text("#") }, singleLine = true)
            listOf("红" to 16, "绿" to 8, "蓝" to 0).forEach { (title, shift) ->
                val base = value ?: 0x5261C9
                Text(title, style = MaterialTheme.typography.labelMedium)
                Slider(((base shr shift) and 255).toFloat(), { component ->
                    val next = (base and (255L shl shift).inv()) or (component.roundToInt().toLong() shl shift)
                    colorText = "%06X".format(next)
                }, valueRange = 0f..255f)
            }
            colorError?.let { ErrorNotice(it) }
        }
    }, confirmButton = { TextButton(onClick = {
        val value = colorText.removePrefix("#").toLongOrNull(16)
        if (value == null || colorText.removePrefix("#").length != 6) colorError = "请输入六位颜色，例如 5261C9"
        else { onChange(appearance.copy(accentArgb = 0xFF000000L or value)); colorPicker = false }
    }) { Text("应用配色") } },
        dismissButton = { TextButton(onClick = { colorPicker = false }) { Text("取消") } })
}
