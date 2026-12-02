package com.hlz7.jiuli.ui

import android.os.Debug
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.protocol.*
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
fun HomeScreen(state: RuntimeState, protocols: ProtocolUiState, onStart: () -> Unit, onStop: () -> Unit,
               onInstall: () -> Unit, onEnvironment: () -> Unit, onMessages: () -> Unit, onFiles: () -> Unit,
               onRestart: () -> Unit, onForce: (Boolean) -> Unit, onManagement: (ManagementTab) -> Unit, runtime: RuntimeManager) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dashboardPreferences = remember { context.getSharedPreferences("dashboard", android.content.Context.MODE_PRIVATE) }
    var sourceKey by rememberSaveable { mutableStateOf(dashboardPreferences.getString("source", "local").orEmpty()) }
    val source = protocols.configs.firstOrNull { it.kind == ProtocolKind.ICQQ_WEB && MessageIdentity.profileKey(it) == sourceKey }
    var sourceMenu by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var appMemory by remember { mutableLongStateOf(0) }
    var device by remember { mutableStateOf(JSONObject()) }
    var localInfo by remember { mutableStateOf<JSONObject?>(null) }
    var forceConfirmation by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); refresh++ } }
    LaunchedEffect(source, refresh, state.running) {
        loading = true; error = null
        try {
            appMemory = withContext(Dispatchers.IO) { Debug.getPss() * 1024 }
            device = withContext(Dispatchers.IO) { DeviceSnapshot.read(context) }
            if (source == null && state.running) localInfo = runCatching { PanelApi.local(context).call("/api/system-info") }.getOrNull()
            info = source?.let { PanelApi(it).call("/api/system-info") }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message }
        finally { loading = false }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp + LocalNavigationClearance.current), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            WorkspaceHeader("仪表盘", source?.let { "远程 · ${it.selfId}" } ?: "本机运行与资源") {
                Box {
                    TextButton(onClick = { sourceMenu = true }) { Text(if (source == null) "本机" else "远程"); Icon(Icons.Rounded.ExpandMore, null) }
                    DropdownMenu(sourceMenu, { sourceMenu = false }) {
                        DropdownMenuItem(text = { Text("本机 JiuLi") }, onClick = {
                            sourceKey = "local"; dashboardPreferences.edit().putString("source", sourceKey).apply(); sourceMenu = false
                        })
                        protocols.configs.filter { it.kind == ProtocolKind.ICQQ_WEB }.forEach { config ->
                            DropdownMenuItem(text = { Text("icqq · ${config.selfId}") }, onClick = {
                                sourceKey = MessageIdentity.profileKey(config)
                                dashboardPreferences.edit().putString("source", sourceKey).apply(); sourceMenu = false
                            })
                        }
                    }
                }
                IconButton(onClick = { refresh++ }) { Icon(Icons.Rounded.Refresh, "刷新仪表盘") }
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { text -> item { ErrorNotice(text) } }
        if (source == null) state.error?.let { text -> item { ErrorNotice(text) } }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Icons.Rounded.SmartToy)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(if (source == null) "JiuLi 本机服务" else "远程控制台", style = MaterialTheme.typography.titleMedium)
                        Text(if (source == null) state.phase else source!!.baseUrl, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    }
                    StatusPill(if (source == null) { if (state.running) "运行中" else "已停止" } else if (info != null) "已连接" else "待连接", active = state.running || info != null)
                }
                if (source == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = if (!state.installed) onInstall else if (state.running) onStop else onStart, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                        Icon(if (!state.installed) Icons.Rounded.Download else if (state.running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(6.dp)); Text(if (!state.installed) "安装环境" else if (state.running) "停止服务" else "启动服务")
                    }
                    OutlinedButton(onClick = if (state.running) onRestart else onEnvironment, enabled = !state.busy) { Text(if (state.running) "重启" else "环境") }
                }
                if (source == null && state.installed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val canInterrupt = state.starting || !state.busy
                    OutlinedButton(onClick = { forceConfirmation = false }, modifier = Modifier.weight(1f),
                        enabled = canInterrupt && (state.running || state.starting)) {
                        Text("强制停止", color = if (canInterrupt && (state.running || state.starting))
                            MaterialTheme.colorScheme.error else LocalContentColor.current)
                    }
                    FilledTonalButton(onClick = { forceConfirmation = true }, modifier = Modifier.weight(1f),
                        enabled = canInterrupt) { Text("强制重启") }
                }
            }
        }
        item {
            val memory = info?.optJSONObject("memory")
            val cpu = info?.optJSONObject("cpu")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DashboardMetric(if (source == null) "应用内存" else "服务端内存", if (memory != null) formatBytes(memory.optLong("used")) else formatBytes(appMemory),
                    if (memory != null) "总量 ${formatBytes(memory.optLong("total"))}" else "Android PSS", Modifier.weight(1f))
                DashboardMetric(if (source == null) "可用空间" else "CPU 使用", if (cpu != null) "${cpu.opt("usagePercent") ?: "—"}%" else formatBytes(context.filesDir.usableSpace),
                    if (cpu != null) "${cpu.optInt("cores")} 核" else "设备剩余存储", Modifier.weight(1f))
            }
        }
        item {
            Panel {
                SectionHeading("运行概况")
                DashboardLine("协议连接", "${protocols.configs.size} 个 · ${protocols.status}")
                DashboardLine("会话", "${protocols.sessions.count { it.isGroup }} 个群聊 · ${protocols.sessions.count { !it.isGroup }} 个私聊")
                if (source == null) {
                    DashboardLine("Node 堆上限", "${state.heapMb} MiB")
                    DashboardLine("共享目录", state.workspacePath ?: "尚未设置")
                } else {
                    DashboardLine("机器人 / 插件", "${info?.optInt("botCount") ?: 0} / ${info?.optInt("pluginCount") ?: 0}")
                    DashboardLine("运行时间", formatUptime((info?.optLong("uptime") ?: 0) * 1000))
                    DashboardLine("Node.js", info?.optJSONObject("system")?.optString("nodeVersion").orEmpty())
                }
            }
        }
        item { SectionHeading("常用功能") }
        if (source == null) item {
            Panel {
                SectionHeading("设备与系统", device.optString("device"))
                DashboardLine("Android", device.optString("android"))
                DashboardLine("架构 / CPU", "${device.optString("arch")} · ${device.optInt("cores")} 核")
                val total = device.optLong("memoryTotal")
                val used = total - device.optLong("memoryAvailable")
                DashboardLine("系统内存", "${formatBytes(used)} / ${formatBytes(total)}")
                if (total > 0) LinearProgressIndicator(progress = { (used.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                DashboardLine("电池", "${device.optString("battery")} · ${if (device.optBoolean("charging")) "充电中" else "使用电池"}")
                DashboardLine("App / 框架", "${device.optString("appVersion")} / ${device.optString("frameworkVersion")}")
                DashboardLine("运行时长", if (state.running) formatUptime(android.os.SystemClock.elapsedRealtime() - state.startedAtElapsedMs) else "已停止")
                DashboardLine("Node.js", localInfo?.optString("node") ?: "启动框架后可读取")
            }
        }
        item { Panel {
            SectionHeading("协议与连接", "${protocols.configs.size} 个已保存连接")
            protocols.configs.forEachIndexed { index, config ->
                DashboardLine("${config.kind.label} · ${config.selfId}", if (index == protocols.activeIndex) protocols.status else "未连接")
                Text(config.baseUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            localInfo?.optJSONArray("bots")?.let { bots -> repeat(bots.length()) { index -> val bot = bots.getJSONObject(index)
                DashboardLine(bot.optString("nickname"), "${bot.optString("id")} · ${bot.optString("adapter")}")
            } }
            TextButton(onMessages) { Text("管理消息协议") }
        } }
        if (source == null) item { Panel {
            SectionHeading("配置概览", "只显示运行参数，不展示密码或令牌")
            DashboardLine("运行环境", if (state.installed) "已安装" else "未安装")
            DashboardLine("进程阶段", state.phase)
            DashboardLine("堆上限", "${state.heapMb} MiB")
            DashboardLine("配置文件", "${device.optInt("configFiles")} 个顶层配置")
            DashboardLine("共享状态", state.workspaceStatus)
            DashboardLine("同步时间", if (state.workspaceLastSyncAt > 0) formatTime(state.workspaceLastSyncAt, "MM-dd HH:mm") else "尚未同步")
            TextButton({ onManagement(ManagementTab.CONFIG) }) { Text("配置中心") }
        } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashboardShortcut("消息", Icons.Rounded.Forum, onMessages, Modifier.weight(1f))
                DashboardShortcut("文件", Icons.Rounded.FolderOpen, onFiles, Modifier.weight(1f))
                DashboardShortcut("日志 / 终端", Icons.Rounded.Terminal, onEnvironment, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashboardShortcut("插件市场", Icons.Rounded.Extension, { onManagement(ManagementTab.PLUGINS) }, Modifier.weight(1f))
                DashboardShortcut("数据库", Icons.Rounded.Storage, { onManagement(ManagementTab.DATABASE) }, Modifier.weight(1f))
                DashboardShortcut("账号管理", Icons.Rounded.ManageAccounts, { onManagement(ManagementTab.ACCOUNTS) }, Modifier.weight(1f))
            }
        }
        item { LinkRow(Icons.Rounded.Update, "框架与插件版本", "检查更新、查看提交、回退版本", { onManagement(ManagementTab.VERSIONS) }) }
        state.error?.let { text -> item { ErrorNotice(text) } }
        item { Spacer(Modifier.height(8.dp)) }
    }
    forceConfirmation?.let { restart ->
        val label = if (restart) "强制重启" else "强制停止"
        AlertDialog(onDismissRequest = { forceConfirmation = null }, title = { Text(label) }, text = {
            Text(if (restart) "结束本机框架进程树后直接从运行目录启动，跳过共享目录同步。未写盘的数据可能丢失。"
                else "结束本机框架进程树，跳过共享目录导出。未写盘的数据可能丢失。")
        }, confirmButton = { TextButton({ forceConfirmation = null; onForce(restart) }) { Text(label) } },
            dismissButton = { TextButton({ forceConfirmation = null }) { Text("取消") } })
    }
}

@Composable
private fun DashboardMetric(title: String, value: String, description: String, modifier: Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.surface.copy(alpha = .85f), shape = CardShape, border = surfaceOutline()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(description, style = MaterialTheme.typography.labelSmall)
        }
    }
}
@Composable
private fun DashboardLine(title: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(title, Modifier.width(95.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    }
}
@Composable
private fun DashboardShortcut(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, click: () -> Unit, modifier: Modifier) {
    Surface(onClick = click, modifier = modifier, shape = CardShape, color = MaterialTheme.colorScheme.surface.copy(alpha = .85f), border = surfaceOutline()) {
        Column(Modifier.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.labelMedium)
        }
    }
}
