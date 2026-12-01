package com.hlz7.jiuli.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.gif.repeatCount
import coil3.request.ImageRequest
import com.hlz7.jiuli.protocol.ChatMedia
import com.hlz7.jiuli.protocol.Sticker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerPicker(onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    val media = remember { ChatMedia.get(context) }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(emptyList<Sticker>()) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Sticker?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var rename by remember { mutableStateOf("") }
    LaunchedEffect(revision) {
        try { items = media.stickers() }
        catch (failure: Exception) { error = failure.message }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { media.importImage(uri, true); revision++ }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "表情导入失败" }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars()
        Surface(Modifier.fillMaxSize().then(entranceMotion("sticker-library", panel = true)), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("本地表情库", style = MaterialTheme.typography.titleLarge)
                    Text("${items.size} 张 · 长按可命名或删除", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { picker.launch("image/*") }) { Icon(Icons.Rounded.AddPhotoAlternate, "从手机导入表情") }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "关闭表情库") }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("搜索表情名称") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = RoundedCornerShape(20.dp))
            error?.let { ErrorNotice(it) }
            if (items.isEmpty()) EmptyPanel(Icons.Rounded.AddReaction, "保存你喜欢的表情",
                "点击聊天图片可保存表情，也可以从手机导入。表情库适用于所有协议连接。")
            val matches = items.filter { it.title.contains(query, true) }
            if (items.isNotEmpty() && matches.isEmpty()) Text("没有匹配的表情", Modifier.padding(12.dp))
            LazyVerticalGrid(columns = GridCells.Adaptive(84.dp), modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(matches, key = { it.key }) { sticker ->
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, border = surfaceOutline(),
                        modifier = Modifier.combinedClickable(onClick = { onSelect(sticker.key); onDismiss() },
                            onLongClick = { selected = sticker; rename = sticker.title })) {
                        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            AsyncImage(model = ImageRequest.Builder(context).data(sticker.file).size(240, 240).repeatCount(0).build(),
                                imageLoader = media.imageLoader, contentDescription = sticker.title,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                            Text(sticker.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        }
    }
    selected?.let { sticker ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("管理表情") }, text = {
            OutlinedTextField(rename, { rename = it }, label = { Text("表情名称") }, singleLine = true)
        }, confirmButton = { TextButton(onClick = {
            try { media.renameSticker(sticker.key, rename); revision++; selected = null }
            catch (failure: Exception) { error = failure.message }
        }, enabled = rename.isNotBlank() && rename.length <= 80) { Text("保存名称") } },
            dismissButton = { Row {
                TextButton(onClick = { scope.launch {
                    try { media.removeSticker(sticker.key); selected = null; revision++ }
                    catch (failure: Exception) { error = failure.message }
                } }) { Text("删除表情") }
                TextButton(onClick = { selected = null }) { Text("取消") }
            } })
    }
}

@Composable
internal fun StickerSaveDialog(preview: File?, dismiss: () -> Unit, onSaved: () -> Unit,
                               save: suspend (String) -> Sticker) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, icon = { Icon(Icons.Rounded.AddReaction, null) },
        title = { Text("收藏到本地表情库") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (preview != null) AsyncImage(model = ImageRequest.Builder(context).data(preview).size(320).build(),
                    imageLoader = ChatMedia.get(context).imageLoader, contentDescription = "待收藏的表情",
                    modifier = Modifier.size(124.dp))
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("表情名称") },
                    placeholder = { Text("收藏表情") }, singleLine = true, enabled = !busy)
                Text("收藏后可在任何协议的聊天窗口中使用。", style = MaterialTheme.typography.bodySmall)
                error?.let { ErrorNotice(it) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = { Button(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { save(name.trim().ifBlank { "收藏表情" }); onSaved(); dismiss() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "表情保存失败" }
                finally { busy = false }
            }
        }) { Text("收藏") } },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text("取消") } })
}
