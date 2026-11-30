package com.hlz7.jiuli.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class FileOperation(val kind: String, val path: List<String>)

@Composable
internal fun FileOperationDialog(operation: FileOperation, shared: Boolean, manager: RuntimeFileManager,
    repository: RuntimeFiles, changed: () -> Unit, dismiss: () -> Unit) {
    var name by remember { mutableStateOf(if (operation.kind == "rename") operation.path.last() else "") }
    var destination by remember { mutableStateOf<List<String>>(emptyList()) }
    var directories by remember { mutableStateOf<List<WorkspaceFile>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val choosing = operation.kind in setOf("move", "copy")
    LaunchedEffect(destination, choosing) {
        if (choosing) try { directories = repository.list(destination, shared).filter { it.isDirectory } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message; directories = emptyList() }
    }
    val title = when (operation.kind) { "rename" -> "重命名"; "move" -> "移动到"; "copy" -> "复制到"; "folder" -> "新建文件夹"; "file" -> "新建文件"; else -> "移到回收站" }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(operation.path.joinToString("/").ifBlank { "JiuLi" }, style = MaterialTheme.typography.bodySmall)
            Text(if (shared) "操作所选共享副本" else "操作本机运行文件", style = MaterialTheme.typography.labelSmall)
            if (operation.kind == "trash") Text("原条目会移到回收站，可在文件回收站恢复。框架和交互终端必须停止。同步不会从另一侧旧副本自动复活此路径；另一侧旧副本仍可手动查看。")
            else if (!choosing) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true)
            else {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ destination = emptyList() }) { Text("JiuLi") }
                    destination.forEachIndexed { index, segment -> TextButton({ destination = destination.take(index + 1) }) { Text(segment) } }
                }
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(directories, key = { it.name }) { item ->
                        TextButton({ destination = destination + item.name }) { Icon(Icons.Rounded.FolderOpen, null); Text("  ${item.name}") }
                    }
                    if (directories.isEmpty()) item { Text("此目录没有子文件夹，可选为目标", style = MaterialTheme.typography.bodySmall) }
                }
            }
            error?.let { ErrorNotice(it) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }, confirmButton = {
        TextButton({
            scope.launch {
                busy = true; error = null
                try {
                    when (operation.kind) {
                        "folder", "file" -> manager.create(operation.path, name.trim(), shared, operation.kind == "folder")
                        "rename" -> manager.rename(operation.path, name.trim(), shared)
                        "move" -> manager.move(operation.path, destination, shared)
                        "copy" -> manager.copy(operation.path, destination, shared)
                        else -> manager.recycle(operation.path, shared)
                    }
                    changed(); dismiss()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message }
                finally { busy = false }
            }
        }, enabled = !busy && (choosing || operation.kind == "trash" || name.isNotBlank())) { Text(if (choosing) "选择当前目录" else "确认") }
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
