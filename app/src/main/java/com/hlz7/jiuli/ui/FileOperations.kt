package com.hlz7.jiuli.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class FileOperation(
    val kind: String,
    val path: List<String>,
    val targets: List<List<String>> = listOf(path),
)

@Composable
internal fun FileOperationDialog(operation: FileOperation, shared: Boolean, manager: RuntimeFileManager,
    repository: RuntimeFiles, changed: (List<List<String>>) -> Unit, dismiss: () -> Unit) {
    val kind = operation.kind
    var remaining by remember { mutableStateOf(operation.targets) }
    var name by remember {
        mutableStateOf(when (kind) {
            "rename" -> operation.path.last()
            "unzip" -> operation.path.last().dropLast(4).ifBlank { "解压文件" }
            "zip" -> (operation.targets.singleOrNull()?.last() ?: "选中文件") + ".zip"
            else -> ""
        })
    }
    var destination by remember { mutableStateOf(if (kind == "zip") operation.path else emptyList()) }
    var directories by remember(destination) { mutableStateOf<List<WorkspaceFile>?>(null) }
    var folderError by remember(destination) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val choosing = kind in setOf("move", "copy", "zip")
    val hasName = kind in setOf("folder", "file", "rename", "zip", "unzip")
    val validDestination = !choosing || (directories != null && (!shared || destination.isNotEmpty()) &&
        remaining.none { target -> destination.size >= target.size && destination.take(target.size) == target } &&
        (kind != "move" || remaining.none { it.dropLast(1) == destination }))
    LaunchedEffect(destination, choosing) {
        if (choosing) try { directories = repository.list(destination, shared).filter { it.isDirectory } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { folderError = failure.message ?: "无法读取目标目录" }
    }
    val title = when (kind) {
        "rename" -> "重命名"; "move" -> "移动到"; "copy" -> "复制到"; "folder" -> "新建文件夹"; "file" -> "新建文件"
        "zip" -> "压缩为 ZIP"; "unzip" -> "解压 ZIP"; "delete" -> "永久删除"; else -> "移到回收站"
    }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val source = remaining.singleOrNull()
            Text(if (source != null) repository.displayPath(source, shared) else "${remaining.size} 项",
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (kind == "trash") Text("可在文件回收站恢复。操作仅作用于当前副本，同步不会用另一侧旧文件自动恢复这些路径。")
            if (kind == "delete") Text("当前副本的所选条目会直接删除，无法从回收站恢复。", color = MaterialTheme.colorScheme.error)
            if (kind == "unzip") Text("解压到压缩包所在目录的新文件夹，已有文件不会被覆盖。")
            if (hasName) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true, enabled = !busy)
            if (choosing) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ destination = emptyList(); error = null }, enabled = !busy) { Text("JiuLi") }
                    destination.forEachIndexed { index, segment ->
                        TextButton({ destination = destination.take(index + 1); error = null }, enabled = !busy) { Text(segment) }
                    }
                }
                LazyColumn(Modifier.heightIn(max = 190.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(directories.orEmpty(), key = { it.name }) { item ->
                        val next = destination + item.name
                        val selectable = remaining.none { next.size >= it.size && next.take(it.size) == it }
                        Surface(shape = RoundedCornerShape(12.dp), border = surfaceOutline()) {
                            ListItem(headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { Icon(Icons.Rounded.FolderOpen, null) },
                                trailingContent = { Icon(Icons.Rounded.ChevronRight, null) },
                                modifier = Modifier.clickable(enabled = !busy && selectable) { destination = next; error = null })
                        }
                    }
                    if (directories?.isEmpty() == true) item {
                        Text("没有子文件夹", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (shared && destination.isEmpty()) Text("请进入 config、data 或 plugins 后选定目标。", style = MaterialTheme.typography.bodySmall)
                folderError?.let { ErrorNotice(it) }
            }
            error?.let { ErrorNotice(it) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }, confirmButton = {
        TextButton({
            scope.launch {
                busy = true; error = null
                val completed = mutableListOf<List<String>>()
                try {
                    when (kind) {
                        "folder", "file" -> manager.create(operation.path, name.trim(), shared, kind == "folder")
                        "rename" -> manager.rename(operation.path, name.trim(), shared)
                        "zip" -> manager.compress(remaining, destination, name.trim(), shared)
                        "unzip" -> manager.extract(operation.path, name.trim(), shared)
                        else -> for (path in remaining) {
                            when (kind) {
                                "move" -> manager.move(path, destination, shared)
                                "copy" -> manager.copy(path, destination, shared)
                                "delete" -> manager.delete(path, shared)
                                else -> manager.recycle(path, shared)
                            }
                            completed += path
                        }
                    }
                    changed(remaining); dismiss()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    if (completed.isNotEmpty()) {
                        remaining = remaining - completed.toSet()
                        changed(completed)
                    }
                    error = (if (completed.isEmpty()) "" else "已完成 ${completed.size} 项。") + (failure.message ?: "文件操作失败")
                }
                finally { busy = false }
            }
        }, enabled = !busy && validDestination && (!hasName || name.isNotBlank())) {
            Text(when (kind) { "delete" -> "永久删除"; "move", "copy" -> "选择当前目录"; "zip" -> "开始压缩"; "unzip" -> "开始解压"; else -> "确认" })
        }
    }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text("取消") } })
}

@Composable
internal fun FileRecycleBin(manager: RuntimeFileManager, changed: () -> Unit, dismiss: () -> Unit) {
    var files by remember { mutableStateOf<List<RecycledFile>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var purge by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(refresh) { try { files = manager.recycled(); selected = selected.intersect(files.map { it.id }.toSet()) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message } }
    fun process(remove: Boolean) {
        val targets = files.filter { it.id in selected }
        scope.launch {
            busy = true; error = null
            try { targets.forEach { if (remove) manager.purge(it) else manager.restore(it) }; selected = emptySet(); changed() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
            finally { busy = false; refresh++ }
        }
    }
    ManagementDocument("文件回收站", dismiss) {
        Text("删除后保留在本机，或授权共享目录下的 .JiuLi-Recycle。恢复不覆盖同名条目。", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ selected = if (selected.size == files.size) emptySet() else files.map { it.id }.toSet() }, enabled = !busy) { Text("全选 / 取消") }
            TextButton({ process(false) }, enabled = !busy && selected.isNotEmpty()) { Text("恢复 ${selected.size} 项") }
            TextButton({ purge = true }, enabled = !busy && selected.isNotEmpty()) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { ErrorNotice(it) }
        if (files.isEmpty()) Text("回收站为空")
        LazyColumn(Modifier.weight(1f)) {
            items(files, key = { it.id }) { item ->
                ListItem(headlineContent = { Text(item.path.last()) },
                    supportingContent = { Text("${if (item.shared) "共享" else "本机"} · ${item.path.joinToString("/")} · ${formatTime(item.removedAt, "MM-dd HH:mm")}") },
                    leadingContent = { Checkbox(item.id in selected, { selected = if (item.id in selected) selected - item.id else selected + item.id }, enabled = !busy) })
            }
        }
    }
    if (purge) AlertDialog(onDismissRequest = { purge = false }, title = { Text("永久删除所选文件？") },
        text = { Text("${selected.size} 项会从回收站彻底删除，无法恢复。") },
        confirmButton = { TextButton({ purge = false; process(true) }) { Text("永久删除") } },
        dismissButton = { TextButton({ purge = false }) { Text("取消") } })
}
