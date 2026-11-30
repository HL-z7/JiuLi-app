package com.hlz7.jiuli.ui

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hlz7.jiuli.runtime.TerminalRecord
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.TerminalOutputCursor

@Composable
fun TerminalScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val terminal = remember { InteractiveTerminal.get(context) }
    val status = remember(terminal) { terminal.state.map { it.copy(transcript = "", outputOffset = 0) }.distinctUntilChanged() }
    val initial = remember(terminal) { terminal.state.value.copy(transcript = "", outputOffset = 0) }
    val state by status.collectAsStateWithLifecycle(initialValue = initial)
    val dark = LocalDarkTheme.current
    val defaultSize = LocalAppearance.current.terminalFontSize
    val console = remember(context) { ConsolePreferences.get(context) }
    val consoleStyle by console.style.collectAsStateWithLifecycle()
    val fontSize = consoleStyle.terminalSize ?: defaultSize
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var historyOpen by remember { mutableStateOf(false) }
    var records by remember { mutableStateOf<List<TerminalRecord>>(emptyList()) }
    var record by remember { mutableStateOf<TerminalRecord?>(null) }
    var commands by remember { mutableStateOf<List<String>>(emptyList()) }
    var commandIndex by remember { mutableIntStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var pluginManager by remember { mutableStateOf(false) }
    LaunchedEffect(state.opening, state.running) { if (state.running && !state.opening) error = null }
    LaunchedEffect(dark) { selecting = false }
    fun write(text: String): Boolean {
        return try { terminal.write(text); error = null; true } catch (failure: Exception) { error = failure.message; false }
    }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusPill(if (state.closing) "保存与同步中" else if (state.opening) "准备会话中" else if (state.running) "PTY 已连接" else "会话已停止", active = state.running)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { selecting = !selecting; web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode($selecting)", null) }) {
                Icon(Icons.Rounded.ContentCopy, if (selecting) "返回终端输入" else "选择终端文字")
            }
            IconButton(onClick = {
                selecting = false; web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode(false)", null); terminal.clear()
            }) { Icon(Icons.Rounded.ClearAll, "清空终端显示") }
            IconButton(onClick = { scope.launch {
                try { records = withContext(Dispatchers.IO) { terminal.history.list() }; historyOpen = true }
                catch (failure: Exception) { error = failure.message }
            } }) { Icon(Icons.Rounded.History, "终端历史会话") }
            FilledTonalButton(enabled = !state.closing, onClick = {
                try {
                    error = null
                    if (state.running) terminal.stop() else {
                        selecting = false; notice = null
                        web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode(false)", null)
                        terminal.start()
                    }
                }
                catch (failure: Exception) { error = failure.message }
            }) { Text(if (state.running) "结束会话" else "新建会话") }
        }
        (error ?: state.error)?.let { ErrorNotice(it, Modifier.padding(horizontal = 14.dp)) }
        (notice ?: state.notice)?.let { Text(it, Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.labelSmall) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { console.terminalSize(fontSize - 1) }) { Text("A−") }
            Text("$fontSize sp", style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { console.terminalSize(fontSize + 1) }) { Text("A+") }
            TextButton(onClick = { console.terminalSize(14) }) { Text("重置") }
            TextButton(onClick = { scope.launch { RuntimeManager.get(context).syncWorkspace() } }, enabled = !state.running && !state.closing) { Text("同步共享目录") }
            TextButton(onClick = { selecting = !selecting; web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode($selecting)", null) }) { Text(if (selecting) "返回终端" else "选择复制") }
            if (selecting) {
                TextButton(onClick = { web?.evaluateJavascript("window.JiuLiTerminal?.copySelection()", null) }) { Text("复制选中") }
                TextButton(onClick = { web?.evaluateJavascript("window.JiuLiTerminal?.selectAll()", null) }) { Text("全选") }
            }
            TextButton(onClick = { web?.evaluateJavascript("window.JiuLiTerminal?.bottom()", null) }) { Text("回到底部") }
            TextButton(onClick = { pluginManager = true }) { Text("插件安装与更新") }
        }
        Surface(Modifier.weight(1f).fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface, border = surfaceOutline()) {
            key(dark) {
                AndroidView(factory = {
                    offlineWeb(it, "terminal", dark, TerminalBridge(terminal, dark, fontSize,
                        { text -> error = text }, { text -> notice = text }, { text ->
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("终端选中内容", text.take(200_000)))
                            notice = if (text.length > 200_000) "已复制前 200000 个字符；选中内容过长，请分段复制"
                                else "已复制选中的终端内容"
                        })).also { web = it; it.tag = fontSize }
                }, update = {
                    if (it.tag != fontSize) { it.tag = fontSize; it.evaluateJavascript("window.JiuLiTerminal?.setFontSize($fontSize)", null) }
                }, onRelease = { it.removeJavascriptInterface("JiuLi"); it.destroy(); if (web === it) web = null },
                    modifier = Modifier.fillMaxSize())
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf("Ctrl+C" to "\u0003", "Tab" to "\t", "↑" to "\u001b[A", "↓" to "\u001b[B",
                "←" to "\u001b[D", "→" to "\u001b[C", "Ctrl+D" to "\u0004").forEach { (name, data) ->
                TextButton(onClick = { write(data) }, enabled = state.running) { Text(name) }
            }
            TextButton(onClick = {
                if (commands.isNotEmpty()) { commandIndex = (commandIndex - 1).coerceAtLeast(0); input = commands[commandIndex] }
            }) { Text("历史输入") }
        }
        Row(Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 3, enabled = state.running,
                placeholder = { Text("输入文本或命令，发送后回车") })
            FilledIconButton(onClick = { if (write(input + "\r")) {
                if (input.isNotBlank()) commands = (commands + input).takeLast(100)
                commandIndex = commands.size; input = ""
            } }, enabled = state.running) {
                Icon(Icons.Rounded.KeyboardReturn, "发送到当前终端")
            }
        }
    }
    if (historyOpen) Dialog({ historyOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().then(entranceMotion("terminal-history", panel = true))) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                WorkspaceHeader("终端会话记录", "最多保留 20 次 · 本机加密存储") {
                    IconButton(onClick = { historyOpen = false }) { Icon(Icons.Rounded.Close, "关闭历史会话") }
                }
                if (records.isEmpty()) Text("暂无历史会话")
                LazyColumn(Modifier.weight(1f)) {
                    items(records, key = { it.id }) { entry ->
                        ListItem(headlineContent = { Text(formatTime(entry.startedAt, "MM-dd HH:mm:ss")) },
                            supportingContent = { Text(if (entry.endedAt == 0L) "运行中或异常中断的快照" else "退出码 ${entry.exitCode ?: "已停止"}") },
                            trailingContent = { Row {
                                TextButton(onClick = { record = entry }) { Text("查看") }
                                IconButton(onClick = { scope.launch {
                                    withContext(Dispatchers.IO) { terminal.history.delete(entry.id) }
                                    records = records.filterNot { it.id == entry.id }
                                } }, enabled = entry.id != state.sessionId || !state.running) { Icon(Icons.Rounded.DeleteOutline, "删除会话记录") }
                            } })
                    }
                }
            }
        }
    }
    record?.let { entry ->
        Dialog({ record = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().then(entranceMotion("terminal-transcript", panel = true))) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                    WorkspaceHeader("历史终端输出") { IconButton(onClick = { record = null }) { Icon(Icons.Rounded.Close, "关闭输出") } }
                    LazyColumn { item { SelectionContainer { Text(entry.transcript, fontFamily = FontFamily.Monospace, fontSize = fontSize.sp) } } }
                }
            }
        }
    }
    if (pluginManager) ManagementScreen(RuntimeManager.get(context), com.hlz7.jiuli.protocol.ProtocolController.get(context),
        ManagementTab.PLUGINS) { pluginManager = false }
}

private class TerminalBridge(private val terminal: InteractiveTerminal, private val dark: Boolean, private val fontSize: Int,
                             private val onError: (String) -> Unit, private val onNotice: (String) -> Unit,
                             private val onCopy: (String) -> Unit) : OfflineBridge {
    private val cursor = TerminalOutputCursor()
    private var directoryHint = false
    @JavascriptInterface override fun initial(): String = JSONObject().put("dark", dark).put("fontSize", fontSize).toString()
    @JavascriptInterface override fun failure(message: String) {
        Handler(Looper.getMainLooper()).post { onError("终端视图加载失败：${message.take(200)}") }
    }
    @JavascriptInterface fun output(): String {
        val state = terminal.state.value
        val text = state.transcript
        val delta = cursor.read(state)
        if (!directoryHint && text.contains("already exists") && text.contains("not an empty")) {
            directoryHint = true
            Handler(Looper.getMainLooper()).post {
                onNotice("目标插件目录已存在。已有 Git 仓库请更新；共享副本缺少 .git 时，可到「插件安装与更新」勾选保留旧目录后重新安装。")
            }
        }
        return JSONObject().put("reset", delta.reset).put("data", delta.data).toString()
    }
    @JavascriptInterface fun input(text: String) {
        try { terminal.write(text) } catch (failure: Exception) {
            Handler(Looper.getMainLooper()).post { onError(failure.message ?: "终端输入失败") }
        }
    }
    @JavascriptInterface fun resize(columns: Int, rows: Int) { terminal.resize(columns, rows) }
    @JavascriptInterface fun notice(text: String) { Handler(Looper.getMainLooper()).post { onNotice(text.take(300)) } }
    @JavascriptInterface fun copy(text: String) { Handler(Looper.getMainLooper()).post { onCopy(text) } }
}
