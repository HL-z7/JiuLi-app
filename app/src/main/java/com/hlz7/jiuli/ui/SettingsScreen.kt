package com.hlz7.jiuli.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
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

@Composable
fun SettingsScreen(state: RuntimeState, protocols: ProtocolUiState, appearance: Appearance, onAppearance: (Appearance) -> Unit,
                   onHeap: (Int) -> Unit, workspace: WorkspaceActions, onMessages: () -> Unit, onDocs: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageIntro("设成你喜欢的样子", "外观、存储与运行偏好。") }
        item {
            Panel {
                SectionHeading("外观", "使用 Android 原生组件与手势")
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(appearance.theme == mode, { onAppearance(appearance.copy(theme = mode)) },
                            label = { Text(mode.label) }, modifier = Modifier.weight(1f),
                            leadingIcon = {
                                Icon(when (mode) {
                                    ThemeMode.SYSTEM -> Icons.Rounded.BrightnessAuto
                                    ThemeMode.LIGHT -> Icons.Rounded.LightMode
                                    ThemeMode.DARK -> Icons.Rounded.DarkMode
                                }, null, Modifier.size(16.dp))
                            })
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("减少动效", style = MaterialTheme.typography.titleSmall)
                        Text("关闭页面滑动与界面过渡", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(appearance.reduceMotion, { onAppearance(appearance.copy(reduceMotion = it)) })
                }
            }
        }
        item { SectionHeading("存储与运行") }
        item { AppearancePanel(appearance, onAppearance) }
        item { WorkspaceCard(state, workspace) }
        item { StoragePanel() }
        item { AppUpdatePanel() }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTile(Icons.Rounded.Memory)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Node.js 内存上限", style = MaterialTheme.typography.titleMedium)
                        Text("下次启动服务时生效", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                var heap by remember(state.heapMb) { mutableFloatStateOf(state.heapMb.toFloat()) }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${heap.roundToInt()}", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
                    Text("MB", Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    StatusPill(if (state.heapMb <= 768) "轻量运行" else "较大内存")
                }
                Slider(heap, { heap = (it / 128).roundToInt() * 128f }, valueRange = 128f..2048f, steps = 14,
                    onValueChangeFinished = { onHeap(heap.roundToInt().coerceIn(128, 2048)) })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("128 MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("2048 MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("低内存手机建议 384–768 MB。这个值限制 Node.js 堆，不代表整个进程的总内存。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { SectionHeading("连接与帮助") }
        item { LinkRow(Icons.AutoMirrored.Rounded.Message, "协议管理", "${protocols.configs.size} 个已保存连接 · ${protocols.status}", onMessages) }
        item { LinkRow(Icons.AutoMirrored.Rounded.HelpOutline, "使用文档", "JiuLi 安装、配置与常见问题", onDocs) }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTile(Icons.Rounded.Security)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("隐私与本地数据", style = MaterialTheme.typography.titleSmall)
                        Text("访问令牌和本机消息历史以 Android Keystore AES-GCM 加密。共享文件夹保存的是可直接访问的文件副本。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("JiuLi for Android", style = MaterialTheme.typography.titleSmall)
                Text("版本 $version · Kotlin / Jetpack Compose", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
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
                Text("共享目录可用质感文件等文件管理器查看。Linux 环境仍在内部存储运行，启动前导入共享更改，停止后导出最新文件。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("修改共享文件前请先停止服务；运行期间不是实时同步。同步按文件合并，不会自动删除另一侧的多余文件。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.workspaceName != null) TextButton(onClick = actions.clear, enabled = editable) { Text("取消文件夹授权") }
            }
        }
    }
}
