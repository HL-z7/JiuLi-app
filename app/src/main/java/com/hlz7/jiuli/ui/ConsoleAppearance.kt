package com.hlz7.jiuli.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class ConsoleStyle(val logSize: Int, val terminalSize: Int?, val logColor: Long, val terminalColor: Long = ConsolePreferences.BLACK) {
    val background get() = Color(logColor.toInt())
    val dark get() = background.luminance() < .179f
}

internal class ConsolePreferences private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("console-display", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(ConsoleStyle(prefs.getInt("logSize", 14).coerceIn(8, 28),
        if (prefs.contains("terminalSize")) prefs.getInt("terminalSize", 14).coerceIn(8, 28) else null,
        prefs.getLong("logColor", BLACK), prefs.getLong("terminalColor", BLACK)))
    val style = mutable.asStateFlow()

    fun logSize(value: Int) {
        val size = value.coerceIn(8, 28)
        prefs.edit().putInt("logSize", size).apply()
        mutable.update { it.copy(logSize = size) }
    }
    fun terminalSize(value: Int) {
        val size = value.coerceIn(8, 28)
        prefs.edit().putInt("terminalSize", size).apply()
        mutable.update { it.copy(terminalSize = size) }
    }
    fun logColor(argb: Long) {
        prefs.edit().putLong("logColor", argb).apply()
        mutable.update { it.copy(logColor = argb) }
    }
    fun terminalColor(argb: Long) {
        prefs.edit().putLong("terminalColor", argb).apply()
        mutable.update { it.copy(terminalColor = argb) }
    }
    companion object {
        const val BLACK = 0xFF000000L
        @Volatile private var instance: ConsolePreferences? = null
        fun get(context: Context): ConsolePreferences = instance ?: synchronized(this) {
            instance ?: ConsolePreferences(context.applicationContext).also { instance = it }
        }
    }
}

@Composable
internal fun ConsoleColorDialog(terminal: Boolean = false, dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { ConsolePreferences.get(context) }
    val style by prefs.style.collectAsStateWithLifecycle()
    val original = if (terminal) style.terminalColor else style.logColor
    val hsv = remember { FloatArray(3).apply { android.graphics.Color.colorToHSV(original.toInt(), this) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var saturation by remember { mutableFloatStateOf(hsv[1]) }
    var brightness by remember { mutableFloatStateOf(hsv[2]) }
    val color = Color.hsv(hue, saturation, brightness)
    val title = if (terminal) "终端背景" else "日志背景"
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Surface(shape = MaterialTheme.shapes.medium, color = color, modifier = Modifier.fillMaxWidth(),
                border = surfaceOutline()) {
                Text(if (terminal) "~/jiuli ❯ node --version" else "21:28:50 INFO  日志预览", Modifier.padding(14.dp),
                    color = if (color.luminance() < .179f) Color.White else Color.Black, fontFamily = FontFamily.Monospace)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                listOf(0xFF000000 to "黑色", 0xFF17212F to "深蓝", 0xFF332542 to "紫灰",
                    0xFF173430 to "墨绿", 0xFFF4F1EB to "暖白").forEach { (argb, label) ->
                    val swatch = Color(argb.toInt())
                    Surface(onClick = {
                        val next = FloatArray(3)
                        android.graphics.Color.colorToHSV(argb.toInt(), next)
                        hue = next[0]; saturation = next[1]; brightness = next[2]
                    }, shape = CircleShape, color = swatch, modifier = Modifier.size(38.dp).semantics { contentDescription = label },
                        border = BorderStroke(if (color.toArgb() == argb.toInt()) 3.dp else 1.dp, MaterialTheme.colorScheme.outline)) {}
                }
            }
            Text("色相", style = MaterialTheme.typography.labelMedium)
            Slider(hue, { hue = it }, valueRange = 0f..359.99f, modifier = Modifier.semantics { contentDescription = "色相" },
                colors = SliderDefaults.colors(thumbColor = Color.hsv(hue, .75f, .92f), activeTrackColor = Color.hsv(hue, .65f, .75f)))
            Text("饱和度", style = MaterialTheme.typography.labelMedium)
            Slider(saturation, { saturation = it }, modifier = Modifier.semantics { contentDescription = "饱和度" })
            Text("亮度", style = MaterialTheme.typography.labelMedium)
            Slider(brightness, { brightness = it }, modifier = Modifier.semantics { contentDescription = "亮度" })
        }
    }, confirmButton = {
        TextButton({
            val argb = color.toArgb().toLong() and 0xFFFFFFFFL
            if (terminal) prefs.terminalColor(argb) else prefs.logColor(argb)
            dismiss()
        }) { Text("保存") }
    }, dismissButton = { TextButton(dismiss) { Text("取消") } })
}
