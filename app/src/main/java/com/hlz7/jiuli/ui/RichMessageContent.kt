package com.hlz7.jiuli.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@Composable
internal fun RichMessageContent(message: MessageEnvelope, config: ProtocolConfig?, controller: ProtocolController,
                                online: Boolean, depth: Int = 0, hideReply: Boolean = false) {
    val contentContext = LocalContext.current
    val parts = remember(message.rawJson, message.text, hideReply) { MessageContent.parts(message).filter { !hideReply || it.type != "reply" } }
    val container = parts.firstOrNull { it.type in setOf("long_msg", "forward") }
    val hasOuterImage = parts.any { it.type in setOf("image", "flash", "bface") }
    var imageFailed by remember(message.rawJson) { mutableStateOf(false) }
    var inspected by remember { mutableStateOf<String?>(null) }
    var forward by remember { mutableStateOf<MessagePart?>(null) }
    var localForward by remember { mutableStateOf<JSONArray?>(null) }
    val raw = remember(message.rawJson) { runCatching { JSONObject(message.rawJson) }.getOrNull() }
    if (raw?.optBoolean("recalled") == true) {
        Text("[消息已撤回]", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        return
    }
    if (parts.isEmpty()) Text(message.text.ifBlank { "（空消息）" })
    if (parts.isNotEmpty() && parts.all { it.type == "node" }) {
        val nodes = remember(parts) {
            JSONArray().apply {
                parts.forEach { node ->
                    val embedded = MessageContent.containerNodes(node)
                    if (embedded == null) put(node.data) else repeat(minOf(embedded.length(), 200)) { put(embedded.get(it)) }
                }
            }
        }
        MessageTile(Icons.Rounded.Forum, "合并转发 · ${nodes.length()} 条", "查看聊天记录") {
            localForward = nodes
        }
    } else parts.forEach { part ->
        when (part.type) {
            "text" -> Text(part.value("text"), style = MaterialTheme.typography.bodyMedium.copy(fontSize = LocalAppearance.current.chatFontSize.sp))
            "image", "flash", "bface" -> if (config != null) MessageImage(part, config, online, controller,
                onFailure = { imageFailed = true }, showError = container == null) else Text("[图片 · 无连接配置]")
            "face" -> Text(faceEmoji(part.value("id")), style = MaterialTheme.typography.headlineMedium)
            "at" -> Text("@${part.value("_app_name").ifBlank { part.value("qq").let { if (it == "all") "全体成员" else it } }}",
                color = MaterialTheme.colorScheme.primary)
            "reply" -> Surface(color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.75f), shape = RoundedCornerShape(8.dp)) {
                Text("引用消息 #${part.value("id")}", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            "forward", "node", "long_msg" -> MessageTile(Icons.Rounded.Forum, if (part.type == "long_msg") "长消息" else "合并转发",
                part.value("fileName").ifBlank { if (part.type == "long_msg") "查看完整内容" else "查看聊天记录" }) {
                val embedded = MessageContent.containerNodes(part)
                forward = part
                localForward = embedded
            }
            "record", "voice", "video", "file" -> AttachmentTile(part, message, config, controller, online)
            "poke" -> Text("戳一戳 ${part.value("qq").ifBlank { part.value("id") }}", style = MaterialTheme.typography.bodySmall)
            "markdown" -> {
                val text = part.value("content").ifBlank { part.value("text") }
                if (text.isNotBlank()) MarkdownContent(text, { value ->
                    contentContext.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("消息代码", value))
                }, LocalAppearance.current.chatFontSize)
                else TextButton({ inspected = part.data.toString(2) }) { Text("查看富文本消息") }
            }
            "button", "keyboard" -> MessageButtons(part, message, config, controller, online) { inspected = part.data.toString(2) }
            "json", "xml", "ark", "share", "contact", "location", "music" ->
                MessageTile(Icons.Rounded.Article, when (part.type) {
                    "json", "ark" -> "消息卡片"
                    "share" -> "链接分享"; "contact" -> "联系人名片"; "location" -> "位置"; "music" -> "音乐分享"; else -> "XML 卡片"
                }, part.value("title").ifBlank { part.value("text").take(100).ifBlank { "点击查看内容与原始消息段" } }) {
                    inspected = part.data.toString(2)
                }
            else -> Text("[${part.type}] 点击查看原始段", Modifier.clickable { inspected = part.data.toString(2) },
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
    inspected?.let { content ->
        Dialog(onDismissRequest = { inspected = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("消息内容", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { inspected = null }) { Icon(Icons.Rounded.Close, "关闭消息内容") }
                    }
                    LazyColumn { item { SelectionContainer { Text(content, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
                }
            }
        }
    }
    if (depth < 2 && container != null && (container.type == "long_msg" || imageFailed)) {
        InlineContainerPreview(container, message, config, controller, online, depth, includeImages = !hasOuterImage || imageFailed)
    }
    if (depth < 3 && (forward != null || localForward != null)) ForwardViewer(forward, localForward, config, controller, online, depth + 1) {
        forward = null; localForward = null
    }
}

@Composable
private fun MessageTile(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f), shape = RoundedCornerShape(14.dp),
        border = surfaceOutline(.48f)) {
        Row(Modifier.widthIn(min = 160.dp, max = 260.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall, maxLines = 3, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun MessageImage(part: MessagePart, config: ProtocolConfig, online: Boolean, controller: ProtocolController,
    onFailure: () -> Unit = {}, showError: Boolean = true) {
    val context = LocalContext.current
    val media = remember { ChatMedia.get(context) }
    var file by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var viewer by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(part.data.toString(), config.baseUrl, config.selfId, attempt, online) {
        try {
            error = null
            file = try { media.loadChatImage(part, config, cacheOnly = !online) }
            catch (failure: Exception) {
                if (failure is CancellationException || !online || config.kind == ProtocolKind.ICQQ_WEB ||
                    part.value("file").isBlank() || part.value("_app_local").isNotBlank()) throw failure
                val response = controller.action("image", params = JSONObject().put("file", part.value("file")),
                    expectedProfile = MessageIdentity.profileKey(config)).getOrThrow()
                val url = response.optString("url")
                check(url.isNotBlank()) { "协议端仅返回本机路径，没有可远程读取的图片 URL" }
                media.load(MessagePart(part.type, JSONObject(part.data.toString()).put("url", url)), config)
            }
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "图片读取失败"; onFailure() }
    }
    if (file != null) {
        AsyncImage(model = ImageRequest.Builder(context).data(file).size(900, 900).crossfade(true).build(), imageLoader = media.imageLoader,
            contentDescription = "消息图片，点击放大或保存表情", contentScale = ContentScale.Fit,
            modifier = Modifier.widthIn(min = 100.dp, max = 230.dp).heightIn(min = 80.dp, max = 260.dp).clickable {
                keyboard?.hide(); viewer = true
            })
    } else if (error != null && showError) MessageTile(Icons.Rounded.BrokenImage, "图片暂不可用", error!!) { attempt++ }
    else if (error == null) Box(Modifier.size(160.dp, 100.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
    if (viewer && file != null) PhotoViewer(file!!, media) { viewer = false }
}

private suspend fun expandContainer(part: MessagePart, config: ProtocolConfig?, controller: ProtocolController, online: Boolean): JSONArray {
    MessageContent.containerNodes(part)?.let { return it }
    check(online && config != null) { "连接后可读取完整内容" }
    require(part.resourceId.isNotBlank()) { "消息没有提供内容编号" }
    val params = JSONObject().put("id", part.resourceId).put("fileName", part.value("fileName"))
    val action = if (part.type == "long_msg") "longMessage" else "forward"
    return MessageContent.expandedNodes(controller.action(action, params = params, expectedProfile = MessageIdentity.profileKey(config)).getOrThrow())
        .also { check(it.length() > 0) { "协议端未返回可展开的内容" } }
}

@Composable
private fun InlineContainerPreview(part: MessagePart, parent: MessageEnvelope, config: ProtocolConfig?, controller: ProtocolController,
    online: Boolean, depth: Int, includeImages: Boolean) {
    var preview by remember(part.data.toString()) { mutableStateOf<MessageEnvelope?>(null) }
    LaunchedEffect(part.data.toString(), config?.let(MessageIdentity::profileKey), online, includeImages) {
        try {
            val nodes = expandContainer(part, config, controller, online)
            val content = JSONArray()
            repeat(minOf(nodes.length(), 6)) { index ->
                val row = nodes.optJSONObject(index) ?: return@repeat
                val parts = MessageContent.parse(MessageContent.nodeParts(row))
                parts.filter {
                    val image = it.type in setOf("image", "flash", "bface")
                    if (image) includeImages else part.type == "long_msg" && it.type !in setOf("long_msg", "forward", "node", "reply")
                }.forEach {
                    if (content.length() < (if (part.type == "long_msg") 16 else 3))
                        content.put(JSONObject().put("type", it.type).put("data", it.data))
                }
            }
            if (content.length() > 0) preview = parent.copy(rawJson = JSONObject().put("message", content).toString(), text = "")
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* The full viewer still provides its own error and retry. */ }
    }
    preview?.let { RichMessageContent(it, config, controller, online, depth + 1) }
}

@Composable
internal fun PhotoViewer(file: File, media: ChatMedia, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var message by remember { mutableStateOf<String?>(null) }
    var saveSticker by remember { mutableStateOf(false) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "关闭图片", tint = Color.White) }
                    Text(message ?: "双指缩放 · 拖动查看", Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall)
                    IconButton(onClick = { scale = 1f; offset = androidx.compose.ui.geometry.Offset.Zero }) {
                        Icon(Icons.Rounded.CenterFocusStrong, "还原图片大小", tint = Color.White)
                    }
                }
                AsyncImage(model = ImageRequest.Builder(context).data(file).size(2048, 2048).build(), imageLoader = media.imageLoader,
                    contentDescription = "完整消息图片", contentScale = ContentScale.Fit,
                    modifier = Modifier.weight(1f).fillMaxWidth().transformable(transform).graphicsLayer {
                        scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                    })
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = { saveSticker = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.AddReaction, null); Spacer(Modifier.width(7.dp)); Text("保存表情")
                    }
                    OutlinedButton(onClick = { scope.launch {
                        try {
                            val export = media.exportFile(file)
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", export)
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "导出或保存图片"))
                        } catch (failure: Exception) { message = failure.message }
                    } }, modifier = Modifier.weight(1f)) { Text("导出图片", color = Color.White) }
                }
            }
        }
    }
    if (saveSticker) StickerSaveDialog(file, { saveSticker = false }, { message = "已保存到本地表情库" }) {
        media.saveFileAsSticker(file, it)
    }
}

@Composable
private fun AttachmentTile(part: MessagePart, envelope: MessageEnvelope, config: ProtocolConfig?, controller: ProtocolController, online: Boolean) {
    val context = LocalContext.current
    val media = remember { ChatMedia.get(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val type = when (part.type) { "record", "voice" -> "语音"; "video" -> "视频"; else -> "文件" }
    MessageTile(if (part.type in setOf("record", "voice")) Icons.Rounded.Mic else if (part.type == "video") Icons.Rounded.PlayCircle else Icons.Rounded.AttachFile,
        if (busy) "正在读取$type…" else type, error ?: part.value("name").ifBlank { "点击使用外部应用打开" }) {
        if (busy || config == null) return@MessageTile
        scope.launch {
            busy = true
            try {
                val file = try { media.load(part, config, image = false, cacheOnly = !online) }
                catch (failure: Exception) {
                    if (failure is CancellationException || !online) throw failure
                    val target = ChatSession(envelope.sessionId, "", envelope.sessionId.startsWith("group:"))
                    val action = if (config.kind == ProtocolKind.ICQQ_WEB) when (part.type) {
                        "record", "voice" -> "record"; "video" -> "video"; else -> "file"
                    } else if (part.type in setOf("record", "voice")) "record" else if (target.isGroup && part.type == "file") "groupFile" else throw failure
                    val parameters = JSONObject(part.data.toString()).put("file_id", part.value("file_id").ifBlank { part.value("id") })
                    if (part.value("protoFile").isNotBlank()) parameters.put("file", part.value("protoFile"))
                    val raw = runCatching { JSONObject(envelope.rawJson) }.getOrNull()
                    if (!parameters.has("seq")) raw?.optString("seq")?.takeIf(String::isNotBlank)?.let { parameters.put("seq", it) }
                    val resolved = controller.action(action, target, parameters, MessageIdentity.profileKey(config)).getOrThrow()
                    val address = resolved.optString("url").ifBlank { resolved.optString("file") }
                    check(address.isNotBlank()) { "协议端未返回媒体下载地址" }
                    media.load(MessagePart(part.type, JSONObject(part.data.toString()).put("url", address)), config, image = false)
                }
                val export = media.exportFile(file)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", export)
                val mime = when (type) { "语音" -> "audio/*"; "视频" -> "video/*"; else -> "application/octet-stream" }
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "打开$type"))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "$type 读取失败" }
            finally { busy = false }
        }
    }
}

@Composable
private fun ForwardViewer(part: MessagePart?, cached: JSONArray?, config: ProtocolConfig?, controller: ProtocolController,
                          online: Boolean, depth: Int, onDismiss: () -> Unit) {
    var items by remember { mutableStateOf(cached) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(part?.data?.toString(), reload, online) {
        if (cached != null || part == null) return@LaunchedEffect
        try {
            error = null
            items = expandContainer(part, config, controller, online)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "读取转发失败" }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars()
        Surface(Modifier.fillMaxSize().then(entranceMotion("forward-viewer", panel = true)), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val title = if (part?.type == "long_msg") "长消息" else "合并转发"
                WorkspaceHeader(title, items?.let { "共 ${it.length()} 条消息" } ?: "聊天记录") {
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "关闭消息详情") }
                }
                error?.let {
                    ErrorNotice(it, Modifier.padding(horizontal = 16.dp))
                    TextButton({ reload++ }, Modifier.padding(horizontal = 16.dp)) { Text("重新读取") }
                }
                if (items == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                val messages = remember(items) {
                    val array = items ?: JSONArray()
                    (0 until minOf(array.length(), 200)).map { index ->
                        val item = array.optJSONObject(index) ?: JSONObject()
                        val row = item.optJSONObject("_app_preview") ?: item
                        val sender = row.optJSONObject("sender") ?: JSONObject()
                        val content = MessageContent.nodeParts(row)
                        val id = row.optString("user_id").ifBlank { row.optString("uin") }.ifBlank { sender.optString("user_id") }
                        val name = row.optString("nickname").ifBlank { sender.optString("card") }.ifBlank { sender.optString("nickname") }
                            .ifBlank { row.optString("name") }.ifBlank { id.ifBlank { "消息节点" } }
                        MessageEnvelope("forward:$index", "private:0", id, name,
                            row.optString("text").ifBlank { MessageContent.summary(content) }.ifBlank { "节点 #${row.optString("id")}，协议端未返回展开内容" },
                            false, row.optLong("time", row.optLong("timestamp")).let { if (it in 1..9_999_999_999L) it * 1000 else it },
                            JSONObject().put("message", content).toString())
                    }
                }
                if (items != null && messages.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(24.dp)) {
                        EmptyPanel(Icons.Rounded.Forum, "没有可展开的消息", "协议端返回了空记录，可尝试重新读取。")
                    }
                    if (cached == null) TextButton({ reload++ }, Modifier.padding(horizontal = 16.dp)) { Text("重新读取") }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                    itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = surfaceOutline(), modifier = Modifier.padding(bottom = 8.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                QqAvatar(message.senderId, message.senderName, config, online = online, modifier = Modifier.size(38.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(message.senderName, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        if (message.timestamp > 0) Text(formatTime(message.timestamp, "MM-dd HH:mm"),
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    SelectionContainer { RichMessageContent(message, config, controller, online, depth) }
                                }
                            }
                        }
                    }
                    if ((items?.length() ?: 0) > messages.size) item {
                        Text("已显示前 ${messages.size} 条", Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

internal fun faceEmoji(id: String): String = mapOf("0" to "😮", "1" to "😒", "2" to "😍", "14" to "😊",
    "3" to "😶", "4" to "😎", "5" to "😢", "6" to "😳", "9" to "😭", "10" to "😅", "11" to "😡", "12" to "😜", "13" to "😁",
    "15" to "😞", "20" to "🤭", "21" to "🥰", "22" to "🙄", "23" to "😏", "27" to "😓", "28" to "😄", "29" to "🪖", "30" to "💪",
    "32" to "❓", "33" to "🤫", "34" to "😵", "36" to "😩", "38" to "🔨", "39" to "👋", "49" to "🤗", "53" to "🎂",
    "66" to "❤️", "67" to "💔", "74" to "☀️", "75" to "🌙", "76" to "👍", "77" to "👎", "78" to "🤝", "79" to "✌️",
    "85" to "😘", "89" to "🍉", "96" to "😰", "97" to "😥", "98" to "👃", "99" to "👏", "100" to "😳", "101" to "😈",
    "104" to "🥱", "105" to "😒", "106" to "🥺", "107" to "😢", "109" to "😙", "111" to "🥺",
    "124" to "👌", "178" to "😂", "277" to "🐶", "307" to "🐱")[id] ?: "[QQ 表情 #$id]"
