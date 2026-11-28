package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.RuntimeState
import com.hlz7.jiuli.runtime.WorkspaceFile
import com.hlz7.jiuli.runtime.RuntimeFiles
import kotlinx.coroutines.CancellationException

@Composable
fun FilesScreen(state: RuntimeState, runtime: RuntimeManager, actions: WorkspaceActions) {
    val compact = isCompactHeight()
    val context = LocalContext.current
    val repository = remember { RuntimeFiles(context) }
    var shared by rememberSaveable { mutableStateOf(state.workspaceName != null) }
    var path by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var loadedPath by remember { mutableStateOf<List<String>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var files by remember { mutableStateOf(emptyList<WorkspaceFile>()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<WorkspaceFile?>(null) }
    var selectedWorkspace by rememberSaveable { mutableStateOf(state.workspacePath) }
    LaunchedEffect(state.workspacePath) {
        if (selectedWorkspace != state.workspacePath) {
            path = emptyList(); query = ""; selectedWorkspace = state.workspacePath
            shared = state.workspaceName != null
        }
    }
    LaunchedEffect(path.toList(), shared, state.workspacePath, state.workspaceLastSyncAt, state.installed, refresh) {
        if (shared && state.workspaceName == null) { files = emptyList(); return@LaunchedEffect }
        loading = true
        error = null
        try {
            val loaded = repository.list(path.toList(), shared)
            loadedPath = path.toList()
            files = loaded
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            error = failure.message ?: "无法读取文件夹"
            loadedPath = path.toList()
            files = emptyList()
        }
        finally { loading = false }
    }
    BackHandler(path.isNotEmpty() && preview == null) { path = path.dropLast(1); query = "" }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 14.dp)) {
        PageIntro("框架文件", "运行目录与共享副本 · 全屏代码编辑。") {
            IconButton(onClick = { refresh++ }, enabled = !loading) { Icon(Icons.Rounded.Refresh, "刷新文件列表") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!shared, { shared = false; path = emptyList(); query = "" }, label = { Text("运行目录") })
            FilterChip(shared, { shared = true; path = emptyList(); query = "" }, label = { Text("共享目录") })
        }
        if (shared && state.workspaceName == null) {
            EmptyPanel(Icons.Rounded.FolderOpen, "给 JiuLi 一个自己的文件夹",
                "通过系统选择器授权一个目录。安装和同步后的文件，也能在质感文件等应用中直接查看。",
                action = {
                    ActionButton("选择文件夹", Icons.Rounded.CreateNewFolder, actions.choose,
                        enabled = !state.running && !state.busy)
                }, modifier = Modifier.weight(1f))
        } else {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(20.dp)) {
                if (compact) Row(Modifier.fillMaxWidth().padding(start = 13.dp, end = 5.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Icon(Icons.Rounded.FolderShared, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (shared) state.workspacePath.orEmpty() else "应用内部 · /root/jiuli", style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (!shared) "直接查看本机框架文件" else if (state.running) "上次同步的副本" else state.workspaceStatus,
                            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = actions.sync, enabled = state.workspaceName != null && state.installed && !state.running && !state.busy) {
                        Icon(Icons.Rounded.Sync, "同步文件", Modifier.size(20.dp))
                    }
                    IconButton(onClick = if (shared) actions.open else actions.choose) {
                        Icon(if (shared) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Rounded.FolderShared,
                            if (shared) "在外部文件管理器打开" else "选择共享文件夹", Modifier.size(20.dp))
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.FolderShared, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(if (shared) state.workspacePath.orEmpty() else "应用内部 · /root/jiuli", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = if (shared) actions.open else actions.choose, modifier = Modifier.size(32.dp)) {
                                Icon(if (shared) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Rounded.FolderShared,
                                    if (shared) "在外部文件管理器打开" else "选择共享文件夹", Modifier.size(18.dp))
                            }
                        }
                        Text(if (!shared) "文本文件使用全屏编辑器；停止框架后可保存。"
                            else if (state.running) "服务运行中 · 这里显示上次同步的副本" else state.workspaceStatus,
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = actions.sync, enabled = state.workspaceName != null && state.installed && !state.running && !state.busy) {
                                Icon(Icons.Rounded.Sync, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text("同步文件")
                            }
                            TextButton(onClick = actions.choose, enabled = !state.running && !state.busy) { Text(if (shared) "更换目录" else "共享设置") }
                        }
                    }
                }
            }
            state.workspaceError?.let { ErrorNotice(it) }
            val breadcrumbs: @Composable (Modifier) -> Unit = { modifier ->
                Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { path = emptyList(); query = "" }) { Text("JiuLi") }
                    path.forEachIndexed { index, part ->
                        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { path = path.take(index + 1); query = "" }) { Text(part) }
                    }
                }
            }
            val search: @Composable (Modifier) -> Unit = { modifier ->
                OutlinedTextField(query, { query = it }, modifier, singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("筛选当前目录…") },
                    shape = RoundedCornerShape(16.dp))
            }
            if (compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                breadcrumbs(Modifier.weight(1f))
                search(Modifier.weight(1f))
            } else {
                breadcrumbs(Modifier.fillMaxWidth())
                search(Modifier.fillMaxWidth())
            }
            error?.let { ErrorNotice(it) }
            if (loading && files.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                val duration = motionDuration(230)
                AnimatedContent(loadedPath to files, contentKey = { it.first }, modifier = Modifier.weight(1f), transitionSpec = {
                    val direction = if (targetState.first.size >= initialState.first.size) 1 else -1
                    (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { direction * it / 15 }) togetherWith fadeOut(tween(duration / 2))
                }, label = "file-directory") { (directoryPath, directoryFiles) ->
                    val filtered = directoryFiles.filter { it.name.contains(query, ignoreCase = true) }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (directoryPath.isNotEmpty()) item {
                            TextButton(onClick = { path = directoryPath.dropLast(1); query = "" }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(17.dp))
                                Spacer(Modifier.width(7.dp)); Text("返回上一级")
                            }
                        }
                        if (filtered.isEmpty()) item {
                            EmptyPanel(Icons.Rounded.FolderOpen, if (query.isEmpty()) "这个目录还没有文件" else "没有匹配的文件",
                                if (!state.installed) "安装完成后将导出初始配置；也可以先在这里放入已有文件。"
                                else "停止服务后点击「同步文件」，或在外部文件管理器中添加。")
                        }
                        items(filtered, key = { it.uri.toString() }) { file ->
                            Surface(onClick = {
                                if (file.isDirectory) { path = directoryPath + file.name; query = "" }
                                else if (isTextFile(file.name)) context.startActivity(Intent(context, EditorActivity::class.java)
                                    .putStringArrayListExtra("path", ArrayList(directoryPath + file.name)).putExtra("shared", shared))
                                else preview = file
                            }, enabled = !loading, color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.animateItem(fadeInSpec = tween(motionDuration(160)),
                                    placementSpec = tween(motionDuration(260)), fadeOutSpec = tween(motionDuration(120)))) {
                                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                                    IconTile(if (file.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                                        tint = if (file.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                        container = if (file.isDirectory) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        val description = if (directoryPath.isEmpty()) when (file.name) {
                                            "config" -> "框架与账号配置"
                                            "data" -> "运行数据与持久化文件"
                                            "plugins" -> "插件目录与插件配置"
                                            else -> "文件夹"
                                        } else if (file.isDirectory) "文件夹" else formatBytes(file.size)
                                        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(if (file.isDirectory) Icons.Rounded.ChevronRight else Icons.Rounded.Visibility, null,
                                        Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    preview?.let { file ->
        FilePreview(file, path + file.name, repository, shared, onDismiss = { preview = null })
    }
}

@Composable
private fun FilePreview(file: WorkspaceFile, path: List<String>, repository: RuntimeFiles, shared: Boolean, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    LaunchedEffect(path) {
        try { text = repository.read(path, shared).text }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "无法预览文件" }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${formatBytes(file.size)} · 只读预览", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "关闭文件预览") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (text != null) SelectionContainer {
                        Text(text!!.ifEmpty { "（空文件）" }, Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    } else if (error != null) ErrorNotice(error!!)
                    else CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText(file.name, text.orEmpty().take(120_000)))
                    }, enabled = text != null) { Text("复制文本") }
                    FilledTonalButton(onClick = {
                        runCatching {
                            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase())
                            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(file.uri, if (text != null) "text/plain" else mime ?: file.mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }.onFailure { error = "未找到能打开此文件的应用" }
                    }) { Text("外部打开") }
                }
                if (text != null && error != null) Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private fun isTextFile(name: String): Boolean = name.startsWith('.') || name.substringAfterLast('.', "").lowercase() in
    setOf("txt", "log", "md", "markdown", "json", "jsonc", "yaml", "yml", "js", "mjs", "cjs", "jsx", "ts", "tsx",
        "vue", "html", "htm", "css", "scss", "less", "py", "sql", "xml", "ini", "conf", "env", "properties", "toml", "sh", "bat")
