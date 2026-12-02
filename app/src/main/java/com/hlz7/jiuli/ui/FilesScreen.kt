package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.draw.clip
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
    var path by rememberSaveable(state.workspacePath) { mutableStateOf<List<String>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    var files by remember(path, shared) { mutableStateOf(emptyList<WorkspaceFile>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember(path, shared) { mutableStateOf(true) }
    var error by remember(path, shared) { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Pair<List<String>, WorkspaceFile>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var folderSettings by remember { mutableStateOf(false) }
    var systemFiles by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var tree by remember { mutableStateOf(false) }
    var pathMenu by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var selecting by remember(shared, state.workspacePath) { mutableStateOf(false) }
    var selectedPaths by remember(shared, state.workspacePath) { mutableStateOf(setOf<List<String>>()) }
    var batchMenu by remember { mutableStateOf(false) }
    val labelPath = repository.displayPath(path, shared)
    fun goTo(target: List<String>) { path = target; query = ""; actionError = null; focus.clearFocus() }
    fun toggle(target: List<String>) {
        selectedPaths = if (target in selectedPaths) selectedPaths - setOf(target) else selectedPaths + setOf(target)
    }
    fun copyText(text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("文件路径", text))
        if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(context, "已复制", android.widget.Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(path.toList(), shared, state.workspacePath, state.workspaceLastSyncAt, refresh) {
        loading = true; error = null
        try { files = repository.list(path.toList(), shared) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message; files = emptyList() }
        finally { loading = false }
    }
    BackHandler(selecting || path.isNotEmpty() || focused) {
        when {
            selecting -> { selecting = false; selectedPaths = emptySet() }
            path.isNotEmpty() -> goTo(path.dropLast(1))
            else -> onFocus(false)
        }
    }
    fun open(file: WorkspaceFile, target: List<String> = path + file.name) {
        focus.clearFocus()
        if (file.isDirectory) goTo(target)
        else if (isTextFile(file.name)) context.startActivity(Intent(context, EditorActivity::class.java)
            .putStringArrayListExtra("path", ArrayList(target)).putExtra("shared", shared))
        else preview = target to file
    }
    fun longPress(file: WorkspaceFile) { if (selecting) toggle(path + file.name) else entryMenu = file }
    fun tap(file: WorkspaceFile) { if (selecting) toggle(path + file.name) else open(file) }
    val filtered = remember(files, path, shared, query, hidden, sort, refresh) {
        files.filter { it.name.contains(query, true) && (hidden || !it.name.startsWith('.')) }.sortedWith(
        compareByDescending<WorkspaceFile> { manager.pinned(path + it.name, shared) }.thenByDescending { it.isDirectory }.thenComparator { a, b -> when (sort) {
            1 -> b.modifiedAt.compareTo(a.modifiedAt); 2 -> b.size.compareTo(a.size); else -> a.name.lowercase().compareTo(b.name.lowercase())
        } })
    }
    val visiblePaths = remember(path, filtered) { filtered.map { path + it.name }.toSet() }
    fun batch(kind: String) {
        val targets = selectedPaths.filter { item -> (1 until item.size).none { item.take(it) in selectedPaths } }
        batchMenu = false
        operation = FileOperation(kind, path, targets)
    }
    Column(Modifier.fillMaxSize()) {
        WorkspaceHeader("文件", if (shared) state.workspacePath ?: "尚未选择共享目录" else "本机运行目录") {
            IconButton(onClick = { tree = true }, enabled = !shared || state.workspaceName != null) {
                Icon(Icons.Rounded.AccountTree, "文件树")
            }
            IconButton(onClick = { onFocus(!focused) }) { Icon(if (focused) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, "切换文件专注模式") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "文件浏览选项") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("新建文件夹") }, onClick = { operation = FileOperation("folder", path); menu = false })
                    DropdownMenuItem(text = { Text("新建文件") }, onClick = { operation = FileOperation("file", path); menu = false })
                    DropdownMenuItem(text = { Text("文件回收站") }, onClick = { recycleBin = true; menu = false })
                    DropdownMenuItem(text = { Text("多选文件") }, onClick = { selecting = true; menu = false })
                    DropdownMenuItem(text = { Text("共享目录设置") }, onClick = { folderSettings = true; menu = false })
                    DropdownMenuItem(text = { Text("系统文件访问") }, leadingIcon = { Icon(Icons.Rounded.FolderShared, null) },
                        onClick = { systemFiles = true; menu = false })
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
            FilterChip(!shared, { if (shared) { shared = false; goTo(emptyList()) } }, { Text("运行目录") })
            FilterChip(shared, { if (!shared) { shared = true; goTo(emptyList()) } }, { Text("共享目录") })
            Spacer(Modifier.weight(1f))
            IconButton(onClick = actions.sync, enabled = state.workspaceName != null && state.installed && !state.running && !state.busy) {
                Icon(Icons.Rounded.Sync, "同步文件")
            }
        }
        if (shared && state.workspaceName != null) {
            Text(if (state.running) "框架正在运行。共享改动会在下次启动前导入。"
                else "共享改动在同步或下次启动时导入运行目录。",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.workspaceError?.let { ErrorNotice(it, Modifier.padding(horizontal = 12.dp)) }
        }
        Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { goTo(path.dropLast(1)) }, enabled = path.isNotEmpty()) { Icon(Icons.Rounded.ArrowUpward, "上一级目录", Modifier.size(18.dp)) }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { goTo(emptyList()) }) { Text("JiuLi") }
                path.forEachIndexed { index, name ->
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp))
                    TextButton(onClick = { goTo(path.take(index + 1)) }) { Text(name, maxLines = 1) }
                }
            }
            Text("${filtered.size} 项", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelSmall)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Surface(shape = RoundedCornerShape(12.dp), border = surfaceOutline(), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable(
                    onClickLabel = "复制路径", onLongClickLabel = "复制选项",
                    onClick = { copyText(labelPath) }, onLongClick = { pathMenu = true }
                ).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(labelPath, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace))
                }
            }
            DropdownMenu(pathMenu, { pathMenu = false }) {
                DropdownMenuItem(text = { Text("复制路径") }, onClick = { copyText(labelPath); pathMenu = false })
                DropdownMenuItem(text = { Text("复制文件夹名称") }, onClick = { copyText(path.lastOrNull() ?: "JiuLi"); pathMenu = false })
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), singleLine = true,
            placeholder = { Text("搜索当前目录") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(14.dp))
        actionError?.let { ErrorNotice(it, Modifier.padding(horizontal = 12.dp)) }
        if (selecting) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ selecting = false; selectedPaths = emptySet() }) { Icon(Icons.Rounded.Close, "退出多选") }
            Text("已选 ${selectedPaths.size} 项", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            val all = visiblePaths.isNotEmpty() && selectedPaths.containsAll(visiblePaths)
            TextButton({ selectedPaths = if (all) selectedPaths - visiblePaths else selectedPaths + visiblePaths },
                enabled = visiblePaths.isNotEmpty()) { Text(if (all) "取消全选" else if (query.isBlank()) "全选当前目录" else "全选结果") }
            Box {
                FilledTonalIconButton({ batchMenu = true }, enabled = selectedPaths.isNotEmpty()) {
                    Icon(Icons.Rounded.MoreHoriz, "批量操作")
                }
                DropdownMenu(batchMenu, { batchMenu = false }) {
                    listOf("copy" to "复制到", "move" to "移动到", "zip" to "压缩为 ZIP", "trash" to "移到回收站", "delete" to "永久删除")
                        .forEach { (kind, title) -> DropdownMenuItem(text = { Text(title) }, onClick = { batch(kind) }) }
                }
            }
        }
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
                        val checked = path + file.name in selectedPaths
                        Surface(color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = .87f),
                            modifier = Modifier.padding(4.dp), shape = RoundedCornerShape(16.dp), border = surfaceOutline()) {
                            Column(Modifier.fillMaxWidth().combinedClickable(onClick = { tap(file) }, onLongClick = { longPress(file) },
                                onLongClickLabel = "管理文件").padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(if (file.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(if (file.isDirectory) "文件夹" else formatBytes(file.size), style = MaterialTheme.typography.labelSmall)
                                EntryButtons(file, selecting, checked, { toggle(path + file.name) }, { open(file) }, { entryMenu = file })
                            }
                        }
                    }
                } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp + LocalNavigationClearance.current)) {
                    items(filtered, key = { it.name }) { file ->
                        val checked = path + file.name in selectedPaths
                        Surface(modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = .85f),
                            shape = RoundedCornerShape(15.dp), border = surfaceOutline(.45f)) {
                            Row(Modifier.fillMaxWidth().combinedClickable(onClick = { tap(file) }, onLongClick = { longPress(file) },
                                onLongClickLabel = "管理文件").heightIn(min = if (LocalAppearance.current.compactLists) 62.dp else 78.dp)
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(if (file.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text((if (manager.pinned(path + file.name, shared)) "📌 " else "") + file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text((if (file.isDirectory) "文件夹" else formatBytes(file.size)) + if (file.modifiedAt > 0) " · ${formatTime(file.modifiedAt, "MM-dd HH:mm")}" else "",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                EntryButtons(file, selecting, checked, { toggle(path + file.name) }, { open(file) }, { entryMenu = file })
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 54.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .3f))
                    }
                }
            }
        }
    }
    preview?.let { (target, file) -> FilePreview(file, target, repository, shared) { preview = null } }
    if (tree) FolderTreePanel(repository, shared, path, hidden, { goTo(it); tree = false }, { target, file ->
        tree = false
        if (selecting) toggle(target)
        else { goTo(target.dropLast(1)); open(file, target) }
    }) { tree = false }
    entryMenu?.let { entry ->
        val target = path + entry.name
        val pinned = manager.pinned(target, shared)
        val fixed = path.isEmpty() && entry.name in setOf("config", "data", "plugins")
        fun choose(kind: String) {
            operation = if (kind == "zip") FileOperation(kind, path, listOf(target)) else FileOperation(kind, target)
            entryMenu = null
        }
        FileEntryMenu(entry, pinned, fixed, onSelect = {
            selecting = true; selectedPaths = selectedPaths + listOf(target); entryMenu = null
        }, onPin = {
            runCatching { manager.pin(target, shared) }.onFailure { actionError = it.message ?: "无法更新置顶" }
            refresh++; entryMenu = null
        }, onOperation = ::choose, onCopyPath = { copyText(repository.displayPath(target, shared)); entryMenu = null },
            onExternal = {
                actionError = openFileExternally(context, entry)
                entryMenu = null
            }, dismiss = { entryMenu = null })
    }
    operation?.let { operationValue -> FileOperationDialog(operationValue, shared, manager, repository, { done ->
        refresh++
        selectedPaths = selectedPaths.filterNot { item -> done.any { item.take(it.size) == it } }.toSet()
        if (selectedPaths.isEmpty()) selecting = false
    }) { operation = null } }
    if (recycleBin) FileRecycleBin(manager, { refresh++ }) { recycleBin = false }
    if (systemFiles) RuntimeDocumentsDialog { systemFiles = false }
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
                            error = openFileExternally(context, file)
                        }.onFailure { error = "未找到能打开此文件的应用" }
                    }) { Text("外部打开") }
                }
                if (text != null && error != null) Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

internal fun isTextFile(name: String): Boolean = name.startsWith('.') || name.substringAfterLast('.', "").lowercase() in
    setOf("txt", "log", "draft", "md", "markdown", "json", "jsonc", "yaml", "yml", "js", "mjs", "cjs", "jsx", "ts", "tsx",
        "vue", "html", "htm", "css", "scss", "less", "py", "sql", "xml", "ini", "conf", "env", "properties", "toml", "sh", "bat")
