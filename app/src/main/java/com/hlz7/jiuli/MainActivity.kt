package com.hlz7.jiuli

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.RuntimeService
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.protocol.ProtocolConfig
import com.hlz7.jiuli.protocol.ProtocolKind
import com.hlz7.jiuli.protocol.ProtocolUiState
import com.hlz7.jiuli.protocol.ChatSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Ink = Color(0xFF101925)
private val Muted = Color(0xFF758396)
private val Teal = Color(0xFF14B8A6)
private val Canvas = Color(0xFFF4F7FA)

class MainActivity : ComponentActivity() {
    private lateinit var runtime: RuntimeManager
    private lateinit var protocols: ProtocolController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runtime = RuntimeManager.get(applicationContext)
        protocols = ProtocolController.get(applicationContext)
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(
                primary = Teal, onPrimary = Color.White, background = Canvas, surface = Color.White,
                onSurface = Ink, secondary = Color(0xFF597C92)
            )) {
                JiuLiApp(
                    runtime = runtime,
                    protocols = protocols,
                    onInstall = { RuntimeService.request(this, RuntimeService.ACTION_INSTALL) },
                    onStart = { RuntimeService.request(this, RuntimeService.ACTION_START) },
                    onStop = { RuntimeService.request(this, RuntimeService.ACTION_STOP) }
                )
            }
        }
    }
}

private enum class Page(val title: String, val icon: ImageVector) {
    HOME("仪表盘", Icons.Rounded.Home), MESSAGE("消息", Icons.Rounded.ChatBubbleOutline),
    ENV("环境", Icons.Rounded.Terminal), SETTINGS("设置", Icons.Rounded.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JiuLiApp(runtime: RuntimeManager, protocols: ProtocolController, onInstall: () -> Unit, onStart: () -> Unit, onStop: () -> Unit) {
    var page by remember { mutableStateOf(Page.HOME) }
    val state by runtime.state.collectAsState()
    val protocolState by protocols.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val workspacePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val previousTree = runtime.workspaceTreeUri()
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                scope.launch {
                    try {
                        runtime.setWorkspaceTree(uri)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (previousTree != uri) runCatching {
                            context.contentResolver.releasePersistableUriPermission(uri,
                                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        }
                        runtime.reportWorkspaceError(error.message ?: "无法授权所选文件夹")
                    }
                }
            } catch (error: Exception) {
                runtime.reportWorkspaceError(error.message ?: "无法保存文件夹授权")
            }
        }
    }
    Scaffold(
        containerColor = Canvas,
        topBar = { TopAppBar(title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Surface(color = Ink, shape = RoundedCornerShape(12.dp)) {
                    Text("JL", Modifier.padding(horizontal = 9.dp, vertical = 6.dp), color = Color(0xFF71E2D2), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("JIULI CONSOLE", fontSize = 10.sp, letterSpacing = 1.4.sp, color = Teal, fontWeight = FontWeight.Bold)
                    Text(page.title, fontWeight = FontWeight.Bold, color = Ink, fontSize = 18.sp)
                }
            }
        }) },
        bottomBar = { NavigationBar(containerColor = Color.White, tonalElevation = 10.dp) {
            Page.entries.forEach { item -> NavigationBarItem(
                selected = page == item, onClick = { page = item }, icon = { Icon(item.icon, null) },
                label = { Text(item.title, fontWeight = if (page == item) FontWeight.SemiBold else FontWeight.Normal) },
                alwaysShowLabel = true
            ) }
        } }
    ) { insets ->
        AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                (fadeIn(tween(220)) + slideInHorizontally(tween(280)) { direction * it / 12 }) togetherWith
                    (fadeOut(tween(150)) + slideOutHorizontally(tween(220)) { -direction * it / 16 })
            },
            label = "main-page-transition"
        ) { targetPage ->
            when (targetPage) {
                Page.HOME -> HomePage(state.installed, state.running, state.phase, state.progress, onInstall, onStart, onStop,
                    onOpenEnvironment = { page = Page.ENV }, onOpenMessages = { page = Page.MESSAGE }, modifier = Modifier.padding(insets))
                Page.ENV -> Column(Modifier.padding(insets).fillMaxSize()) {
                    RuntimeActions(runtime, state.busy, state.running, state.installed)
                    EnvironmentPage(state.phase, state.progress, state.installed, state.running, state.busy, state.logs, state.error,
                        onInstall, onStart, onStop, modifier = Modifier.weight(1f))
                }
                Page.MESSAGE -> MessagesPage(protocolState, protocols, modifier = Modifier.padding(insets))
                Page.SETTINGS -> SettingsPage(protocolState, state.heapMb, state.workspaceName, state.workspaceStatus, state.error,
                    syncEnabled = state.installed && !state.running && !state.busy,
                    workspaceEditable = !state.running && !state.busy,
                    onOpenMessages = { page = Page.MESSAGE }, onHeapChange = { runtime.setHeap(it) },
                    onPickWorkspace = { workspacePicker.launch(null) }, onClearWorkspace = { scope.launch {
                        try { runtime.setWorkspaceTree(null) }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (error: Exception) { runtime.reportWorkspaceError(error.message ?: "取消共享文件夹失败") }
                    } },
                    onSyncWorkspace = { scope.launch { runtime.syncWorkspace() } }, modifier = Modifier.padding(insets))
            }
        }
    }
}

@Composable
private fun HomePage(installed: Boolean, running: Boolean, phase: String, progress: Float, onInstall: () -> Unit,
                     onStart: () -> Unit, onStop: () -> Unit, onOpenEnvironment: () -> Unit,
                     onOpenMessages: () -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Spacer(Modifier.height(4.dp))
            SectionTitle("控制台", "机器人运行状态与常用操作")
        }
        item { HeroCard(running, installed) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCard("服务状态", if (running) "正在运行" else "已停止", if (running) Teal else Muted, Modifier.weight(1f))
                MetricCard("运行环境", if (installed) "已就绪" else "待安装", if (installed) Teal else Muted, Modifier.weight(1f))
            }
        }
        item {
            SectionTitle("快捷操作", "一键管理本机运行环境")
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(color = Color(0xFFEAF6F4), shape = RoundedCornerShape(13.dp)) {
                            Icon(Icons.Rounded.Terminal, null, Modifier.padding(10.dp), tint = Teal)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("运行环境", fontWeight = FontWeight.Bold, color = Ink)
                            Text(if (phase.isBlank()) "下载与安装由你手动触发" else "$phase · ${(progress * 100).toInt()}%", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = onOpenEnvironment, modifier = Modifier.weight(1f)) { Text(if (installed) "管理环境" else "安装环境") }
                        Button(onClick = if (running) onStop else onStart, enabled = installed, modifier = Modifier.weight(1f)) {
                            Text(if (running) "停止机器人" else "启动机器人")
                        }
                    }
                }
            }
        }
        item { FeatureCard("消息中心", "统一查看和发送协议会话", "打开", onOpenMessages) }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
private fun HeroCard(running: Boolean, installed: Boolean) {
    val statusTint by androidx.compose.animation.animateColorAsState(
        if (running) Color(0xFF68E4D3) else Color(0xFFFFD08A), label = "hero-status-color"
    )
    Card(shape = RoundedCornerShape(28.dp), elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)) {
        Column(
            Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF142433), Color(0xFF1C3B4C), Color(0xFF17665F))))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = Color(0x30FFFFFF), shape = RoundedCornerShape(14.dp)) {
                    Text("JL", Modifier.padding(horizontal = 13.dp, vertical = 10.dp), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("JIULI BOT", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text("安卓原生控制台", color = Color(0xFFC2D3D8), fontSize = 12.sp)
                }
                Surface(color = Color(0x25FFFFFF), shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).background(statusTint, CircleShape))
                        Text(if (running) "运行中" else "已停止", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (running) "机器人正在运行" else "让管理更简单", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text(if (installed) "环境已准备好，你可以启动服务或管理消息。" else "先安装独立运行环境，再启动你的 JiuLi 服务。",
                    color = Color(0xFFD2E0E3), fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Card(modifier.animateContentSize(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(label, color = Muted, fontSize = 13.sp)
            Text(value, color = tint, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@Composable
private fun EnvironmentPage(phase: String, progress: Float, installed: Boolean, running: Boolean, busy: Boolean, logs: List<String>, error: String?,
                            onInstall: () -> Unit, onStart: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val animatedProgress by androidx.compose.animation.core.animateFloatAsState(progress.coerceIn(0f, 1f), label = "runtime-progress")
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { SectionTitle("运行环境", "单独管理 JiuLi 所需 Linux 与 Node.js 环境") }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("Ubuntu / Node.js / pnpm", fontWeight = FontWeight.Bold, color = Ink); Text(if (installed) "环境已验证" else "尚未初始化", color = Muted, fontSize = 13.sp) }
                        if (busy) CircularProgressIndicator(progress = { animatedProgress }, color = Teal)
                    }
                    if (phase.isNotBlank()) Text("$phase · ${(animatedProgress * 100).toInt()}%", color = Teal, fontSize = 13.sp)
                    if (error != null) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onInstall, enabled = !installed && !busy, modifier = Modifier.weight(1f)) { Text(if (installed) "已安装" else "安装环境") }
                        if (running) OutlinedButton(onClick = onStop, modifier = Modifier.weight(1f)) { Text("停止") }
                        else FilledTonalButton(onClick = onStart, enabled = installed, modifier = Modifier.weight(1f)) { Text("启动") }
                    }
                }
            }
        }
        item {
            val logScroll = rememberScrollState()
            var follow by remember { mutableStateOf(true) }
            LaunchedEffect(logs.lastOrNull(), logScroll.maxValue, follow) {
                if (follow) logScroll.scrollTo(logScroll.maxValue)
            }
            SectionTitle("终端日志", "最近 600 行 · 长按选择和复制")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = follow, onCheckedChange = { follow = it })
                Text("跟随最新日志", color = Muted, fontSize = 12.sp)
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111923)), shape = RoundedCornerShape(16.dp)) {
                SelectionContainer {
                    Column(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp).verticalScroll(logScroll).padding(14.dp)) {
                        logs.ifEmpty { listOf("等待运行环境操作…") }.forEach { line ->
                            Text(line, color = Color(0xFFB7CDD1), fontSize = 11.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun RuntimeActions(runtime: RuntimeManager, busy: Boolean, running: Boolean, installed: Boolean) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var terminal by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (busy) TextButton(onClick = { runtime.cancelInstall() }) { Text("取消安装") }
        TextButton(onClick = { terminal = true }, enabled = installed && !busy) { Text("终端命令") }
        TextButton(onClick = {
            RuntimeService.request(context, RuntimeService.ACTION_RESTART)
        }, enabled = running && !busy) { Text("重启") }
        TextButton(onClick = runtime::clearLogs) { Text("清空日志") }
    }
    if (terminal) AlertDialog(onDismissRequest = { terminal = false }, title = { Text("运行终端命令") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("在应用私有 Linux 环境的 JiuLi 目录运行。命令拥有该环境的完整权限，请仅执行可信命令。超时为 3 分钟。", fontSize = 12.sp)
            OutlinedTextField(command, { command = it }, label = { Text("Shell 命令") })
        }
    }, confirmButton = { TextButton(enabled = command.isNotBlank(), onClick = {
        terminal = false; scope.launch { runtime.command(command) }
    }) { Text("确认执行") } }, dismissButton = { TextButton(onClick = { terminal = false }) { Text("取消") } })
}

@Composable
private fun MessagesPage(state: ProtocolUiState, controller: ProtocolController, modifier: Modifier = Modifier) {
    var showAdd by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    var sessionQuery by remember { mutableStateOf("") }
    var confirmClearSession by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var visibleSessions by remember(state.historyProfileKey) { mutableStateOf(state.sessions) }
    LaunchedEffect(sessionQuery, state.historyProfileKey, state.sessions) {
        val query = sessionQuery.trim()
        if (query.isEmpty()) {
            visibleSessions = state.sessions
        } else {
            delay(250)
            visibleSessions = controller.searchSessions(query)
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { SectionTitle("消息收发", "统一消息模型 · OneBot 11 / NapCat / icqq-web") }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("协议连接", fontWeight = FontWeight.Bold, color = Ink)
                    Text("当前：${state.status}${state.error?.let { " · $it" }.orEmpty()}", color = if (state.error == null) Muted else MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    state.configs.forEachIndexed { index, config ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${config.kind.label} · ${config.baseUrl}", fontSize = 12.sp, color = Ink, maxLines = 2)
                            Text("机器人：${config.selfId.ifBlank { "未设置账号" }}", fontSize = 11.sp, color = Muted)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { editingIndex = index; showAdd = true }) { Text("设置") }
                                TextButton(onClick = { scope.launch { controller.connect(index) } }) { Text("连接") }
                                TextButton(onClick = { scope.launch { controller.loadOffline(index) } }) { Text("离线") }
                                TextButton(onClick = { scope.launch { controller.remove(index) } }) { Text("删除") }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { editingIndex = null; showAdd = true }, modifier = Modifier.weight(1f)) { Text("添加协议") }
                        OutlinedButton(onClick = { scope.launch { controller.disconnect() } }) { Text("断开") }
                        OutlinedButton(onClick = { scope.launch { controller.refreshSessions() } }) { Text("刷新会话") }
                    }
                }
            }
        }
        item { SectionTitle("会话", "搜索当前协议端与本机缓存的会话") }
        item {
            OutlinedTextField(sessionQuery, { sessionQuery = it }, Modifier.fillMaxWidth(),
                label = { Text("搜索会话名称、编号或最近消息") }, singleLine = true)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { confirmClearSession = true }, enabled = state.selected != null, modifier = Modifier.weight(1f)) {
                    Text("清空当前记录")
                }
                OutlinedButton(onClick = { confirmClearAll = true }, modifier = Modifier.weight(1f)) {
                    Text("清空全部本地记录")
                }
            }
        }
        if (visibleSessions.isEmpty()) item { EmptyState("没有可用会话", if (state.sessions.isEmpty()) "连接协议端后刷新，或连接已保存的协议查看本机缓存。" else "没有匹配的会话。") }
        items(visibleSessions) { session ->
            FeatureCard(session.title, if (session.isGroup) "群聊" else "私聊", if (state.selected?.id == session.id) "已选择" else "打开") {
                scope.launch { controller.select(session, state.historyProfileKey) }
            }
        }
        item { SectionTitle(state.selected?.title ?: "消息记录", if (state.activeIndex >= 0) "本地加密历史 · 实时消息" else "离线只读 · 仅本机加密历史") }
        items(state.messages) { message ->
            Card(colors = CardDefaults.cardColors(containerColor = if (message.isOutgoing) Color(0xFFDDF5EF) else Color.White), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(message.senderName.ifBlank { message.senderId }, color = Teal, fontSize = 11.sp)
                    Text(message.text.ifBlank { "（非文本消息，原始段已保留）" }, color = Ink, fontSize = 14.sp)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), label = { Text(if (state.activeIndex >= 0) "输入文本消息" else "离线记录只读") }, enabled = state.activeIndex >= 0 && state.selected != null)
                Button(enabled = state.activeIndex >= 0 && draft.isNotBlank() && state.selected != null && !state.sending, onClick = {
                    val text = draft.trim(); scope.launch { if (controller.send(text) && draft.trim() == text) draft = "" }
                }) { Text("发送") }
            }
        }
    }
    if (confirmClearSession) AlertDialog(
        onDismissRequest = { confirmClearSession = false },
        title = { Text("清空当前会话记录？") },
        text = { Text("只删除本机加密缓存，不会删除协议服务端记录；重新读取服务端历史后，消息可能再次出现。") },
        confirmButton = { TextButton(onClick = {
            confirmClearSession = false
            scope.launch { controller.clearSelectedHistory() }
        }) { Text("清空本机记录") } },
        dismissButton = { TextButton(onClick = { confirmClearSession = false }) { Text("取消") } }
    )
    if (confirmClearAll) AlertDialog(
        onDismissRequest = { confirmClearAll = false },
        title = { Text("清空全部本地消息？") },
        text = { Text("会删除所有协议账号的本机加密消息缓存，不影响服务端数据。此操作不可撤销。") },
        confirmButton = { TextButton(onClick = {
            confirmClearAll = false
            scope.launch { controller.clearAllHistory() }
        }) { Text("清空全部") } },
        dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text("取消") } }
    )
    if (showAdd) {
        val editingConfig = editingIndex?.let(state.configs::getOrNull)
        var kind by remember(editingIndex) { mutableStateOf(editingConfig?.kind ?: ProtocolKind.ONEBOT_V11) }
        var base by remember(editingIndex) { mutableStateOf(editingConfig?.baseUrl.orEmpty()) }
        var ws by remember(editingIndex) { mutableStateOf(editingConfig?.eventWebSocketUrl.orEmpty()) }
        var selfId by remember(editingIndex) { mutableStateOf(editingConfig?.selfId.orEmpty()) }
        var token by remember(editingIndex) { mutableStateOf("") }
        var allowHttp by remember(editingIndex) { mutableStateOf(editingConfig?.allowLanHttp ?: false) }
        var expanded by remember { mutableStateOf(false) }
        var formError by remember(editingIndex) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { showAdd = false }, title = { Text(if (editingConfig == null) "添加协议" else "编辑协议") },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoxMenu(kind.label, expanded, { expanded = true }, { expanded = false }) { chosen -> kind = chosen }
                    OutlinedTextField(base, { base = it }, label = { Text("HTTP 服务地址") }, singleLine = true)
                    if (kind != ProtocolKind.ICQQ_WEB) OutlinedTextField(ws, { ws = it }, label = { Text("事件 WebSocket 地址（可选）") }, singleLine = true)
                    OutlinedTextField(selfId, { selfId = it }, label = { Text("机器人 QQ 号（用于隔离本机记录）") }, singleLine = true)
                    OutlinedTextField(token, { token = it }, label = { Text(if (editingConfig == null) "访问令牌" else "新访问令牌（留空保持不变）") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(allowHttp, { allowHttp = it })
                        Text("允许明文 HTTP（仅本机/局域网）", fontSize = 12.sp)
                    }
                    formError?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp) }
                }
            }, confirmButton = { TextButton(onClick = {
                val wsUrl = ws.trim().ifBlank {
                    if (kind == ProtocolKind.ICQQ_WEB) (base.trim().trimEnd('/') + "-ws").replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") else ""
                }
                val config = ProtocolConfig(kind, base.trim(), wsUrl, token.ifBlank { editingConfig?.accessToken.orEmpty() }, allowHttp, selfId.trim())
                scope.launch {
                    val saved = editingIndex?.let { controller.update(it, config) } ?: controller.save(config)
                    if (saved) { showAdd = false; editingIndex = null; token = "" }
                    else formError = controller.state.value.error ?: "保存失败，请检查协议地址和机器人 QQ 号"
                }
            }) { Text(if (editingIndex == null) "保存" else "更新") } }, dismissButton = { TextButton(onClick = { showAdd = false; editingIndex = null }) { Text("取消") } })
    }
}

@Composable
private fun BoxMenu(label: String, expanded: Boolean, onExpand: () -> Unit, onDismiss: () -> Unit, onChoose: (ProtocolKind) -> Unit) {
    androidx.compose.foundation.layout.Box {
        OutlinedButton(onClick = onExpand) { Text(label) }
        DropdownMenu(expanded, onDismiss) {
            ProtocolKind.entries.forEach { kind -> DropdownMenuItem(text = { Text(kind.label) }, onClick = { onChoose(kind); onDismiss() }) }
        }
    }
}

@Composable
private fun SettingsPage(
    state: ProtocolUiState,
    heapMb: Int,
    workspaceName: String?,
    workspaceStatus: String,
    workspaceError: String?,
    syncEnabled: Boolean,
    workspaceEditable: Boolean,
    onOpenMessages: () -> Unit,
    onHeapChange: (Int) -> Unit,
    onPickWorkspace: () -> Unit,
    onClearWorkspace: () -> Unit,
    onSyncWorkspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Spacer(Modifier.height(4.dp)); SectionTitle("偏好设置", "管理数据位置、连接与运行资源") }
        item { FeatureCard("协议连接", "${state.configs.size} 个已保存连接 · ${state.status}", "前往管理", onOpenMessages) }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp), modifier = Modifier.animateContentSize()) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(color = Color(0xFFE7F4F1), shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.padding(11.dp), tint = Teal)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("共享工作区", color = Ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(workspaceName ?: "选择一个可由文件管理器访问的位置", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Text(
                        "框架仍在应用私有 Linux 环境中运行。这里通过系统文件夹授权镜像 config、data、plugins：启动前导入，停止后导出；不是实时目录挂载。请先停止机器人，再用文件管理器编辑；下次启动时导入这些更改。运行期间修改共享文件可能被停止时的导出覆盖。",
                        color = Muted, fontSize = 12.sp, lineHeight = 18.sp
                    )
                    Text("同步状态：$workspaceStatus", color = Teal, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    workspaceError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    Text("请只选择可信文件夹。配置与插件数据可能包含账号信息；共享目录由你选定的文件管理器管理。",
                        color = Color(0xFF8A5A22), fontSize = 11.sp, lineHeight = 16.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onPickWorkspace, enabled = workspaceEditable, modifier = Modifier.weight(1f)) { Text(if (workspaceName == null) "选择文件夹" else "更换") }
                        if (workspaceName != null) OutlinedButton(onClick = onClearWorkspace, enabled = workspaceEditable) { Text("取消授权") }
                    }
                    OutlinedButton(onClick = onSyncWorkspace, enabled = workspaceName != null && syncEnabled, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Sync, null)
                        Spacer(Modifier.width(7.dp))
                        Text(if (syncEnabled) "立即双向同步" else "停止机器人后可同步")
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(24.dp), modifier = Modifier.animateContentSize()) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Node.js 内存", color = Ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("启动机器人时生效 · 低内存手机建议 384–768 MB", color = Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { onHeapChange((heapMb - 128).coerceAtLeast(128)) }) { Text("−") }
                        Text("$heapMb MB", Modifier.weight(1f), color = Teal, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = { onHeapChange((heapMb + 128).coerceAtMost(2048)) }) { Text("+") }
                    }
                }
            }
        }
        item { SettingCard("隐私与存储", "访问令牌和消息历史使用 Android Keystore AES-GCM 加密。共享工作区是你主动选择的明文文件镜像；取消授权不删除共享目录文件。") }
        item { SettingCard("协议支持", "OneBot 11、NapCat OneBot 接口与 icqq-web 文本收发。协议需预先运行并完成账号登录。") }
        item { SettingCard("关于 JiuLi", "原生 Android 控制台 · 版本 0.3.0 · 文档 hlz7.com/jiuli") }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = 19.sp, color = Ink, fontWeight = FontWeight.Bold)
        Text(subtitle, fontSize = 13.sp, color = Muted)
    }
}

@Composable
private fun FeatureCard(title: String, description: String, action: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(22.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp), onClick = onClick,
        modifier = Modifier.animateContentSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, fontWeight = FontWeight.Bold, color = Ink); Text(description, color = Muted, fontSize = 12.sp)
            }
            Text(action, color = Teal, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SettingCard(title: String, subtitle: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = Ink, fontWeight = FontWeight.SemiBold); Text(subtitle, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF1F3)), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("☁", fontSize = 28.sp, color = Teal); Text(title, color = Ink, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Muted, fontSize = 12.sp)
        }
    }
}
