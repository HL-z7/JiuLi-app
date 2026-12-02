package com.hlz7.jiuli.ui

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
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
    val defaultSize = LocalAppearance.current.terminalFontSize
    val console = remember(context) { ConsolePreferences.get(context) }
    val consoleStyle by console.style.collectAsStateWithLifecycle()
    val fontSize = consoleStyle.terminalSize ?: defaultSize
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    val visibleFontSize = if (keyboard) fontSize.coerceAtLeast(14) else fontSize
    // WebView's CSS pixel is one dp. Convert Compose's actual scaled text size once.
    val terminalCssSize = with(density) { visibleFontSize.sp.toPx() / density.density }.coerceIn(8f, 64f)
    val navigationBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val floatingNavigation = (LocalNavigationClearance.current - navigationBottom).coerceAtLeast(0.dp)
    val background = Color(consoleStyle.terminalColor.toInt())
    val dark = background.luminance() < .179f
    val backgroundHex = "#%06X".format(consoleStyle.terminalColor and 0xFFFFFF)
    var input by rememberSaveable { mutableStateOf("") }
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
    var colorDialog by remember { mutableStateOf(false) }
    var rendererLost by remember { mutableStateOf(false) }
    val acceptsInput = state.running && !state.opening && !state.closing
    LaunchedEffect(state.opening, state.running) { if (state.running && !state.opening) error = null }
    fun write(text: String): Boolean {
        return try { terminal.write(text); error = null; true } catch (failure: Exception) { error = failure.message; false }
    }
    fun send() {
        if (!acceptsInput || !write(input + "\r")) return
        if (input.isNotBlank()) commands = (commands + input).takeLast(100)
        commandIndex = commands.size
        input = ""
    }
    fun toggleSelection() {
        selecting = !selecting
        web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode($selecting)", null)
    }
    fun openHistory() {
        scope.launch {
            try { records = withContext(Dispatchers.IO) { terminal.history.list() }; historyOpen = true }
            catch (failure: Exception) { error = failure.message }
        }
    }
    fun changeSession() {
        try {
            error = null
            if (state.running) terminal.stop() else {
                selecting = false; notice = null
                web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode(false)", null)
                terminal.start()
            }
        } catch (failure: Exception) { error = failure.message }
    }
    val tools = buildList {
        add(TerminalTool(if (state.running) "结束会话" else "新建会话", !state.closing) { changeSession() })
        add(TerminalTool("终端历史会话") { openHistory() })
        add(TerminalTool(if (selecting) "返回终端输入" else "选择终端文字") { toggleSelection() })
        if (selecting) {
            add(TerminalTool("复制选中") { web?.evaluateJavascript("window.JiuLiTerminal?.copySelection()", null) })
            add(TerminalTool("全选终端输出") { web?.evaluateJavascript("window.JiuLiTerminal?.selectAll()", null) })
        }
        add(TerminalTool("放大终端字号", visibleFontSize < 28) { console.terminalSize(visibleFontSize + 1) })
        add(TerminalTool("缩小终端字号", visibleFontSize > (if (keyboard) 14 else 8)) {
            console.terminalSize(visibleFontSize - 1)
        })
        add(TerminalTool("回到底部") { web?.evaluateJavascript("window.JiuLiTerminal?.bottom()", null) })
        add(TerminalTool("终端背景") { colorDialog = true })
        add(TerminalTool("清空终端显示") {
            selecting = false
            web?.evaluateJavascript("window.JiuLiTerminal?.selectionMode(false)", null)
            terminal.clear()
        })
        add(TerminalTool("同步共享目录", !state.running && !state.closing) {
            scope.launch { RuntimeManager.get(context).syncWorkspace() }
        })
        add(TerminalTool("插件安装与更新") { pluginManager = true })
    }
    BoxWithConstraints(modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
        .padding(bottom = floatingNavigation)) {
        val compact = keyboard || maxHeight < 400.dp
        val showKeys = maxHeight >= 200.dp
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)) {
                    if (showKeys) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                            listOf("Ctrl+C" to "\u0003", "Tab" to "\t", "↑" to "\u001b[A", "↓" to "\u001b[B",
                                "←" to "\u001b[D", "→" to "\u001b[C", "Ctrl+D" to "\u0004").forEach { (name, data) ->
                                TerminalKey(name, acceptsInput) { write(data) }
                            }
                            TerminalKey("历史输入", commands.isNotEmpty() && acceptsInput) {
                                commandIndex = (commandIndex - 1).coerceAtLeast(0)
                                input = commands[commandIndex]
                            }
                        }
                        if (compact) TerminalToolsButton(tools)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (!showKeys && compact) TerminalToolsButton(tools)
                        TerminalCommandInput(input, { input = it }, acceptsInput, Modifier.weight(1f)) { send() }
                        FilledIconButton(onClick = { send() }, enabled = acceptsInput, modifier = Modifier.size(46.dp)) {
                            Icon(Icons.Rounded.KeyboardReturn, "发送到当前终端")
                        }
                    }
                }
            },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).clipToBounds(),
                verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 8.dp)) {
                if (!compact) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val label = if (state.closing) "保存与同步中" else if (state.opening) "准备会话中"
                        else if (state.running) "PTY 已连接" else "会话已停止"
                    AnimatedContent(label, label = "terminal-status") { StatusPill(it, active = it == "PTY 已连接") }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { toggleSelection() }) {
                        Icon(Icons.Rounded.ContentCopy, if (selecting) "返回终端输入" else "选择终端文字")
                    }
                    TerminalToolsButton(tools)
                    IconButton(onClick = { openHistory() }) { Icon(Icons.Rounded.History, "终端历史会话") }
                    FilledTonalButton(enabled = !state.closing, onClick = { changeSession() }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(if (state.running) "结束会话" else "新建会话", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                val errorText = error ?: state.error
                if (errorText != null) Text(errorText, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (!compact && errorText == null) AnimatedVisibility(notice != null || state.notice != null) {
                    Text(notice ?: state.notice.orEmpty(), Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!compact) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { console.terminalSize(fontSize - 1) }) { Text("A−") }
                    Text("$fontSize sp", style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = { console.terminalSize(fontSize + 1) }) { Text("A+") }
                    TextButton(onClick = { console.terminalSize(14) }) { Text("重置") }
                    IconButton(onClick = { colorDialog = true }) { Icon(Icons.Rounded.Palette, "自定义终端背景") }
                    if (selecting) {
                        TextButton(onClick = { web?.evaluateJavascript("window.JiuLiTerminal?.copySelection()", null) }) { Text("复制选中") }
                        TextButton(onClick = { web?.evaluateJavascript("window.JiuLiTerminal?.selectAll()", null) }) { Text("全选") }
                    }
                    TextButton(onClick = { web?.evaluateJavascript("window.JiuLiTerminal?.bottom()", null) }) { Text("回到底部") }
                }
                Surface(Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                    shape = MaterialTheme.shapes.large, color = background, border = surfaceOutline()) {
                    if (rendererLost) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("终端渲染已断开，后台会话和输出仍保留。", color = if (dark) Color.White else Color.Black)
                        Button({ rendererLost = false; selecting = false; error = null }) { Text("恢复终端画面") }
                    } else AndroidView(factory = {
                        offlineWeb(it, "terminal", dark, TerminalBridge(terminal, console, terminalCssSize,
                            { text -> error = text }, { text -> notice = text }, { text ->
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("终端选中内容", text.take(200_000)))
                                notice = if (text.length > 200_000) "已复制前 200000 个字符；选中内容过长，请分段复制"
                                    else "已复制选中的终端内容"
                            }, { rendererLost = true }), backgroundHex).also { web = it }
                    }, update = {
                        val appearance = Triple(terminalCssSize, backgroundHex, dark)
                        val previous = it.tag as? Triple<*, *, *>
                        if (previous?.first != terminalCssSize) {
                            it.evaluateJavascript("window.JiuLiTerminal?.setFontSize($terminalCssSize)", null)
                        }
                        if (previous?.second != backgroundHex || previous.third != dark) {
                            it.setBackgroundColor(android.graphics.Color.parseColor(backgroundHex))
                            it.evaluateJavascript("window.JiuLiTerminal?.setAppearance('$backgroundHex',$dark)", null)
                        }
                        it.tag = appearance
                    }, onRelease = { it.removeJavascriptInterface("JiuLi"); it.destroy(); if (web === it) web = null },
                        modifier = Modifier.fillMaxSize().clipToBounds())
                }
            }
        }
    }
    if (colorDialog) ConsoleColorDialog(terminal = true) { colorDialog = false }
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
                    val lines = remember(entry.id, entry.transcript) { entry.transcript.lineSequence()
                        .flatMap { line -> if (line.isEmpty()) sequenceOf("") else line.chunked(2048).asSequence() }.toList() }
                    SelectionContainer {
                        LazyColumn {
                            items(lines) { line -> Text(line, fontFamily = FontFamily.Monospace, fontSize = fontSize.sp) }
                        }
                    }
                }
            }
        }
    }
    if (pluginManager) ManagementScreen(RuntimeManager.get(context), com.hlz7.jiuli.protocol.ProtocolController.get(context),
        ManagementTab.PLUGINS) { pluginManager = false }
}

private data class TerminalTool(val label: String, val enabled: Boolean = true, val run: () -> Unit)

@Composable
private fun TerminalToolsButton(actions: List<TerminalTool>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) { Icon(Icons.Rounded.MoreVert, "终端工具") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            for (item in actions) DropdownMenuItem(text = { Text(item.label) }, enabled = item.enabled, onClick = {
                expanded = false
                item.run()
            })
        }
    }
}

@Composable
private fun TerminalKey(label: String, enabled: Boolean, click: () -> Unit) {
    TextButton(click, modifier = Modifier.height(40.dp), enabled = enabled, contentPadding = PaddingValues(horizontal = 9.dp)) {
        Text(label, maxLines = 1)
    }
}

@Composable
private fun TerminalCommandInput(value: String, change: (String) -> Unit, enabled: Boolean, modifier: Modifier, send: () -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
        border = surfaceOutline()) {
        BasicTextField(value, change, Modifier.fillMaxWidth().heightIn(min = 46.dp), singleLine = true, enabled = enabled,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
                imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(if (enabled) "输入文本或命令" else "新建会话后可输入",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    field()
                }
            })
    }
}

private class TerminalBridge(private val terminal: InteractiveTerminal, private val console: ConsolePreferences, private val fontSize: Float,
                             private val onError: (String) -> Unit, private val onNotice: (String) -> Unit,
                             private val onCopy: (String) -> Unit, private val onRendererLost: () -> Unit) : OfflineBridge {
    private val cursor = TerminalOutputCursor()
    private var directoryHint = false
    private var recentOutput = ""
    @JavascriptInterface override fun initial(): String {
        val style = console.style.value
        val background = style.terminalColor
        return JSONObject().put("dark", Color(background.toInt()).luminance() < .179f)
            .put("background", "#%06X".format(background and 0xFFFFFF))
            .put("fontSize", fontSize).toString()
    }
    @JavascriptInterface override fun failure(message: String) {
        Handler(Looper.getMainLooper()).post { onError("终端视图加载失败：${message.take(200)}") }
    }
    override fun rendererGone() { onRendererLost() }
    @JavascriptInterface fun output(): String {
        val state = terminal.state.value
        val delta = cursor.read(state, chunkSize = 32_768)
        if (delta.reset) { directoryHint = false; recentOutput = "" }
        val text = recentOutput + delta.data
        recentOutput = text.takeLast(256)
        if (!directoryHint && text.contains("already exists") && text.contains("not an empty")) {
            directoryHint = true
            Handler(Looper.getMainLooper()).post {
                onNotice("目标插件目录已存在。已有 Git 仓库请更新；共享副本缺少 .git 时，可到「插件安装与更新」勾选保留旧目录后重新安装。")
            }
        }
        return JSONObject().put("reset", delta.reset).put("data", delta.data).put("more", delta.more).toString()
    }
    @JavascriptInterface fun resize(columns: Int, rows: Int) { terminal.resize(columns, rows) }
    @JavascriptInterface fun notice(text: String) { Handler(Looper.getMainLooper()).post { onNotice(text.take(300)) } }
    @JavascriptInterface fun copy(text: String) { Handler(Looper.getMainLooper()).post { onCopy(text) } }
}
