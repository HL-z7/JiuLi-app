package com.hlz7.jiuli.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
fun StoragePanel(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val storage = remember { AppStorage(context) }
    val scope = rememberCoroutineScope()
    var total by remember { mutableLongStateOf(0) }
    var entries by remember { mutableStateOf(emptyList<StorageBucket>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun refresh(resultMessage: String? = null) { scope.launch {
        busy = true
        try {
            val result = storage.inspect(); total = result.first; entries = result.second
            selected = entries.filter { it.defaultSelected && it.blocked == null && it.bytes > 0L }.map { it.id }.toSet()
            message = resultMessage ?: if (storage.skippedEntries > 0) "统计时跳过 ${storage.skippedEntries} 个不可访问的条目，占用值为估算。" else null
        }
        catch (failure: Exception) { message = failure.message }
        finally { busy = false }
    } }
    LaunchedEffect(Unit) { refresh() }
    Dialog(onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars()
        Surface(Modifier.fillMaxSize().then(entranceMotion("storage-manager", panel = true)), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        WorkspaceHeader("存储管理", "查看占用与可清理内容") {
            IconButton(onClick = { refresh() }, enabled = !busy) { Icon(Icons.Rounded.Refresh, "重新统计") }
            IconButton(onClick = onDismiss, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭存储管理") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
        val cleanable = entries.filter { it.blocked == null }
        val cacheIds = setOf("downloads", "media", "exports", "updates", "wallpapers", "aptArchives", "aptIndexes", "runtimeTemp")
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Panel {
                    Text(formatBytes(total), style = MaterialTheme.typography.headlineMedium)
                    Text("应用与私有数据 · 当前可清理约 ${formatBytes(cleanable.sumOf { it.bytes })}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row {
                        TextButton({ selected = cleanable.filter { it.id in cacheIds && it.bytes > 0 }.map { it.id }.toSet() },
                            enabled = !busy) { Text("选择缓存") }
                        TextButton({ selected = emptySet() }, enabled = !busy && selected.isNotEmpty()) { Text("取消选择") }
                    }
                }
            }
            for ((label, group) in listOf("缓存与下载" to entries.filter { it.id in cacheIds },
                "历史记录与本地保存" to entries.filterNot { it.id in cacheIds })) {
                if (group.isEmpty()) continue
                item { Text(label, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium) }
                items(group, key = { it.id }) { entry ->
                    val enabled = !busy && entry.blocked == null && entry.bytes > 0
                    val toggle = { checked: Boolean -> selected = if (checked) selected + entry.id else selected - entry.id }
                    Surface(onClick = { toggle(entry.id !in selected) }, enabled = enabled, shape = CardShape,
                        color = if (entry.id in selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = surfaceOutline()) {
                        Row(Modifier.fillMaxWidth().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(entry.id in selected, onCheckedChange = toggle, enabled = enabled)
                            Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                                Text(entry.blocked ?: entry.description, style = MaterialTheme.typography.bodySmall,
                                    color = if (entry.blocked != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(formatBytes(entry.bytes), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelLarge)
                        }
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
            if (selected.any { it !in setOf("downloads", "media", "exports", "updates", "wallpapers", "aptArchives", "aptIndexes", "runtimeTemp") })
                "\n所选项包含历史记录或恢复副本，清理后无法恢复。" else "") },
        confirmButton = { TextButton(onClick = {
            confirm = false; busy = true
            scope.launch {
                try {
                    val result = storage.clean(selected)
                    val skipped = entries.mapNotNull { item -> result.skipped[item.id]?.let { "${item.name}：$it" } }.joinToString("\n")
                    refresh("已清理 ${formatBytes(result.bytes)}" +
                        if (skipped.isBlank()) "" else "\n$skipped")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { message = failure.message ?: "清理失败"; busy = false }
            }
        }) { Text("确认清理") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("保留") } })
}

internal fun openVerifiedInstaller(context: android.content.Context, apk: java.io.File, automatic: Boolean): String? = try {
    if (!apk.isFile) {
        "安装包已清理，请重新下载"
    } else if (!context.packageManager.canRequestPackageInstalls()) {
        if (!automatic) context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        "请在更新页授权安装来源，再点击安装"
    } else {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        null
    }
} catch (failure: Exception) { failure.message ?: "无法打开系统安装程序" }

@Composable
fun AppUpdatePanel() {
    val context = LocalContext.current
    val updates = remember { AppUpdates.get(context) }
    val state by updates.state.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<Pair<SourceRelease, ReleaseAsset>?>(null) }
    var checksum by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var history by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val current = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val releases = remember(state.releases) {
        state.releases.filter { UpdateVersion.parse(it.tag) != null && it.assets.any { asset -> asset.name.endsWith(".apk", true) } }
            .sortedWith { a, b -> UpdateVersion.compare(b.tag, a.tag) ?: 0 }
    }
    val scope = rememberCoroutineScope()
    var saveInProgress by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        val source = state.apk
        if (uri != null && source != null) scope.launch {
            try {
                saveInProgress = true
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("无法写入目标文件")
                    output.use { destination -> source.inputStream().use { it.copyTo(destination) } }
                }
                message = "APK 已保存"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "无法保存 APK" }
            finally { saveInProgress = false }
        }
    }
    fun offer(release: SourceRelease, asset: ReleaseAsset) {
        message = null
        if (asset.sha256.matches(Regex("[a-fA-F0-9]{64}"))) updates.download(release, asset, asset.sha256)
        else { selected = release to asset; checksum = asset.sha256 }
    }
    Panel {
        SectionHeading("JiuLi App 更新", "当前版本 $current")
        if (state.phase.isNotBlank()) Text(state.phase, style = MaterialTheme.typography.bodySmall)
        (message ?: state.error)?.let { ErrorNotice(it) }
        val apk = state.apk
        if (apk != null && !state.busy) {
            if (state.apkInstallable) Button(onClick = {
                message = openVerifiedInstaller(context, apk, automatic = false)
            }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.InstallMobile, null); Spacer(Modifier.width(8.dp)); Text("安装已验证的更新")
            }
            OutlinedButton(onClick = { export.launch("JiuLi-${state.apkTag.orEmpty().removePrefix("v")}.apk") },
                enabled = !saveInProgress, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(8.dp)); Text("保存已验证的 APK")
            }
        }
        if (state.busy) {
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = updates::cancel) { Text("取消") }
        } else OutlinedButton(onClick = updates::check) { Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(7.dp)); Text("检查更新") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("下载完成后跳转安装", style = MaterialTheme.typography.titleSmall)
                Text("验证通过后打开系统安装页，由你确认安装。", style = MaterialTheme.typography.bodySmall)
            }
            Switch(state.autoInstall, updates::setAutoInstall,
                modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = "下载后自动打开安装页" })
        }
        releases.firstOrNull()?.let { newest ->
            Text("最新发布 · ${newest.tag}", style = MaterialTheme.typography.titleMedium)
            ReleaseDownloads(newest, state, saveInProgress, ::offer)
            val changes = remember(newest.notes) { latestReleaseChanges(newest.notes) }
            Text("更新内容", style = MaterialTheme.typography.titleSmall)
            if (changes.isEmpty()) Text("发布者没有填写本版变更，可查看发行说明中的完整提交链接。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else MarkdownContent(changes, { text ->
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("更新内容", text))
            }, fontSize = 14)
            val older = releases.drop(1)
            if (older.isNotEmpty()) {
                TextButton({ history = !history }, modifier = Modifier.fillMaxWidth()) {
                    Icon(if (history) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                    Spacer(Modifier.width(8.dp)); Text("选择历史版本（${older.size}）")
                }
                androidx.compose.animation.AnimatedVisibility(history, enter = expandingPanelEnter(), exit = expandingPanelExit()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        older.forEach { release ->
                            HorizontalDivider()
                            Text(release.name.ifBlank { release.tag }, style = MaterialTheme.typography.titleSmall)
                            ReleaseDownloads(release, state, saveInProgress, ::offer)
                        }
                    }
                }
            }
        }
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
        }, enabled = !state.busy && !saveInProgress && checksum.matches(Regex("[a-fA-F0-9]{64}"))) { Text("下载并验证") } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } })
    }
}

internal fun latestReleaseChanges(notes: String): String {
    val lines = notes.lineSequence().toList()
    val section = lines.indexOfFirst { it.trim().matches(Regex("#{1,3}\\s*更新内容")) }
    val body = if (section < 0) lines else lines.drop(section + 1)
        .takeWhile { !it.trimStart().startsWith("## ") }
    return body.filterNot { line ->
        val info = line.trim()
        info.startsWith("**Full Changelog**", true) || info.startsWith("[查看完整提交](") ||
            info.startsWith("SHA-256:") || info.startsWith("Source:", true) ||
            (info.startsWith("Android ") && "arm64-v8a" in info)
    }.dropWhile(String::isBlank).take(18).joinToString("\n").trim().take(2200)
}

@Composable
private fun ReleaseDownloads(release: SourceRelease, state: AppUpdateState, saving: Boolean,
                             download: (SourceRelease, ReleaseAsset) -> Unit) {
    release.assets.filter { it.name.endsWith(".apk", true) }.forEach { asset ->
        FilledTonalButton(onClick = { download(release, asset) }, enabled = !state.busy && !saving,
            modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(8.dp))
            Text("下载 ${asset.name} · ${formatBytes(asset.size)}")
        }
    }
    var expanded by rememberSaveable(release.tag) { mutableStateOf(false) }
    TextButton({ expanded = true }) {
        Icon(Icons.Rounded.Description, null)
        Spacer(Modifier.width(8.dp)); Text("发行说明")
    }
    if (expanded) {
        ManagementDocument("${release.tag} 发行说明", { expanded = false }) {
            if (release.notes.isBlank()) Text("发布者没有为此版本填写说明。")
            else MarkdownDocument(release.notes)
        }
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
        Text("建议填写自己的 GitHub 访问令牌。匿名请求的额度较低，频繁检查或多人共用网络时更容易触发限流。私有仓库需要有读取权限的令牌。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable
internal fun GitHubDownloadProxyPanel() {
    val context = LocalContext.current
    val preferences = remember(context) { GitHubDownloadProxy(context) }
    var enabled by remember { mutableStateOf(preferences.enabled) }
    var address by rememberSaveable { mutableStateOf(preferences.customAddress) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    Panel {
        SectionHeading("GitHub 下载加速", "用于本机插件市场的公开资源")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("自动识别 GitHub 链接", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(enabled, { enabled = it; saved = false; error = null })
        }
        OutlinedTextField(address, { address = it; saved = false; error = null }, Modifier.fillMaxWidth(),
            label = { Text("自定义文件代理地址") }, placeholder = { Text(preferences.defaultAddress) },
            supportingText = { Text("留空使用 App 更新代理，支持 HTTPS 前缀、{url} 和 {encodedUrl}。Git 克隆需代理支持 Git 协议。") })
        Text("代理不可用时尝试直连。填写私库凭据后会直接连接仓库。", style = MaterialTheme.typography.bodySmall)
        error?.let { ErrorNotice(it) }
        Button(onClick = {
            try { preferences.save(enabled, address); saved = true; error = null }
            catch (failure: Exception) { error = failure.message ?: "保存失败" }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (saved) "已保存" else "保存下载设置") }
    }
}
