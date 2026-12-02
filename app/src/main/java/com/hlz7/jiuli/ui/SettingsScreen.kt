package com.hlz7.jiuli.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.protocol.ProtocolUiState
import com.hlz7.jiuli.runtime.RuntimeState
import kotlin.math.roundToInt

import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.BackHandler
private enum class SettingPage(val label: String) { APPEARANCE("外观与动效"), CHAT("消息与列表"), EDITOR("编辑器与终端"), STORAGE("存储管理"), UPDATES("App 更新与下载源"), DOWNLOAD_PROXY("GitHub 下载加速"), WORKSPACE("共享目录"), RUNTIME("运行设置") }

@Composable
fun SettingsScreen(state: RuntimeState, protocols: ProtocolUiState, appearance: Appearance, onAppearance: (Appearance) -> Unit,
                   onHeap: (Int) -> Unit, workspace: WorkspaceActions, onMessages: () -> Unit, onDocs: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<SettingPage?>(null) }
    val context = LocalContext.current
    val updates = remember(context) { com.hlz7.jiuli.runtime.AppUpdates.get(context) }
    val update by updates.state.collectAsStateWithLifecycle()
    val updateOpen = selected == SettingPage.UPDATES
    DisposableEffect(updateOpen) {
        if (updateOpen) updates.onUpdatePage(true)
        onDispose { if (updateOpen) updates.onUpdatePage(false) }
    }
    val console = remember(context) { ConsolePreferences.get(context) }
    val consoleStyle by console.style.collectAsStateWithLifecycle()
    var colorDialog by remember { mutableStateOf(false) }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + LocalNavigationClearance.current), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { WorkspaceHeader("设置", "JiuLi $version") }
        item { SectionHeading("显示与交互") }
        item { LinkRow(Icons.Rounded.Palette, "外观与动效", "背景裁剪、配色、磨砂、性能选项", { selected = SettingPage.APPEARANCE }) }
        item { LinkRow(Icons.Rounded.Forum, "消息与列表", "文字大小、列表密度、头像与消息预览", { selected = SettingPage.CHAT }) }
        item { LinkRow(Icons.Rounded.Code, "编辑器与终端", "字体大小、自动换行和缩进", { selected = SettingPage.EDITOR }) }
        item { SectionHeading("运行与维护") }
        item { LinkRow(Icons.Rounded.Storage, "存储管理", "按类别查看大小与选择清理", { selected = SettingPage.STORAGE }) }
        item { LinkRow(Icons.Rounded.SystemUpdate, "App 更新与下载源", update.availableTag?.let { "可更新至 $it" } ?: "版本检查与 GitHub 下载代理",
            { selected = SettingPage.UPDATES }, unread = update.unread) }
        item { LinkRow(Icons.Rounded.Speed, "GitHub 下载加速", "插件市场、文档和公开仓库下载", { selected = SettingPage.DOWNLOAD_PROXY }) }
        item { LinkRow(Icons.Rounded.FolderShared, "共享目录", state.workspacePath ?: "选择可供外部文件管理器查看的目录", { selected = SettingPage.WORKSPACE }) }
        item { LinkRow(Icons.Rounded.Memory, "运行设置", "Node.js 堆内存上限", { selected = SettingPage.RUNTIME }) }
        item { LinkRow(Icons.Rounded.ManageAccounts, "协议连接", "${protocols.configs.size} 个已保存连接", onMessages) }
        item { LinkRow(Icons.AutoMirrored.Rounded.HelpOutline, "帮助文档", "安装、协议与使用说明", onDocs) }
    }
    selected?.let { page ->
        if (page == SettingPage.STORAGE) StoragePanel(onDismiss = { selected = null })
        else SettingsDetail(page.label, { selected = null }) {
            when (page) {
                SettingPage.APPEARANCE -> {
                    Panel {
                        SectionHeading("主题模式")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThemeMode.entries.forEach { mode -> FilterChip(appearance.theme == mode, { onAppearance(appearance.copy(theme = mode)) }, { Text(mode.label) }) } }
                        SectionHeading("动效强度")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MotionLevel.entries.forEach { level ->
                                FilterChip((if (appearance.reduceMotion) MotionLevel.OFF else appearance.motion) == level,
                                    { onAppearance(appearance.copy(motion = level, reduceMotion = level == MotionLevel.OFF)) }, { Text(level.label) })
                            }
                        }
                        SettingSwitch("流动背景", "开启会增加持续绘制；默认静态渐变", appearance.animateBackground) { onAppearance(appearance.copy(animateBackground = it)) }
                        SettingSwitch("卡片背景模糊", "默认仅小面积玻璃控件模糊，列表使用轻量半透明", appearance.blurCards) { onAppearance(appearance.copy(blurCards = it)) }
                    }
                    AppearancePanel(appearance, onAppearance)
                }
                SettingPage.CHAT -> Panel {
                    SectionHeading("会话列表")
                    SettingSwitch("紧凑列表", "减少行高，让一屏显示更多会话和文件", appearance.compactLists) { onAppearance(appearance.copy(compactLists = it)) }
                    SettingSwitch("显示头像", "会话列表中显示头像区域", appearance.showAvatars) { onAppearance(appearance.copy(showAvatars = it)) }
                    SettingSwitch("显示消息摘要", "在会话名称下显示最近消息", appearance.showPreviews) { onAppearance(appearance.copy(showPreviews = it)) }
                    SizePreference("聊天字号", appearance.chatFontSize, 12..20) { onAppearance(appearance.copy(chatFontSize = it)) }
                }
                SettingPage.EDITOR -> Panel {
                    SizePreference("代码字号", appearance.editorFontSize, 8..32) { onAppearance(appearance.copy(editorFontSize = it)) }
                    SettingSwitch("代码自动换行", "下一次打开文件时生效", appearance.editorWrap) { onAppearance(appearance.copy(editorWrap = it)) }
                    Text("缩进宽度", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(2, 4, 8).forEach { size -> FilterChip(appearance.editorTabSize == size, { onAppearance(appearance.copy(editorTabSize = size)) }, { Text("$size 空格") }) } }
                    SizePreference("终端字号", consoleStyle.terminalSize ?: appearance.terminalFontSize, 8..28, console::terminalSize)
                    SizePreference("日志字号", consoleStyle.logSize, 8..28, console::logSize)
                    OutlinedButton({ colorDialog = true }) { Text("日志背景") }
                    var terminalColors by remember { mutableStateOf(false) }
                    OutlinedButton({ terminalColors = true }) { Text("终端背景") }
                    if (terminalColors) ConsoleColorDialog(terminal = true) { terminalColors = false }
                    Text("代码编辑器提供兼容文本模式，可在设备 WebView 不兼容时继续查看与保存文件。", style = MaterialTheme.typography.bodySmall)
                }
                SettingPage.STORAGE -> Unit
                SettingPage.UPDATES -> { AppUpdatePanel(); AppUpdateSourcePanel() }
                SettingPage.DOWNLOAD_PROXY -> GitHubDownloadProxyPanel()
                SettingPage.WORKSPACE -> WorkspaceCard(state, workspace)
                SettingPage.RUNTIME -> Panel {
                    SectionHeading("Node.js 堆内存上限", "下次启动框架时生效")
                    var heap by remember(state.heapMb) { mutableFloatStateOf(state.heapMb.toFloat()) }
                    Text("${heap.roundToInt()} MiB", style = MaterialTheme.typography.headlineSmall)
                    Slider(heap, { heap = it }, valueRange = 128f..2048f, onValueChangeFinished = { onHeap((heap / 64).roundToInt() * 64) })
                }
            }
        }
    }
    if (colorDialog) ConsoleColorDialog { colorDialog = false }
}

@Composable
private fun SettingsDetail(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler { dismiss() }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CompositionLocalProvider(LocalGlassEnabled provides false) {
            DialogSystemBars()
            Surface(Modifier.fillMaxSize().then(entranceMotion(title, panel = true)), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    WorkspaceHeader(title) { IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, "关闭设置详情") } }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, description: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleSmall); Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked, change)
    }
}
@Composable
private fun SizePreference(title: String, current: Int, range: IntRange, change: (Int) -> Unit) {
    var size by remember(current) { mutableFloatStateOf(current.toFloat()) }
    Text("$title · ${size.roundToInt()} sp", style = MaterialTheme.typography.titleSmall)
    Slider(size, { size = it }, valueRange = range.first.toFloat()..range.last.toFloat(), steps = range.last - range.first - 1, onValueChangeFinished = { change(size.roundToInt()) })
}

@Composable
fun WorkspaceCard(state: RuntimeState, actions: WorkspaceActions, compact: Boolean = false) {
    var expanded by rememberSaveable { mutableStateOf(!compact) }
    val editable = !state.running && !state.busy
    val duration = motionDuration(240)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            IconTile(Icons.Rounded.FolderOpen)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("数据与插件文件夹", style = MaterialTheme.typography.titleMedium)
                Text(state.workspacePath ?: "选择你自己的存储位置", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { expanded = !expanded }) {
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) "收起目录说明" else "展开目录说明")
            }
        }
        Text(state.workspaceStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        state.workspaceError?.let { ErrorNotice(it) }
        if (state.workspaceLastSyncAt > 0) Text("上次同步 ${formatTime(state.workspaceLastSyncAt, "MM-dd HH:mm")}",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            FilledTonalButton(onClick = actions.choose, enabled = editable, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp)); Text(if (state.workspaceName == null) "选择文件夹" else "更换位置")
            }
            if (state.workspaceName != null) OutlinedButton(onClick = actions.open, enabled = !state.busy, shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("打开")
            }
        }
        if (state.workspaceName != null) OutlinedButton(onClick = actions.sync,
            enabled = editable && state.installed, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Sync, null, Modifier.size(18.dp)); Spacer(Modifier.width(7.dp))
            Text(if (state.running) "停止服务后可同步" else if (!state.installed) "安装完成后自动同步" else "立即双向同步")
        }
        AnimatedVisibility(expanded, enter = expandVertically(tween(duration)) + fadeIn(tween(duration)),
            exit = shrinkVertically(tween(duration)) + fadeOut(tween(duration))) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("CONFIG  /  DATA  /  PLUGINS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text("共享目录是可选的同步副本。只想直接编辑运行文件，可以在「文件 → 系统文件访问」启用 JiuLi 系统入口。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("共享目录可用质感文件等文件管理器查看。Linux 环境仍在内部存储运行，启动前导入共享更改，停止后导出最新文件。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("修改共享文件前请先停止服务；运行期间不是实时同步。同步按文件合并，不会自动删除另一侧的多余文件。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.workspaceName != null) TextButton(onClick = actions.clear, enabled = editable) { Text("取消文件夹授权") }
            }
        }
    }
}
