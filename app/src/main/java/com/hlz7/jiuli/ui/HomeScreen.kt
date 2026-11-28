package com.hlz7.jiuli.ui

import android.os.Debug
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hlz7.jiuli.protocol.ProtocolUiState
import com.hlz7.jiuli.runtime.RuntimeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Calendar

private data class ResourceSnapshot(val pssBytes: Long = 0, val freeBytes: Long = 0, val elapsed: Long = 0)

@Composable
fun HomeScreen(state: RuntimeState, protocols: ProtocolUiState, onStart: () -> Unit, onStop: () -> Unit,
               onInstall: () -> Unit, onEnvironment: () -> Unit, onMessages: () -> Unit, onFiles: () -> Unit,
               onRestart: () -> Unit, onManagement: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val headingDuration = motionDuration(200)
    val resources by produceState(ResourceSnapshot(), lifecycle, state.startedAtElapsedMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = withContext(Dispatchers.IO) {
                    ResourceSnapshot(Debug.getPss() * 1024, context.filesDir.usableSpace,
                        if (state.startedAtElapsedMs > 0) SystemClock.elapsedRealtime() - state.startedAtElapsedMs else 0)
                }
                delay(5_000)
            }
        }
    }
    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..10 -> "早上好"
            in 11..13 -> "中午好"
            in 14..18 -> "下午好"
            else -> "晚上好"
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageIntro("$greeting，欢迎回来", "你的 JiuLi，尽在掌握。") }
        item {
            val heroColor by animateColorAsState(
                if (state.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                tween(motionDuration(450)), label = "service-color")
            val heroInk = if (state.running) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary
            Surface(shape = RoundedCornerShape(28.dp), color = heroColor) {
                Box {
                    Canvas(Modifier.matchParentSize()) {
                        val center = androidx.compose.ui.geometry.Offset(size.width * .98f, size.height * .15f)
                        drawCircle(heroInk.copy(alpha = .06f), size.width * .48f, center)
                        drawCircle(heroInk.copy(alpha = .09f), size.width * .32f, center, style = Stroke(1.dp.toPx()))
                        drawCircle(heroInk.copy(alpha = .08f), size.width * .40f, center, style = Stroke(1.dp.toPx()))
                    }
                    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(19.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Icon(Icons.Rounded.SmartToy, null, Modifier.size(19.dp), tint = heroInk.copy(alpha = .85f))
                                Text("JIULI SERVICE", color = heroInk.copy(alpha = .85f), fontSize = 11.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Surface(color = heroInk.copy(alpha = .12f), shape = CircleShape) {
                                Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(6.dp).background(
                                        if (state.running) Color(0xFFABE6BE) else Color(0xFFE7D29C), CircleShape))
                                    Text(if (state.busy) "处理中" else if (state.running) "运行中" else "未启动",
                                        color = heroInk, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnimatedContent(state.running, transitionSpec = {
                                fadeIn(tween(headingDuration)) togetherWith fadeOut(tween(headingDuration / 2))
                            }, label = "service-heading") { running ->
                                Text(if (running) "机器人正在运行" else if (state.installed) "准备就绪，随时出发" else "开启你的 JiuLi",
                                    color = heroInk, style = MaterialTheme.typography.headlineSmall)
                            }
                            Text(when {
                                state.busy -> state.phase
                                state.running -> "已持续运行 ${formatUptime(resources.elapsed)}"
                                state.installed -> "启动本机服务，或前往消息中心管理会话。"
                                else -> "先准备运行环境，再连接你的消息平台。"
                            }, color = heroInk.copy(alpha = .82f), style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = if (!state.installed) onInstall else if (state.running) onStop else onStart,
                                enabled = !state.busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(15.dp), colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary)) {
                                Icon(if (!state.installed) Icons.Rounded.Download else if (state.running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    null, Modifier.size(20.dp))
                                Spacer(Modifier.width(7.dp))
                                Text(if (!state.installed) "安装环境" else if (state.running) "停止服务" else "启动服务")
                            }
                            OutlinedButton(onClick = if (state.running) onRestart else onEnvironment,
                                enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp),
                                shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, heroInk.copy(alpha = .45f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = heroInk)) {
                                Icon(if (state.running) Icons.Rounded.RestartAlt else Icons.Rounded.Terminal, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.running) "重启" else "管理")
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ResourceCard(Icons.Rounded.Memory, "应用内存", if (resources.pssBytes == 0L) "—" else formatBytes(resources.pssBytes),
                    "Android 应用占用", Modifier.weight(1f))
                ResourceCard(Icons.Rounded.Storage, "可用存储", if (resources.freeBytes == 0L) "—" else formatBytes(resources.freeBytes),
                    "本机剩余空间", Modifier.weight(1f))
            }
        }
        if (state.error != null) item { ErrorNotice(state.error) }
        item { SectionHeading("工作台", "运行、会话和文件，各就其位") }
        item { LinkRow(Icons.Rounded.DashboardCustomize, "管理工作台", "仪表盘 · 插件 · 数据库 · 版本 · 账号", onManagement) }
        item { LinkRow(Icons.AutoMirrored.Rounded.Message, "消息中心", "${protocols.configs.size} 个协议连接 · ${protocols.sessions.size} 个会话",
            onMessages, badge = if (protocols.activeIndex >= 0) protocols.status else "打开") }
        item { LinkRow(Icons.Rounded.Terminal, "运行环境", if (state.installed) "Ubuntu · Node.js · pnpm 已就绪" else "分步安装 · 实时日志 · 手动触发",
            onEnvironment, badge = if (state.installed) "已安装" else "去准备") }
        item { LinkRow(Icons.Rounded.FolderOpen, "框架文件", state.workspacePath ?: "选择自己的文件夹，查看数据与插件", onFiles) }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PhonelinkLock, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text("本机运行 · 消息加密存储", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ResourceCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, value: String, hint: String,
                         modifier: Modifier) {
    Surface(modifier, shape = CardShape, color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(icon, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(value, style = MaterialTheme.typography.titleLarge)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
