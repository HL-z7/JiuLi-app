package com.hlz7.jiuli.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class ConsoleStyle(val logSize: Int, val terminalSize: Int?, val logColor: Long) {
    val background get() = Color(logColor.toInt())
    val dark get() = background.luminance() < .38f
}

internal class ConsolePreferences private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("console-display", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(ConsoleStyle(prefs.getInt("logSize", 14).coerceIn(8, 28),
        if (prefs.contains("terminalSize")) prefs.getInt("terminalSize", 14).coerceIn(8, 28) else null,
        prefs.getLong("logColor", BLACK)))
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
    companion object {
        const val BLACK = 0xFF000000L
        @Volatile private var instance: ConsolePreferences? = null
        fun get(context: Context): ConsolePreferences = instance ?: synchronized(this) {
            instance ?: ConsolePreferences(context.applicationContext).also { instance = it }
        }
    }
}

@Composable
internal fun ConsoleColorDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { ConsolePreferences.get(context) }
    val style by prefs.style.collectAsStateWithLifecycle()
    var hex by remember { mutableStateOf("%06X".format(style.logColor and 0xFFFFFF)) }
    val rgb = hex.trim().removePrefix("#").takeIf { it.length == 6 }?.toLongOrNull(16)
    AlertDialog(onDismissRequest = dismiss, title = { Text("日志背景") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("000000" to "黑色", "17212F" to "深蓝", "F4F1EB" to "浅色").forEach { (code, label) ->
                    FilterChip(hex.equals(code, true), { hex = code }, { Text(label) })
                }
            }
            OutlinedTextField(hex, { hex = it.take(7) }, label = { Text("十六进制颜色，例如 #141B26") }, singleLine = true)
            rgb?.let {
                Surface(shape = MaterialTheme.shapes.medium, color = Color((0xFF000000L or it).toInt()), modifier = Modifier.fillMaxWidth()) {
                    Text("21:28:50 INFO  日志预览", Modifier.padding(12.dp),
                        color = if (Color((0xFF000000L or it).toInt()).luminance() < .38f) Color.White else Color.Black)
                }
            }
        }
    }, confirmButton = {
        TextButton({ rgb?.let { prefs.logColor(0xFF000000L or it) }; dismiss() }, enabled = rgb != null) { Text("保存") }
    }, dismissButton = { TextButton(dismiss) { Text("取消") } })
}
