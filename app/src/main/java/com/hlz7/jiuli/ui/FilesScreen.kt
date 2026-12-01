package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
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
import androidx.compose.ui.platform.LocalFocusManager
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
import com.hlz7.jiuli.runtime.RuntimeFileManager
import kotlinx.coroutines.CancellationException

@Composable
fun FilesScreen(state: RuntimeState, runtime: RuntimeManager, actions: WorkspaceActions,
                focused: Boolean = false, onFocus: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val repository = remember { RuntimeFiles(context) }
    val manager = remember { RuntimeFileManager(context) }
    var entryMenu by remember { mutableStateOf<WorkspaceFile?>(null) }
    var operation by remember { mutableStateOf<FileOperation?>(null) }
    var recycleBin by remember { mutableStateOf(false) }
    var shared by rememberSaveable { mutableStateOf(state.workspaceName != null) }
    var path by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    var files by remember(path, shared) { mutableStateOf(emptyList<WorkspaceFile>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember(path, shared) { mutableStateOf(true) }
    var error by remember(path, shared) { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<WorkspaceFile?>(null) }
    var menu by remember { mutableStateOf(false) }
    var folderSettings by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(path.toList(), shared, state.workspacePath, state.workspaceLastSyncAt, refresh) {
        loading = true; error = null
        try { files = repository.list(path.toList(), shared) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message; files = emptyList() }
        finally { loading = false }
    }
    BackHandler(path.isNotEmpty() || focused) {
        if (path.isNotEmpty()) { path = path.dropLast(1); query = "" } else onFocus(false)
    }
    fun open(file: WorkspaceFile) {
        focus.clearFocus()
        if (file.isDirectory) { path = path + file.name; query = "" }
        else if (isTextFile(file.name)) context.startActivity(Intent(context, EditorActivity::class.java)
            .putStringArrayListExtra("path", ArrayList(path + file.name)).putExtra("shared", shared))
        else preview = file
    }
    val filtered = files.filter { it.name.contains(query, true) && (hidden || !it.name.startsWith('.')) }.sortedWith(
        compareByDescending<WorkspaceFile> { manager.pinned(path + it.name, shared) }.thenByDescending { it.isDirectory }.thenComparator { a, b -> when (sort) {
            1 -> b.modifiedAt.compareTo(a.modifiedAt); 2 -> b.size.compareTo(a.size); else -> a.name.lowercase().compareTo(b.name.lowercase())
        } })
    Column(Modifier.fillMaxSize()) {
        WorkspaceHeader("文件", if (shared) state.workspacePath ?: "尚未选择共享目录" else "本机运行目录") {
            IconButton(onClick = { onFocus(!focused) }) { Icon(if (focused) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, "切换文件专注模式") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "文件浏览选项") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("新建文件夹") }, onClick = { operation = FileOperation("folder", path); menu = false })
                    DropdownMenuItem(text = { Text("新建文件") }, onClick = { operation = FileOperation("file", path); menu = false })
                    DropdownMenuItem(text = { Text("文件回收站") }, onClick = { recycleBin = true; menu = false })
                    DropdownMenuItem(text = { Text("共享目录设置") }, onClick = { folderSettings = true; menu = false })
                    DropdownMenuItem(text = { Text("刷新目录") }, onClick = { refresh++; menu = false })
                    listOf("按名称", "按修改时间", "按大小").forEachIndexed { index, title ->
                        DropdownMenuItem(text = { Text(title + if (sort == index) " ✓" else "") }, onClick = { sort = index; menu = false })
                    }
                    DropdownMenuItem(text = { Text(if (hidden) "隐藏点号文件" else "显示隐藏文件") }, onClick = { hidden = !hidden; menu = false })
                    DropdownMenuItem(text = { Text(if (grid) "列表显示" else "网格显示") }, onClick = { grid = !grid; menu = false })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!shared, { shared = false; path = emptyList() }, { Text("运行目录") })
            FilterChip(shared, { shared = true; path = emptyList() }, { Text("共享目录") })
            Spacer(Modifier.weight(1f))
            IconButton(onClick = actions.sync, enabled = state.workspaceName != null && !state.running && !state.busy) { Icon(Icons.Rounded.Sync, "同步文件") }
        }
        Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { path = path.dropLast(1); query = "" }, enabled = path.isNotEmpty()) { Icon(Icons.Rounded.ArrowUpward, "上一级目录", Modifier.size(18.dp)) }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { path = emptyList() }) { Text("JiuLi") }
                path.forEachIndexed { index, name ->
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp))
                    TextButton(onClick = { path = path.take(index + 1) }) { Text(name, maxLines = 1) }
                }
            }
            Text("${filtered.size} 项", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelSmall)
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), singleLine = true,
            placeholder = { Text("搜索当前目录") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(14.dp))
        key(path, shared) {
            Column(Modifier.weight(1f).fillMaxWidth().then(entranceMotion(Triple(path, shared, loading), panel = false))) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { ErrorNotice(it, Modifier.padding(12.dp)) }
                if (shared && state.workspaceName == null) EmptyPanel(Icons.Rounded.FolderShared, "选择共享目录", "数据和插件可通过外部文件管理器查看。",
                    action = { Button(onClick = actions.choose) { Text("选择文件夹") } }, modifier = Modifier.weight(1f))
                else if (loading) Spacer(Modifier.weight(1f))
                else if (filtered.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(if (query.isBlank()) "这个目录为空" else "没有匹配文件") }
                else if (grid) LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp + LocalNavigationClearance.current)) {
                    items(filtered.size, key = { filtered[it].name }) { index ->
                        val file = filtered[index]
                        Surface(onClick = { open(file) }, enabled = !loading, color = MaterialTheme.colorScheme.surface.copy(alpha = .87f), modifier = Modifier.padding(4.dp), shape = RoundedCornerShape(16.dp), border = surfaceOutline()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(if (file.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(if (file.isDirectory) "文件夹" else formatBytes(file.size), style = MaterialTheme.typography.labelSmall)
                                IconButton({ entryMenu = file }, Modifier.size(30.dp)) { Icon(Icons.Rounded.MoreHoriz, "管理 ${file.name}") }
                            }
                        }
                    }
                } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp + LocalNavigationClearance.current)) {
                    items(filtered, key = { it.name }) { file ->
                        Surface(onClick = { open(file) }, enabled = !loading, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = .85f), shape = RoundedCornerShape(15.dp), border = surfaceOutline(.45f)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = if (LocalAppearance.current.compactLists) 62.dp else 78.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(if (file.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text((if (manager.pinned(path + file.name, shared)) "📌 " else "") + file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text((if (file.isDirectory) "文件夹" else formatBytes(file.size)) + if (file.modifiedAt > 0) " · ${formatTime(file.modifiedAt, "MM-dd HH:mm")}" else "",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton({ entryMenu = file }) { Icon(Icons.Rounded.MoreVert, "管理 ${file.name}", Modifier.size(20.dp)) }
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 54.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .3f))
                    }
                }
            }
        }
    }
    preview?.let { file -> FilePreview(file, path + file.name, repository, shared) { preview = null } }
    entryMenu?.let { entry ->
        AlertDialog(onDismissRequest = { entryMenu = null }, title = { Text(entry.name) }, text = {
            Column {
                TextButton({ manager.pin(path + entry.name, shared); refresh++; entryMenu = null }) { Text(if (manager.pinned(path + entry.name, shared)) "取消置顶" else "置顶") }
                listOf("rename" to "重命名", "move" to "移动到文件夹", "copy" to "复制到文件夹", "trash" to "删除 / 移到回收站").forEach { (kind, label) ->
                    TextButton({ operation = FileOperation(kind, path + entry.name); entryMenu = null }) { Text(label) }
                }
                TextButton({
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("文件路径", (path + entry.name).joinToString("/")))
                    entryMenu = null
                }) { Text("复制相对路径") }
            }
        }, confirmButton = { TextButton({ entryMenu = null }) { Text("关闭") } })
    }
    operation?.let { selected -> FileOperationDialog(selected, shared, manager, repository, { refresh++ }) { operation = null } }
    if (recycleBin) FileRecycleBin(manager, { refresh++ }) { recycleBin = false }
    if (folderSettings) Dialog(onDismissRequest = { folderSettings = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(16.dp).then(entranceMotion("folder-settings", panel = true)), color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(24.dp), border = surfaceOutline()) {
            Column(Modifier.padding(16.dp)) {
                Row { Text("共享目录设置", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); IconButton(onClick = { folderSettings = false }) { Icon(Icons.Rounded.Close, "关闭共享设置") } }
                WorkspaceCard(state, actions)
            }
        }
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
        Surface(Modifier.fillMaxSize().then(entranceMotion("file-preview", panel = true)).windowInsetsPadding(WindowInsets.safeDrawing),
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
