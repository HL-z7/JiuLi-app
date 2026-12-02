package com.hlz7.jiuli.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AptMirrorFields(options: LinuxInstallOptions, change: (LinuxInstallOptions) -> Unit) {
    Text("APT 软件源", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LinuxMirror.entries.forEach { mirror ->
            FilterChip(options.mirror == mirror, { change(options.copy(mirror = mirror)) }, label = { Text(mirror.label) })
        }
    }
    AnimatedVisibility(options.mirror == LinuxMirror.CUSTOM) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(options.customPackages, { change(options.copy(customPackages = it)) }, Modifier.fillMaxWidth(),
                label = { Text("APT 镜像 HTTPS 地址") }, singleLine = true)
            OutlinedTextField(options.customSecurity, { change(options.copy(customSecurity = it)) }, Modifier.fillMaxWidth(),
                label = { Text("安全更新源（可选）") }, singleLine = true,
                supportingText = { Text("留空沿用主镜像地址") })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("自动尝试备用镜像", style = MaterialTheme.typography.titleSmall)
            Text("安装软件包时，下载失败可换源重试", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(options.fallback, { change(options.copy(fallback = it)) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EnvironmentMaintenance(runtime: RuntimeManager, state: RuntimeState, onInstall: () -> Unit, onLogs: () -> Unit) {
    val context = LocalContext.current
    val terminalController = remember(context) { InteractiveTerminal.get(context) }
    val terminal by remember(terminalController) {
        terminalController.state.map { it.running || it.closing }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = true)
    val protocol by remember { ProtocolRuntime.get(context) }.state.collectAsStateWithLifecycle()
    val idle = !state.busy && !state.running && !terminal && !protocol.busy && !protocol.running
    var confirmation by remember { mutableStateOf<EnvironmentAction?>(null) }
    var showMirrors by remember { mutableStateOf(false) }
    var showProxy by remember { mutableStateOf(false) }
    var showPackages by remember { mutableStateOf(false) }
    val frameworkProxy = remember(context) { FrameworkUpdateProxy(context) }
    var acceleration by remember { mutableStateOf(frameworkProxy.enabled) }
    var showReport by remember { mutableStateOf(false) }
    var chooseAfterUninstall by rememberSaveable { mutableStateOf(false) }
    var showActionsError by remember { mutableStateOf<String?>(null) }
    fun dispatch(action: EnvironmentAction, options: LinuxInstallOptions? = null, packages: List<String>? = null): Boolean = try {
        RuntimeService.maintenance(context, action, options, packages)
        showActionsError = null
        true
    } catch (error: Exception) { showActionsError = error.message ?: "无法启动维护任务"; false }

    LaunchedEffect(state.busy, state.hasEnvironment, state.error) {
        if (chooseAfterUninstall && !state.busy) {
            if (!state.hasEnvironment && state.error == null) {
                chooseAfterUninstall = false
                onInstall()
            } else if (state.error != null) chooseAfterUninstall = false
        }
    }

    Panel {
        SectionHeading("环境维护", state.aptMirror.takeIf { it.isNotBlank() }?.let { "当前 APT 源 · $it" },
            action = { TextButton(onClick = onLogs) { Text("运行日志") } })
        AnimatedVisibility(state.savedProject) {
            Text("框架项目已保留，下次安装到任意系统时会恢复。", style = MaterialTheme.typography.bodySmall)
        }
        if (!idle) Text(if (state.busy) "正在执行运行环境操作，可在日志页查看进度。"
            else "维护前请停止框架、本机协议服务和交互终端。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        showActionsError?.let { ErrorNotice(it) }
        if (state.installed) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MaintenanceTile(Icons.Rounded.SystemUpdate, "框架更新", if (acceleration) "代理已启用 · 长按配置" else "拉取 release · 长按配置",
                    idle, Modifier.weight(1f), longClick = { showProxy = true }) {
                    confirmation = EnvironmentAction.UPDATE_FRAMEWORK
                }
                MaintenanceTile(Icons.Rounded.SwapHoriz, "快捷换源", "官方或国内镜像", idle, Modifier.weight(1f)) {
                    showMirrors = true
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MaintenanceTile(Icons.Rounded.FactCheck, "检查依赖", "已装版本与可用更新", idle, Modifier.weight(1f)) {
                    dispatch(EnvironmentAction.CHECK_PACKAGES)
                }
                MaintenanceTile(Icons.Rounded.Build, "基础依赖", "Git、Python、Redis", idle, Modifier.weight(1f)) {
                    showPackages = true
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MaintenanceTile(Icons.Rounded.Movie, "FFmpeg", "安装或更新", idle, Modifier.weight(1f)) {
                    confirmation = EnvironmentAction.INSTALL_MEDIA
                }
                val debian = state.distribution == LinuxDistribution.DEBIAN
                MaintenanceTile(Icons.Rounded.Language, "框架浏览器", if (debian) "Chromium · Debian 软件包" else "Chromium · 无头浏览器",
                    idle, Modifier.weight(1f)) { confirmation = EnvironmentAction.INSTALL_BROWSER }
            }
        }
        if (state.maintenanceReport != null) OutlinedButton(onClick = { showReport = true }) { Text("查看维护结果") }
        if (state.hasEnvironment) TextButton(onClick = { confirmation = EnvironmentAction.UNINSTALL }, enabled = idle) {
            Icon(Icons.Rounded.DeleteOutline, null); Spacer(Modifier.width(8.dp))
            Text(if (state.removalPending) "继续卸载" else "卸载 / 切换系统")
        }
    }
    if (showProxy) FrameworkProxyDialog(frameworkProxy, { acceleration = frameworkProxy.enabled }) { showProxy = false }
    if (showPackages) MaintenancePackagesSheet(runtime, idle, install = { packages ->
        if (dispatch(EnvironmentAction.INSTALL_BASE, packages = packages)) showPackages = false
    }) { showPackages = false }
    if (showMirrors) {
        var options by remember { mutableStateOf(runtime.installOptions()) }
        var error by remember { mutableStateOf<String?>(null) }
        ModalBottomSheet(onDismissRequest = { showMirrors = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeading("软件源", "验证所选镜像的签名索引后生效。")
                AptMirrorFields(options) { options = it; error = null }
                error?.let { ErrorNotice(it) }
                Button(onClick = {
                    try {
                        options.validate()
                        if (dispatch(EnvironmentAction.SWITCH_MIRROR, options)) showMirrors = false
                    } catch (failure: Exception) { error = failure.message }
                }, enabled = idle, modifier = Modifier.fillMaxWidth()) { Text("验证并切换") }
            }
        }
    }
    confirmation?.let { action ->
        val uninstall = action == EnvironmentAction.UNINSTALL
        val detail = when (action) {
            EnvironmentAction.UNINSTALL -> "配置、运行数据、插件与框架项目会保留在 App 内，下次安装时恢复。Linux 系统、系统软件包和手动放在框架目录外的文件会移除。"
            EnvironmentAction.UPDATE_FRAMEWORK -> "检查本地修改后，从 release 分支快进更新并重新安装框架依赖。更新前的提交会保存在版本管理的回退检查点。"
            EnvironmentAction.INSTALL_BASE -> "从已选 APT 软件源安装或更新 Git、Python、构建工具与 Redis。"
            EnvironmentAction.INSTALL_MEDIA -> "通过已选 APT 软件源安装或更新 FFmpeg 和所需软件包。"
            EnvironmentAction.INSTALL_BROWSER -> if (state.distribution == LinuxDistribution.DEBIAN)
                "通过已选 Debian 源安装 Chromium 和中文字体。框架下次启动时会自动使用。"
            else "下载并校验 Chrome for Testing 无头浏览器，通过已选 APT 源补齐依赖与中文字体。框架下次启动时会自动使用。"
            else -> action.label
        }
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(action.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(detail)
                    if (action == EnvironmentAction.UPDATE_FRAMEWORK) TextButton({
                        confirmation = null
                        showProxy = true
                    }) { Text("配置更新代理") }
                    if (uninstall) OutlinedButton({
                        chooseAfterUninstall = dispatch(action)
                        confirmation = null
                    }, enabled = idle, modifier = Modifier.fillMaxWidth()) { Text("卸载并选择新系统") }
                }
            }, confirmButton = {
                TextButton(onClick = { dispatch(action); confirmation = null }, enabled = idle) {
                    Text(if (uninstall) "保留项目并卸载" else "开始")
                }
            }, dismissButton = { TextButton({ confirmation = null }) { Text("取消") } })
    }
    if (showReport && state.maintenanceReport != null) AlertDialog(onDismissRequest = { showReport = false },
        title = { Text("维护结果") },
        text = {
            SelectionContainer {
                Text(state.maintenanceReport, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton({ showReport = false }) { Text("完成") } })
}

@Composable
private fun MaintenanceTile(icon: ImageVector, title: String, detail: String, enabled: Boolean, modifier: Modifier,
                            longClick: (() -> Unit)? = null, click: () -> Unit) {
    Surface(modifier = modifier.heightIn(min = 92.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(18.dp), border = surfaceOutline()) {
        Column(Modifier.fillMaxWidth().combinedClickable(enabled = enabled || longClick != null,
            onClick = { if (enabled) click() else longClick?.invoke() }, onLongClick = longClick,
            onLongClickLabel = if (longClick != null) "配置更新代理" else null).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
