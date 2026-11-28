package com.hlz7.jiuli.ui

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.runtime.InteractiveTerminal
import org.json.JSONObject
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun TerminalScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val terminal = remember { InteractiveTerminal.get(context) }
    val status = remember(terminal) { terminal.state.map { it.copy(transcript = "") }.distinctUntilChanged() }
    val initial = remember(terminal) { terminal.state.value.copy(transcript = "") }
    val state by status.collectAsStateWithLifecycle(initialValue = initial)
    val dark = LocalDarkTheme.current
    val fontSize = LocalAppearance.current.terminalFontSize
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun write(text: String) {
        try { terminal.write(text); error = null } catch (failure: Exception) { error = failure.message }
    }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusPill(if (state.running) "交互会话运行中" else "会话已停止", active = state.running)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = terminal::clear) { Icon(Icons.Rounded.ClearAll, "清空终端显示") }
            FilledTonalButton(onClick = {
                try { if (state.running) terminal.stop() else terminal.start() }
                catch (failure: Exception) { error = failure.message }
            }) { Text(if (state.running) "结束会话" else "新建会话") }
        }
        (error ?: state.error)?.let { ErrorNotice(it, Modifier.padding(horizontal = 14.dp)) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(dark, fontSize) {
                AndroidView(factory = {
                    offlineWeb(it, "terminal", dark, TerminalBridge(terminal, dark, fontSize) { text -> error = text })
                }, onRelease = { it.removeJavascriptInterface("JiuLi"); it.destroy() },
                    modifier = Modifier.fillMaxSize())
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf("Ctrl+C" to "\u0003", "Tab" to "\t", "↑" to "\u001b[A", "↓" to "\u001b[B",
                "←" to "\u001b[D", "→" to "\u001b[C", "Ctrl+D" to "\u0004").forEach { (name, data) ->
                TextButton(onClick = { write(data) }, enabled = state.running) { Text(name) }
            }
        }
        Row(Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 3, enabled = state.running,
                placeholder = { Text("输入文本或命令，发送后回车") })
            FilledIconButton(onClick = { write(input + "\r"); input = "" }, enabled = state.running) {
                Icon(Icons.Rounded.KeyboardReturn, "发送到当前终端")
            }
        }
    }
}

private class TerminalBridge(private val terminal: InteractiveTerminal, private val dark: Boolean, private val fontSize: Int,
                             private val onError: (String) -> Unit) : OfflineBridge {
    private var last = ""
    @JavascriptInterface override fun initial(): String = JSONObject().put("dark", dark).put("fontSize", fontSize).toString()
    @JavascriptInterface override fun failure(message: String) {
        Handler(Looper.getMainLooper()).post { onError("终端视图加载失败：${message.take(200)}") }
    }
    @JavascriptInterface fun output(): String {
        val text = terminal.state.value.transcript
        if (text === last) return """{"reset":false,"data":""}"""
        val reset = !text.startsWith(last)
        val data = if (reset) text else text.substring(last.length)
        last = text
        return JSONObject().put("reset", reset).put("data", data).toString()
    }
    @JavascriptInterface fun input(text: String) {
        try { terminal.write(text) } catch (failure: Exception) {
            Handler(Looper.getMainLooper()).post { onError(failure.message ?: "终端输入失败") }
        }
    }
    @JavascriptInterface fun resize(columns: Int, rows: Int) { terminal.resize(columns, rows) }
}
