package com.hlz7.jiuli.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.RuntimeState
import com.hlz7.jiuli.runtime.RuntimeService
import com.hlz7.jiuli.runtime.LogLevel
import com.hlz7.jiuli.runtime.LinuxDistribution
import com.hlz7.jiuli.runtime.LinuxMirror
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val InstallSteps = listOf(
    "运行工具" to "校验 PRoot 与原生资产",
    "系统镜像" to "下载并校验所选 Linux 系统",
    "展开系统" to "安全解包 Linux 文件系统",
    "基础依赖" to "准备 Git、Python 与 Redis",
    "Node.js" to "安装 Node.js 和 pnpm",
    "JiuLi 框架" to "获取 release 分支与框架依赖",
)

@Composable
fun EnvironmentScreen(state: RuntimeState, runtime: RuntimeManager, onInstall: () -> Unit, onStart: () -> Unit,
                      onStop: () -> Unit, onRestart: () -> Unit, workspace: WorkspaceActions,
                      focused: Boolean = false, onFocus: (Boolean) -> Unit = {}) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val terminalKeyboard = tab == 2 && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val cancelMirror: (() -> Unit)? = if (state.switchingMirror) {
        { RuntimeService.request(context, RuntimeService.ACTION_CANCEL_MIRROR) }
    } else null
    val scope = rememberCoroutineScope()
    val overview = rememberLazyListState()
    val showMaintenance = state.hasEnvironment || state.savedProject
    val duration = motionDuration(235)
    val entrance = remember(tab) { Animatable(if (duration == 0) 1f else 0f) }
    val travel = LocalAppearance.current.motion.travel
    LaunchedEffect(tab, duration) { entrance.animateTo(1f, tween(duration)) }
    LaunchedEffect(tab) { if (tab != 0) onFocus(true) }
    androidx.activity.compose.BackHandler(tab != 0) { tab = 0; onFocus(false) }
    Column(Modifier.fillMaxSize()) {
        if (!terminalKeyboard) Column(Modifier.padding(horizontal = 12.dp)) {
            WorkspaceHeader(when (tab) { 1 -> "运行日志"; 2 -> "交互终端"; else -> "运行环境" }) {
                if (tab != 0) IconButton(onClick = { onFocus(!focused) }) { Icon(if (focused) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, if (focused) "退出控制台专注模式" else "进入控制台专注模式") }
                IconButton(onClick = { tab = 0; onFocus(false); scope.launch {
                    overview.animateScrollToItem(1 + (if (state.error != null) 1 else 0) + (if (showMaintenance) 1 else 0))
                } }) {
                    Icon(Icons.Rounded.InstallMobile, "NC 与 OneBot 安装")
                }
            }
            if (!focused || tab == 0) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("概览" to Icons.Rounded.Dns, "日志" to Icons.AutoMirrored.Rounded.Notes, "终端" to Icons.Rounded.Terminal).forEachIndexed { index, (title, icon) ->
                    SegmentedButton(selected = tab == index, onClick = { tab = index; onFocus(index != 0) },
                        shape = SegmentedButtonDefaults.itemShape(index, 3), icon = { Icon(icon, null, Modifier.size(18.dp)) }) { Text(title) }
                }
            }
            Spacer(Modifier.height(0.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer {
            alpha = entrance.value
            translationY = (1f - entrance.value) * 12.dp.toPx() * travel
        }) {
            val selected = tab
            if (selected == 0) LazyColumn(Modifier.fillMaxSize(), state = overview, contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 24.dp + LocalNavigationClearance.current),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item {
                    Panel {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                            IconTile(Icons.Rounded.DeveloperBoard)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("JiuLi 本机环境", style = MaterialTheme.typography.titleMedium)
                                Text("${state.distribution?.label ?: "Ubuntu / Debian"} · Node.js · pnpm",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            StatusPill(if (state.running) "运行中" else if (state.installed) "已就绪" else "未安装", active = state.installed)
                        }
                        val progress by animateFloatAsState(state.progress.coerceIn(0f, 1f),
                            tween(motionDuration(450)), label = "install-progress")
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(state.phase, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (state.installing || !state.installed) Text("${(progress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        if (state.busy && !state.installing) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("正在处理，请稍候", style = MaterialTheme.typography.bodySmall)
                                if (cancelMirror != null) TextButton(cancelMirror, enabled = !state.cancellingMirror) {
                                    Text(if (state.cancellingMirror) "取消中…" else "取消换源")
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ActionButton(if (state.installed) { if (state.running) "停止服务" else "启动服务" } else "安装环境",
                                if (!state.installed) Icons.Rounded.Download else if (state.running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                if (!state.installed) onInstall else if (state.running) onStop else onStart,
                                Modifier.weight(1f), enabled = !state.busy && !state.removalPending)
                            if (state.installing) OutlinedButton(onClick = runtime::cancelInstall, shape = RoundedCornerShape(16.dp)) { Text("取消") }
                            else if (state.running) OutlinedButton(onClick = onRestart, enabled = !state.busy,
                                shape = RoundedCornerShape(16.dp)) { Text("重启") }
                        }
                        if (state.installed) TextButton(onClick = { tab = 2; onFocus(true) }, enabled = !state.busy) {
                            Icon(Icons.Rounded.Code, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(7.dp)); Text("打开交互终端")
                        }
                    }
                }
                state.error?.let { item { ErrorNotice(it) } }
                if (showMaintenance) item {
                    EnvironmentMaintenance(runtime, state, onInstall, onLogs = { tab = 1; onFocus(true) })
                }
                item { ProtocolInstallerPanel() }
                item {
                    Panel {
                        SectionHeading("安装步骤", if (state.installed) "六个步骤已完成" else "按顺序准备，每一步都有日志",
                            action = { TextButton(onClick = { tab = 1 }) { Text("查看日志") } })
                        InstallSteps.forEachIndexed { index, (title, description) ->
                            val completed = state.installed || index + 1 < state.installStep
                            val active = !state.installed && state.installStep == index + 1
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                                Surface(color = if (completed || active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    shape = CircleShape, modifier = Modifier.size(34.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (completed) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
                                        else if (active && state.installing) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                                        else Text("${index + 1}", style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(title, style = MaterialTheme.typography.titleSmall,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                    Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (completed) Text("完成", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                item { WorkspaceCard(state, workspace, compact = true) }
            } else if (selected == 1) RuntimeLogConsole(runtime, state.running, cancelMirror, state.cancellingMirror)
            else TerminalScreen()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstallSheet(state: RuntimeState, onChooseFolder: () -> Unit, onDismiss: () -> Unit, onInstall: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember(context) { RuntimeManager.get(context) }
    val existing = remember { runtime.existingDistribution() }
    var options by remember { mutableStateOf(runtime.installOptions()) }
    var sourceError by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            IconTile(Icons.Rounded.InstallMobile, Modifier.size(54.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("准备你的运行环境", style = MaterialTheme.typography.headlineSmall)
                Text("确认存储位置后开始安装，过程会显示阶段进度与完整日志。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Panel {
                Text("数据文件夹", style = MaterialTheme.typography.titleMedium)
                Text(state.workspacePath ?: "暂未设置 · 可使用内部存储，之后再选择共享文件夹",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text("在所选位置创建 JiuLi/config、data、plugins，质感文件等应用可以直接查看。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onChooseFolder, enabled = !state.busy, shape = RoundedCornerShape(13.dp)) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(7.dp))
                    Text(if (state.workspaceName == null) "选择文件夹" else "更换文件夹")
                }
                state.workspaceError?.let { ErrorNotice(it) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("系统与镜像", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinuxDistribution.entries.forEach { distro ->
                        FilterChip(options.distribution == distro, {
                            if (options.distribution != distro) options = options.copy(distribution = distro, customImage = "",
                                mirror = options.mirror.takeUnless { it == LinuxMirror.CUSTOM } ?: LinuxMirror.OFFICIAL,
                                customPackages = "", customSecurity = "")
                        },
                            label = { Text(distro.label) }, enabled = existing == null)
                    }
                }
                if (existing != null) Text("已存在 ${existing.label} 环境，将继续安装该系统。", style = MaterialTheme.typography.bodySmall)
                if (state.savedProject) Text("安装后将自动恢复保留的框架项目。", style = MaterialTheme.typography.bodySmall)
                AptMirrorFields(options) { options = it }
                if (existing == null) OutlinedTextField(options.customImage, { options = options.copy(customImage = it) }, Modifier.fillMaxWidth(),
                    label = { Text("系统镜像文件 HTTPS 地址（可选）") }, singleLine = true,
                    supportingText = { Text("填入与内置系统版本和架构完全一致的归档地址。始终校验 SHA-256。") })
                sourceError?.let { ErrorNotice(it) }
                Text("需要联网，至少 2 GB 可用空间，建议预留 4 GB。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                Text("Linux 系统仍在内部存储运行；共享文件在启动前导入、停止后导出。用外部文件管理器修改前，请先停止机器人。",
                    Modifier.padding(15.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ActionButton("开始安装", Icons.Rounded.Download, {
                try { runtime.saveInstallOptions(options); onInstall() }
                catch (failure: IllegalArgumentException) { sourceError = failure.message }
            }, Modifier.fillMaxWidth(),
                enabled = !state.busy && !state.installed && !state.removalPending)
        }
    }
}

@Composable
private fun RuntimeLogConsole(runtime: RuntimeManager, running: Boolean, cancelMirror: (() -> Unit)?, cancelling: Boolean) {
    val stream = remember(runtime) { runtime.state.map { it.logStart to it.logs }.distinctUntilChanged() }
    val initial = remember(runtime) { runtime.state.value.let { it.logStart to it.logs } }
    val snapshot by stream.collectAsStateWithLifecycle(initialValue = initial)
    LogConsole(snapshot.second, snapshot.first, runtime::clearLogs, running, runtime::writeProcessInput,
        cancelMirror = cancelMirror, cancelling = cancelling)
}

@Composable
private fun LogConsole(logs: List<String>, start: Long, onClear: () -> Unit, processRunning: Boolean,
                       onInput: suspend (String) -> Unit, allowFullscreen: Boolean = true,
                       cancelMirror: (() -> Unit)? = null, cancelling: Boolean = false) {
    var query by rememberSaveable { mutableStateOf("") }
    var follow by rememberSaveable { mutableStateOf(true) }
    var shareError by remember { mutableStateOf<String?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var wrap by rememberSaveable { mutableStateOf(true) }
    var sent by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val console = remember(context) { ConsolePreferences.get(context) }
    val consoleStyle by console.style.collectAsStateWithLifecycle()
    val fontSize = consoleStyle.logSize
    val darkConsole = consoleStyle.dark
    var colorDialog by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val filtered = remember(logs, start, query) {
        logs.mapIndexedNotNull { index, line ->
            if (query.isBlank() || line.contains(query, ignoreCase = true)) start + index to line else null
        }
    }
    LaunchedEffect(filtered.lastOrNull()?.first, query, follow, fullscreen) {
        if (follow && !fullscreen && filtered.isNotEmpty()) list.requestScrollToItem(filtered.lastIndex)
    }
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow = false }
    }
    fun copyTail(): String {
        var chars = 0
        val lines = filtered.asReversed().takeWhile { (_, line) ->
            val include = chars < 120_000
            chars += line.length + 1
            include
        }
        return lines.asReversed().joinToString("\n") { it.second }.takeLast(120_000)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (cancelMirror != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (cancelling) "正在结束换源任务" else "正在验证软件源签名", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(cancelMirror, enabled = !cancelling) { Text(if (cancelling) "取消中…" else "取消换源") }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("筛选日志…") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            shape = RoundedCornerShape(16.dp), trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清除日志筛选") }
            })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(follow, { follow = !follow }, label = { Text("自动跟随") },
                leadingIcon = { Icon(if (follow) Icons.Rounded.VerticalAlignBottom else Icons.Rounded.Pause, null, Modifier.size(16.dp)) })
            Spacer(Modifier.weight(1f))
            if (allowFullscreen) IconButton(onClick = { fullscreen = true }) { Icon(Icons.Rounded.Fullscreen, "全屏查看日志") }
            IconButton(onClick = {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                    ClipData.newPlainText("JiuLi 日志", copyTail()))
            }, enabled = filtered.isNotEmpty()) { Icon(Icons.Rounded.ContentCopy, "复制筛选后的日志") }
            IconButton(onClick = {
                runCatching {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, copyTail()), "分享 JiuLi 日志"))
                }.onFailure { shareError = "未找到可分享日志的应用" }
            }, enabled = filtered.isNotEmpty()) { Icon(Icons.Rounded.Share, "分享筛选后的日志") }
            IconButton(onClick = onClear, enabled = logs.isNotEmpty()) { Icon(Icons.Rounded.DeleteOutline, "清空框架日志") }
        }
        shareError?.let { ErrorNotice(it) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { console.logSize(fontSize - 1) }) { Text("A−") }
            Text("$fontSize sp", style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { console.logSize(fontSize + 1) }) { Text("A+") }
            TextButton(onClick = { console.logSize(14) }) { Text("重置") }
            FilterChip(wrap, { wrap = !wrap }, { Text("换行") })
            IconButton({ colorDialog = true }) { Icon(Icons.Rounded.Palette, "自定义日志背景") }
        }
        Surface(modifier = Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = consoleStyle.background,
            border = surfaceOutline()) {
            Column {
                if (fullscreen) Spacer(Modifier.fillMaxSize())
                else if (filtered.isEmpty()) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(if (logs.isEmpty()) "等待运行日志…" else "没有匹配的日志", color = if (darkConsole) Color(0xFFB2C0D8) else Color(0xFF343D4D), fontSize = 12.sp)
                } else SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState())), state = list, contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        itemsIndexed(filtered, key = { _, entry -> entry.first }) { _, (_, line) ->
                            val level = remember(line) { LogLevel.of(line) }
                            val tint = when (level) {
                                LogLevel.ERROR -> if (darkConsole) Color(0xFFFFB4A8) else Color(0xFFB42332)
                                LogLevel.WARN -> if (darkConsole) Color(0xFFE9D097) else Color(0xFF80500B)
                                LogLevel.MARK -> if (darkConsole) Color(0xFFAFE0BD) else Color(0xFF1F6942)
                                LogLevel.INFO -> if (darkConsole) Color(0xFFAFCBFF) else Color(0xFF2859A3)
                                LogLevel.DEBUG -> if (darkConsole) Color(0xFFD5B8FF) else Color(0xFF6D478D)
                                LogLevel.TRACE -> if (darkConsole) Color(0xFFB2C0D8) else Color(0xFF343D4D)
                                else -> if (darkConsole) Color(0xFFF0F2F6) else Color(0xFF151A21)
                            }
                            Text(line, fontFamily = FontFamily.Monospace, color = tint, fontSize = fontSize.sp, lineHeight = (fontSize + 4).sp, softWrap = wrap)
                        }
                    }
                }
            }
        }
        sent?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
        Row(Modifier.fillMaxWidth().imePadding().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                BasicTextField(input, { input = it }, Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 12.dp),
                    enabled = processRunning, singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { field -> Box {
                        if (input.isEmpty()) Text(if (processRunning) "框架指令，例如 #状态" else "启动框架后可输入",
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        field()
                    } })
            }
            FilledIconButton(onClick = {
                val value = input
                scope.launch {
                    try { onInput(value); input = ""; sent = "已写入框架 stdin，处理结果见日志；Shell 命令请到交互终端执行。" }
                    catch (failure: Exception) { shareError = failure.message ?: "进程输入失败" }
                }
            }, enabled = processRunning && input.isNotEmpty()) { Icon(Icons.Rounded.KeyboardReturn, "发送到框架进程") }
        }
    }
    if (colorDialog) ConsoleColorDialog { colorDialog = false }
    if (fullscreen) Dialog(onDismissRequest = { fullscreen = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().then(entranceMotion("full-log", panel = true)), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("框架实时日志", Modifier.weight(1f).padding(16.dp), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { fullscreen = false }) { Icon(Icons.Rounded.FullscreenExit, "退出全屏日志") }
                }
                LogConsole(logs, start, onClear, processRunning, onInput, allowFullscreen = false,
                    cancelMirror = cancelMirror, cancelling = cancelling)
            }
        }
    }
}
