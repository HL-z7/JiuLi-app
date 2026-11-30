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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun StoragePanel(initiallyOpen: Boolean = false) {
    val context = LocalContext.current
    val storage = remember { AppStorage(context) }
    val scope = rememberCoroutineScope()
    var total by remember { mutableLongStateOf(0) }
    var entries by remember { mutableStateOf(emptyList<StorageBucket>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var open by remember { mutableStateOf(initiallyOpen) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun refresh() { scope.launch {
        busy = true
        try {
            val result = storage.inspect(); total = result.first; entries = result.second
            selected = entries.filter { it.defaultSelected }.map { it.id }.toSet()
            message = if (storage.skippedEntries > 0) "已跳过 ${storage.skippedEntries} 个不可访问的系统条目；可清理类别仍可正常使用。" else null
        }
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
    if (open) Dialog(onDismissRequest = { if (!busy) open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background.copy(alpha = 1f)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        WorkspaceHeader("存储管理", "应用与私有数据约 ${formatBytes(total)}") {
            IconButton(onClick = { open = false }, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭存储管理") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(entries, key = { it.id }) { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(entry.id in selected, { selected = if (it) selected + entry.id else selected - entry.id }, enabled = !busy)
                    Column(Modifier.weight(1f)) {
                        Text("${entry.name} · ${formatBytes(entry.bytes)}", style = MaterialTheme.typography.titleSmall)
                        Text(entry.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (entries.isEmpty()) item { Text(if (busy) "正在统计可清理内容…" else "统计暂不可用，可返回重试") }
        }
        Button(onClick = { confirm = true }, enabled = !busy && selected.isNotEmpty(), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("清理选中内容 · ${formatBytes(entries.filter { it.id in selected }.sumOf { it.bytes })}")
        }
        }
        }
    }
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
        SectionHeading("JiuLi App 更新", "当前版本 $current")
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
        Text("使用本页独立的更新源配置。下载后校验 SHA-256、包名、版本号与签名。",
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

@Composable
fun AppUpdateSourcePanel() {
    val context = LocalContext.current
    val preferences = remember { AppUpdates.preferences(context) }
    var original by remember { mutableStateOf(runCatching { preferences.load() }.getOrDefault(ProtocolSource(repository = "HL-z7/JiuLi-app"))) }
    var repository by remember { mutableStateOf(original.repository) }
    var proxy by remember { mutableStateOf(original.proxy) }
    var key by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val updates = remember { AppUpdates.get(context) }
    val state by updates.state.collectAsStateWithLifecycle()
    Panel {
        SectionHeading("App 更新源", "与 NC 安装来源分别保存")
        OutlinedTextField(repository, { repository = it }, label = { Text("GitHub 仓库") },
            placeholder = { Text("HL-z7/JiuLi-app") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(proxy, { proxy = it }, label = { Text("GitHub 文件下载代理（选填）") },
            placeholder = { Text("https://proxy.example/{url}") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(key, { key = it }, label = { Text(if (original.token.isBlank()) "GitHub 密钥（私库需要）" else "新密钥（留空保留）") },
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
        if (original.token.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(removeKey, { removeKey = it }); Text("移除已保存的更新密钥")
        }
        Text("代理支持前缀、{url}、{encodedUrl}。默认代理用于公开附件，私库默认直连。密钥加密保存，仅发送给 GitHub API。", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                try {
                    val next = original.copy(repository = repository.trim(), proxy = proxy.trim(),
                        token = if (removeKey) "" else key.ifBlank { original.token })
                    preferences.save(next); original = next; key = ""; removeKey = false
                    updates.reset(); updates.check(); message = "更新源已保存"
                } catch (failure: Exception) { message = failure.message }
            }, enabled = !state.busy) { Text("保存更新设置") }
            TextButton(onClick = { repository = "HL-z7/JiuLi-app"; proxy = AppUpdates.DEFAULT_PROXY; message = "已填入默认值，保存后生效" }, enabled = !state.busy) { Text("恢复默认地址") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}
