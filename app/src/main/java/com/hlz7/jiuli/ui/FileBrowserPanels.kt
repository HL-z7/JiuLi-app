package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.RuntimeFiles
import com.hlz7.jiuli.runtime.WorkspaceFile
import kotlinx.coroutines.CancellationException

@Composable
internal fun EntryButtons(file: WorkspaceFile, selecting: Boolean, checked: Boolean, toggle: () -> Unit,
                          open: () -> Unit, menu: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (selecting) {
            Checkbox(checked, { toggle() })
            if (file.isDirectory) IconButton(open) { Icon(Icons.Rounded.ChevronRight, "进入 ${file.name}") }
        } else IconButton(menu) { Icon(Icons.Rounded.MoreVert, "管理 ${file.name}", Modifier.size(20.dp)) }
    }
}

@Composable
internal fun FileEntryMenu(file: WorkspaceFile, pinned: Boolean, fixed: Boolean, onSelect: () -> Unit, onPin: () -> Unit,
                           onOperation: (String) -> Unit, onCopyPath: () -> Unit, onExternal: () -> Unit, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                FileMenuItem("选择多项", Icons.Rounded.Checklist, onSelect)
                FileMenuItem(if (pinned) "取消置顶" else "置顶", Icons.Rounded.PushPin, onPin)
                FileMenuItem("复制路径", Icons.Rounded.ContentCopy, onCopyPath)
                if (file.uri != Uri.EMPTY) FileMenuItem("打开方式", Icons.AutoMirrored.Rounded.OpenInNew, onExternal)
                if (!fixed) {
                    FileMenuItem("重命名", Icons.Rounded.Edit) { onOperation("rename") }
                    FileMenuItem("复制到文件夹", Icons.Rounded.CopyAll) { onOperation("copy") }
                    FileMenuItem("移动到文件夹", Icons.Rounded.DriveFileMove) { onOperation("move") }
                }
                FileMenuItem("压缩为 ZIP", Icons.Rounded.FolderZip) { onOperation("zip") }
                if (!file.isDirectory && file.name.endsWith(".zip", true)) {
                    FileMenuItem("解压 ZIP", Icons.Rounded.Unarchive) { onOperation("unzip") }
                }
                if (!fixed) {
                    HorizontalDivider()
                    FileMenuItem("移到回收站", Icons.Rounded.DeleteOutline) { onOperation("trash") }
                    FileMenuItem("永久删除", Icons.Rounded.DeleteForever, destructive = true) { onOperation("delete") }
                }
            }
        }, confirmButton = { TextButton(dismiss) { Text("关闭") } })
}

@Composable
private fun FileMenuItem(label: String, icon: ImageVector, action: () -> Unit) =
    FileMenuItem(label, icon, destructive = false, action)

@Composable
private fun FileMenuItem(label: String, icon: ImageVector, destructive: Boolean, action: () -> Unit) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    DropdownMenuItem(text = { Text(label, color = if (destructive) tint else MaterialTheme.colorScheme.onSurface) },
        leadingIcon = { Icon(icon, null, tint = tint) }, onClick = action)
}

internal fun openFileExternally(context: Context, file: WorkspaceFile, preferEditor: Boolean = false): String? {
    if (file.uri == Uri.EMPTY) return "可在「文件 → 系统文件访问」启用 JiuLi 入口，通过系统文件选择器浏览这个目录。"
    val mime = when {
        file.isDirectory -> DocumentsContract.Document.MIME_TYPE_DIR
        file.mime != "application/octet-stream" -> file.mime
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase())
            ?: if (isTextFile(file.name)) "text/plain" else file.mime
    }
    fun intent(action: String, writable: Boolean = false) = Intent(action)
        .setDataAndType(file.uri, if (writable && !mime.startsWith("text/")) "text/plain" else mime)
        .apply { clipData = ClipData.newRawUri(file.name, file.uri) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    return try {
        val view = intent(Intent.ACTION_VIEW)
        val editor = if (!file.isDirectory && isTextFile(file.name)) intent(Intent.ACTION_EDIT, writable = true) else null
        val chooser = Intent.createChooser(if (preferEditor && editor != null) editor else view, "打开方式")
        if (editor != null) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(if (preferEditor) view else editor))
        context.startActivity(chooser)
        null
    } catch (failure: Exception) { failure.message ?: "未找到可以打开此条目的应用" }
}

private data class TreeEntry(val path: List<String>, val file: WorkspaceFile? = null)

@Composable
internal fun FolderTreePanel(repository: RuntimeFiles, shared: Boolean, current: List<String>, hidden: Boolean,
                             goTo: (List<String>) -> Unit, openFile: (List<String>, WorkspaceFile) -> Unit, dismiss: () -> Unit) {
    var expanded by remember { mutableStateOf((0..current.size).map(current::take).toSet()) }
    val loaded = remember { mutableStateMapOf<List<String>, List<WorkspaceFile>>() }
    val errors = remember { mutableStateMapOf<List<String>, String>() }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(expanded, refresh) {
        for (branch in expanded) {
            if (branch in loaded || branch in errors) continue
            try { loaded[branch] = repository.list(branch, shared).filter { hidden || !it.name.startsWith('.') } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { errors[branch] = failure.message ?: "无法读取目录" }
        }
    }
    val nodes = buildList {
        fun append(path: List<String>, entry: WorkspaceFile? = null) {
            add(TreeEntry(path, entry))
            if (path in expanded) loaded[path].orEmpty().forEach { child -> append(path + child.name, child) }
        }
        append(emptyList())
    }
    ManagementDocument("文件树", dismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(repository.displayPath(current, shared), Modifier.weight(1f), maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = { loaded.clear(); errors.clear(); refresh++ }) { Icon(Icons.Rounded.Refresh, "刷新文件树") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(nodes, key = { it.path.joinToString("/") }) { node ->
                val path = node.path
                val isFolder = node.file?.isDirectory != false
                val open = path in expanded
                val error = errors[path]
                Surface(shape = MaterialTheme.shapes.medium, color = if (path == current) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(start = (path.size.coerceAtMost(9) * 12).dp, end = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (isFolder) IconButton(onClick = {
                            expanded = if (open) expanded.filterNot { it.take(path.size) == path }.toSet() else expanded + listOf(path)
                        }) {
                            Icon(if (open) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                                "${if (open) "收起" else "展开"} ${path.lastOrNull() ?: "JiuLi"}")
                        } else Spacer(Modifier.width(48.dp))
                        Row(Modifier.weight(1f).heightIn(min = 44.dp).clickable {
                            if (isFolder) goTo(path) else node.file?.let { openFile(path, it) }
                        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(if (isFolder) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile, null,
                                Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(path.lastOrNull() ?: "JiuLi", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (open && path !in loaded && error == null) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
                if (open && error != null) Text(error, Modifier.padding(start = 16.dp, bottom = 5.dp),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
