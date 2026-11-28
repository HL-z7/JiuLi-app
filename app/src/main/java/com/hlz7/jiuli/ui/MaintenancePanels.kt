package com.hlz7.jiuli.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun StoragePanel() {
    val context = LocalContext.current
    val storage = remember { AppStorage(context) }
    val scope = rememberCoroutineScope()
    var total by remember { mutableLongStateOf(0) }
    var entries by remember { mutableStateOf(emptyList<StorageBucket>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun refresh() { scope.launch {
        busy = true
        try { val result = storage.inspect(); total = result.first; entries = result.second; selected = entries.filter { it.defaultSelected }.map { it.id }.toSet() }
        catch (failure: Exception) { message = failure.message }
        finally { busy = false }
    } }
    LaunchedEffect(Unit) { refresh() }
    Panel {
        SectionHeading("App 存储", "应用本体与私有数据约 ${formatBytes(total)}")
        Text(message ?: "按类别选择清理；运行环境、配置、插件与账号凭据不会作为缓存清理。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { open = true; refresh() }, enabled = !busy) { Icon(Icons.Rounded.CleaningServices, null); Spacer(Modifier.width(7.dp)); Text("管理存储占用") }
    }
    if (open) AlertDialog(onDismissRequest = { if (!busy) open = false }, title = { Text("选择要清理的内容") }, text = {
        LazyColumn(Modifier.heightIn(max = 470.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries, key = { it.id }) { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(entry.id in selected, { selected = if (it) selected + entry.id else selected - entry.id }, enabled = !busy)
                    Column(Modifier.weight(1f)) {
                        Text("${entry.name} · ${formatBytes(entry.bytes)}", style = MaterialTheme.typography.titleSmall)
                        Text(entry.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { confirm = true }, enabled = !busy && selected.isNotEmpty()) {
        Text("清理 ${formatBytes(entries.filter { it.id in selected }.sumOf { it.bytes })}")
    } }, dismissButton = { TextButton(onClick = { open = false }, enabled = !busy) { Text("关闭") } })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清理选中的内容？") },
        text = { Text(entries.filter { it.id in selected }.joinToString("\n") { "${it.name}：${formatBytes(it.bytes)}" } +
            if (selected.any { it in setOf("stickers", "outgoing", "backups") }) "\n所选项包含主动保存的内容或恢复副本，删除后无法从本机恢复。" else "") },
        confirmButton = { TextButton(onClick = {
            confirm = false; busy = true
            scope.launch {
                try { val bytes = storage.clean(selected); message = "已清理 ${formatBytes(bytes)}"; open = false }
                catch (failure: Exception) { message = failure.message ?: "清理失败"; open = false }
                finally { busy = false; refresh() }
            }
        }) { Text("确认清理") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("保留") } })
}

@Composable
fun AppUpdatePanel() {
    val context = LocalContext.current
    val updates = remember { AppUpdates.get(context) }
    val state by updates.state.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<Pair<SourceRelease, ReleaseAsset>?>(null) }
    var checksum by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val current = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Panel {
        SectionHeading("JiuLi App 更新", "当前版本 $current · 来源 HL-z7/JiuLi-app")
        if (state.phase.isNotBlank()) Text(state.phase, style = MaterialTheme.typography.bodySmall)
        (message ?: state.error)?.let { ErrorNotice(it) }
        if (state.busy) {
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = updates::cancel) { Text("取消") }
        } else OutlinedButton(onClick = updates::check) { Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(7.dp)); Text("检查更新") }
        state.releases.take(5).forEach { release ->
            Text(release.name.ifBlank { release.tag }, style = MaterialTheme.typography.titleSmall)
            Text(release.notes.take(600), style = MaterialTheme.typography.bodySmall, maxLines = 6)
            release.assets.filter { it.name.endsWith(".apk", true) }.forEach { asset ->
                TextButton(onClick = { selected = release to asset; checksum = asset.sha256 }, enabled = !state.busy) {
                    Text("${asset.name} · ${formatBytes(asset.size)}")
                }
            }
        }
        if (state.apk != null && !state.busy) Button(onClick = {
            try {
                if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    message = "授权安装来源后，返回再次点击安装"
                } else {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", state.apk!!)
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
            } catch (failure: Exception) { message = failure.message ?: "无法打开安装程序" }
        }) { Text("安装已验证的更新") }
        Text("私库密钥和下载代理复用「NC 安装来源」配置。下载后还会校验 SHA-256、包名、版本号与签名。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    selected?.let { (release, asset) ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("下载 ${release.tag}") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(asset.name)
                OutlinedTextField(checksum, { checksum = it }, label = { Text("APK SHA-256") }, supportingText = { Text("使用 GitHub 元数据或发布者提供的校验值") })
            }
        }, confirmButton = { TextButton(onClick = {
            updates.download(release, asset, checksum.trim()); selected = null
        }, enabled = checksum.matches(Regex("[a-fA-F0-9]{64}"))) { Text("下载并验证") } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } })
    }
}
