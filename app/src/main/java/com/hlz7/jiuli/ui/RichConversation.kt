package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.animation.core.tween
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun RichConversation(state: ProtocolUiState, openId: String, controller: ProtocolController, onBack: () -> Unit,
                              onClear: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val media = remember { ChatMedia.get(context) }
    val session = state.selected?.takeIf { it.id == openId }
    val config = state.configs.getOrNull(state.activeIndex) ?: state.configs.firstOrNull {
        runCatching { MessageIdentity.profileKey(it) }.getOrNull() == state.historyProfileKey
    }
    val online = state.activeIndex >= 0 && session != null
    val messages = if (session != null) state.messages else emptyList()
    var draft by rememberSaveable { mutableStateOf("") }
    var attachments by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var extras by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var replyId by rememberSaveable { mutableStateOf("") }
    var replyLabel by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var messageMenu by remember { mutableStateOf<MessageEnvelope?>(null) }
    var stickers by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var targetPicker by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf(false) }
    var faces by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var inspection by remember { mutableStateOf<String?>(null) }
    var tools by remember { mutableStateOf<Int?>(null) }
    var selectingImageFor by remember { mutableStateOf<Pair<String?, String>?>(null) }
    val list = rememberLazyListState()
    var firstScroll by remember(openId) { mutableStateOf(true) }
    val motion = LocalMotionEnabled.current
    LaunchedEffect(messages.lastOrNull()?.let(MessageIdentity::messageKey), messages.size) {
        if (messages.isNotEmpty()) {
            val closeToBottom = (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 3
            if (firstScroll || closeToBottom || messages.last().isOutgoing) {
                if (firstScroll || !motion) list.scrollToItem(messages.lastIndex) else list.animateScrollToItem(messages.lastIndex)
                firstScroll = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                check(selectingImageFor == (controller.state.value.historyProfileKey to controller.state.value.selected?.id)) { "会话已切换，请重新选择图片" }
                check(attachments.size < 3) { "每条消息最多附带 3 张图片" }
                attachments = attachments + media.importImage(uri)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "图片读取失败" }
        }
    }
    fun send() {
        if (!online || state.sending || config == null) return
        val text = draft
        val keys = attachments.toList()
        val additional = extras.toList()
        val quote = replyId
        val profile = state.historyProfileKey
        scope.launch {
            try {
                val content = JSONArray()
                if (quote.isNotBlank()) content.put(MessageContent.segment("reply", "id", quote))
                additional.forEach { content.put(JSONObject(it)) }
                if (text.isNotBlank()) content.put(MessageContent.segment("text", "text", text))
                keys.forEach { content.put(media.imageSegment(it)) }
                if (content.length() == 0) return@launch
                if (controller.sendSegments(content, session, profile)) {
                    if (draft == text) draft = ""
                    if (attachments == keys) attachments = emptyList()
                    if (extras == additional) extras = emptyList()
                    if (replyId == quote) { replyId = ""; replyLabel = "" }
                    error = null
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "发送失败" }
        }
    }
    Column(modifier) {
        Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f), shadowElevation = 1.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回会话列表") }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(session?.title ?: "正在打开会话…", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (online) "${if (session?.isGroup == true) "群聊" else "私聊"} · ${state.status}" else "离线缓存 · 只读",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "会话功能") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("搜索聊天记录") }, onClick = { menu = false; tools = 0 })
                        DropdownMenuItem(text = { Text("图片、语音与文件") }, onClick = { menu = false; tools = 1 })
                        DropdownMenuItem(text = { Text("资料、备注与群管理") }, onClick = { menu = false; tools = 2 })
                        if (session?.isGroup == true) DropdownMenuItem(text = { Text("群文件") }, onClick = { menu = false; tools = 3 }, enabled = online)
                        DropdownMenuItem(text = { Text("会话信息") }, onClick = {
                            menu = false
                            scope.launch {
                                val result = controller.action(if (session?.isGroup == true) "groupInfo" else "account", session, expectedProfile = state.historyProfileKey)
                                result.onSuccess { inspection = it.toString(2) }.onFailure { error = it.message }
                            }
                        }, enabled = online)
                        DropdownMenuItem(text = { Text("本地表情库") }, onClick = { menu = false; stickers = true })
                        DropdownMenuItem(text = { Text("清空本机记录") }, onClick = { menu = false; onClear() })
                    }
                }
            }
        }
        (error ?: state.error)?.let { ErrorNotice(it, Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) }
        notice?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        if (messages.isEmpty()) EmptyPanel(Icons.Rounded.ChatBubbleOutline, if (session == null) "正在读取消息" else "从第一句开始",
            if (online) "接收和发送的消息会显示在这里。" else "连接协议端后可以收发消息。", modifier = Modifier.weight(1f))
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)) {
            itemsIndexed(messages, key = { _, row -> MessageIdentity.messageKey(row) }) { index, message ->
                val key = MessageIdentity.messageKey(message)
                val raw = remember(message.rawJson) { runCatching { JSONObject(message.rawJson) }.getOrNull() }
                Column(Modifier.animateItem(fadeInSpec = tween(motionDuration(160)), placementSpec = tween(motionDuration(240)),
                    fadeOutSpec = tween(motionDuration(120)))) {
                    if (index == 0 || formatTime(messages[index - 1].timestamp, "yyyy-MM-dd") != formatTime(message.timestamp, "yyyy-MM-dd")) {
                        Text(formatTime(message.timestamp, "MM月dd日"), Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (raw?.optBoolean("_app_notice") == true || raw?.optBoolean("is_notice") == true) {
                        Text(message.text, Modifier.fillMaxWidth().padding(8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.isOutgoing) Arrangement.End else Arrangement.Start,
                        verticalAlignment = Alignment.Top) {
                        if (selected.isNotEmpty()) Checkbox(key in selected, {
                            selected = if (key in selected) selected - key else (selected + key).take(20)
                        })
                        if (!message.isOutgoing) ChatAvatar(message.senderName.ifBlank { message.senderId })
                        Spacer(Modifier.width(7.dp))
                        Column(Modifier.widthIn(max = 280.dp).weight(1f, fill = false),
                            horizontalAlignment = if (message.isOutgoing) Alignment.End else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (session?.isGroup == true && !message.isOutgoing) Text(message.senderName.ifBlank { message.senderId },
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Surface(color = if (key in selected) MaterialTheme.colorScheme.secondaryContainer
                                else if (message.isOutgoing) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                                else MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                                    bottomStart = if (message.isOutgoing) 18.dp else 5.dp, bottomEnd = if (message.isOutgoing) 5.dp else 18.dp),
                                modifier = Modifier.combinedClickable(onClick = {
                                    if (selected.isNotEmpty()) selected = if (key in selected) selected - key else (selected + key).take(20)
                                }, onLongClick = { messageMenu = message })) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RichMessageContent(message, config, controller, online)
                                }
                            }
                            Text(formatTime(message.timestamp) + if (message.isOutgoing) " · 已发送" else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(7.dp))
                        if (message.isOutgoing) ChatAvatar("我")
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), shadowElevation = 3.dp) {
            Column(Modifier.imePadding()) {
                if (selected.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = emptyList() }) { Text("取消") }
                    Text("已选 ${selected.size} 条", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { targetPicker = true }, enabled = online && !state.sending) { Text("合并转发") }
                } else {
                    if (replyId.isNotBlank()) Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(replyLabel, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { replyId = ""; replyLabel = "" }) { Icon(Icons.Rounded.Close, "取消引用", Modifier.size(16.dp)) }
                    }
                    if (attachments.isNotEmpty() || extras.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        attachments.forEach { attachment ->
                            Box {
                                AsyncImage(model = ImageRequest.Builder(context).data(media.local(attachment)).size(160, 160).build(), imageLoader = media.imageLoader,
                                    contentDescription = "待发送图片", modifier = Modifier.size(64.dp))
                                IconButton(onClick = { attachments = attachments - attachment }, modifier = Modifier.size(24.dp).align(Alignment.TopEnd)) {
                                    Icon(Icons.Rounded.Cancel, "移除图片", Modifier.size(20.dp))
                                }
                            }
                        }
                        extras.forEach { extra ->
                            InputChip(selected = true, onClick = { extras = extras - extra }, label = {
                                val row = JSONObject(extra)
                                Text(if (row.optString("type") == "at") "@${row.getJSONObject("data").optString("_app_name")}" else faceEmoji(row.getJSONObject("data").optString("id")))
                            }, trailingIcon = { Icon(Icons.Rounded.Close, "移除消息段", Modifier.size(14.dp)) })
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        IconButton(onClick = { attachMenu = true }, enabled = online) { Icon(Icons.Rounded.AddCircleOutline, "附件与聊天工具") }
                        OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), enabled = online, maxLines = 6,
                            placeholder = { Text(if (online) "说点什么…" else "连接协议后可发送") }, shape = RoundedCornerShape(22.dp))
                        IconButton(onClick = { stickers = true }) { Icon(Icons.Rounded.AddReaction, "表情库") }
                        FilledIconButton(onClick = { send() }, enabled = online && !state.sending &&
                            (draft.isNotBlank() || attachments.isNotEmpty() || extras.isNotEmpty()), modifier = Modifier.size(48.dp)) {
                            if (state.sending) CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                            else Icon(Icons.AutoMirrored.Rounded.Send, "发送消息")
                        }
                    }
                }
            }
        }
    }
    if (attachMenu) ModalBottomSheet(onDismissRequest = { attachMenu = false }) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("聊天工具", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = {
                attachMenu = false; selectingImageFor = state.historyProfileKey to openId; picker.launch("image/*")
            }) { Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(12.dp)); Text("选择图片") }
            TextButton(onClick = { attachMenu = false; stickers = true }) { Icon(Icons.Rounded.AddReaction, null); Spacer(Modifier.width(12.dp)); Text("本地表情库") }
            TextButton(onClick = { attachMenu = false; faces = true }) { Icon(Icons.Rounded.EmojiEmotions, null); Spacer(Modifier.width(12.dp)); Text("QQ 表情") }
            if (session?.isGroup == true) TextButton(onClick = { attachMenu = false; members = true }) {
                Icon(Icons.Rounded.AlternateEmail, null); Spacer(Modifier.width(12.dp)); Text("群成员与 @ 提及")
            }
            TextButton(onClick = {
                attachMenu = false
                if (session?.isGroup == true) { members = true } else scope.launch {
                    controller.action("poke", session, expectedProfile = state.historyProfileKey).onFailure { error = it.message }.onSuccess { error = null; notice = "戳一戳已提交" }
                }
            }) { Icon(Icons.Rounded.TouchApp, null); Spacer(Modifier.width(12.dp)); Text("戳一戳") }
        }
    }
    if (stickers) StickerPicker(onDismiss = { stickers = false }, onSelect = {
        if (attachments.size < 3) attachments = attachments + it else error = "每条消息最多附带 3 张图片"
    })
    if (faces) AlertDialog(onDismissRequest = { faces = false }, title = { Text("QQ 表情") }, text = {
        Column {
            listOf("14", "21", "66", "76", "124", "178", "277", "307").chunked(4).forEach { row ->
                Row { row.forEach { id ->
                    TextButton(onClick = { extras = extras + MessageContent.segment("face", "id", id).toString(); faces = false }) { Text(faceEmoji(id)) }
                } }
            }
        }
    }, confirmButton = { TextButton(onClick = { faces = false }) { Text("关闭") } })
    messageMenu?.let { message ->
        AlertDialog(onDismissRequest = { messageMenu = null }, title = { Text(message.senderName.ifBlank { "消息操作" }) }, text = {
            Column {
                Text(message.text.take(180), maxLines = 4, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { replyId = message.id; replyLabel = "${message.senderName}：${message.text.take(100)}"; messageMenu = null },
                    enabled = online && message.id.isNotBlank()) { Text("引用回复") }
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("消息", message.text.take(120_000)))
                    messageMenu = null
                }) { Text("复制消息") }
                TextButton(onClick = { selected = listOf(MessageIdentity.messageKey(message)); messageMenu = null }, enabled = online) { Text("多选与合并转发") }
                if (message.isOutgoing) TextButton(onClick = {
                    messageMenu = null
                    scope.launch { controller.action("recall", session, JSONObject().put("message_id", message.id), state.historyProfileKey).onFailure { error = it.message } }
                }, enabled = online && message.id.isNotBlank()) { Text("撤回消息") }
                TextButton(onClick = { inspection = message.rawJson.ifBlank { message.text }; messageMenu = null }) { Text("查看原始消息段") }
            }
        }, confirmButton = { TextButton(onClick = { messageMenu = null }) { Text("关闭") } })
    }
    if (members && session != null) GroupMembersDialog(session, controller, state.historyProfileKey, onDismiss = { members = false },
        onMention = { id, name ->
            extras = extras + MessageContent.segment("at", "qq", id).apply { getJSONObject("data").put("_app_name", name) }.toString()
            members = false
        })
    if (tools != null && session != null) ConversationTools(session, config, state.historyProfileKey, messages,
        controller, online, tools!!, { tools = null }) { row ->
        tools = null
        val index = messages.indexOfFirst { MessageIdentity.messageKey(it) == MessageIdentity.messageKey(row) }
        if (index >= 0) scope.launch { list.animateScrollToItem(index) }
    }
    if (targetPicker && config != null) ForwardTargetDialog(state.sessions, onDismiss = { targetPicker = false }) { target ->
        targetPicker = false
        val chosen = messages.filter { MessageIdentity.messageKey(it) in selected }
        val profile = state.historyProfileKey
        scope.launch {
            try {
                check(chosen.isNotEmpty()) { "选中消息已不在最近缓存，请重新选择" }
                val nodes = JSONArray()
                var mediaBytes = 0L
                var previewBytes = 0
                for (message in chosen) {
                    val content = JSONArray()
                    MessageContent.parts(message).take(10).forEach { part ->
                        if (part.type == "image" && part.value("_app_local").isNotBlank()) {
                            mediaBytes += media.local(part.value("_app_local")).length()
                            check(mediaBytes <= 20L * 1024 * 1024) { "转发中的本机图片超过 20 MiB，请分批转发" }
                            content.put(media.imageSegment(part.value("_app_local")))
                        }
                        else content.put(JSONObject().put("type", part.type).put("data", part.data))
                    }
                    val node = JSONObject()
                    if (config.kind != ProtocolKind.ICQQ_WEB && message.id.toLongOrNull() != null) node.put("id", message.id)
                    else node.put("uin", message.senderId.toLongOrNull() ?: config.selfId.toLong()).put("name", message.senderName).put("content", content)
                    val preview = JSONObject().put("nickname", message.senderName).put("user_id", message.senderId)
                        .put("text", message.text.take(2000)).put("content", MessageContent.historySegments(content))
                    val size = preview.toString().toByteArray().size
                    if (previewBytes + size <= 128_000) { node.put("_app_preview", preview); previewBytes += size }
                    else node.put("_app_preview", JSONObject().put("nickname", message.senderName).put("text", message.text.take(200)))
                    nodes.put(JSONObject().put("type", "node").put("data", node))
                }
                if (controller.sendSegments(nodes, target, profile)) { selected = emptyList(); notice = "已转发到 ${target.title}" }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "转发失败" }
        }
    }
    inspection?.let { value ->
        AlertDialog(onDismissRequest = { inspection = null }, title = { Text("会话与消息信息") }, text = {
            LazyColumn { item { SelectionContainer { Text(value.take(120_000), style = MaterialTheme.typography.bodySmall) } } }
        }, confirmButton = { TextButton(onClick = { inspection = null }) { Text("关闭") } })
    }
}

@Composable
private fun ChatAvatar(name: String) {
    Surface(Modifier.size(33.dp), shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(contentAlignment = Alignment.Center) { Text(name.firstOrNull()?.toString() ?: "?", style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun ForwardTargetDialog(sessions: List<ChatSession>, onDismiss: () -> Unit, onSelect: (ChatSession) -> Unit) {
    var query by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("转发到会话") }, text = {
        Column {
            OutlinedTextField(query, { query = it }, label = { Text("搜索目标会话") }, singleLine = true)
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(sessions.filter { it.title.contains(query, true) || it.id.contains(query) }, key = { it.id }) { item ->
                    TextButton(onClick = { onSelect(item) }) { Text("${if (item.isGroup) "群" else "私聊"} · ${item.title}") }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun GroupMembersDialog(session: ChatSession, controller: ProtocolController, profile: String?, onDismiss: () -> Unit,
                               onMention: (String, String) -> Unit) {
    var members by remember { mutableStateOf(emptyList<JSONObject>()) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(session.id) {
        controller.action("members", session, expectedProfile = profile).onSuccess { result ->
            val values = result.optJSONArray("members") ?: result.optJSONArray("items") ?: JSONArray()
            members = (0 until values.length()).mapNotNull(values::optJSONObject)
        }.onFailure { error = it.message }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("群成员") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, { query = it }, label = { Text("搜索昵称或 QQ") }, singleLine = true)
            error?.let { ErrorNotice(it) }
            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(members.filter { it.optString("card").contains(query, true) || it.optString("nickname").contains(query, true) || it.optString("user_id").contains(query) }) { member ->
                    val id = member.optString("user_id")
                    val name = member.optString("card").ifBlank { member.optString("nickname").ifBlank { id } }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onMention(id, name) }, modifier = Modifier.weight(1f)) { Text("$name · $id", maxLines = 2) }
                        IconButton(onClick = { scope.launch {
                            val number = id.toLongOrNull() ?: run { error = "成员 QQ 格式无效"; return@launch }
                            controller.action("poke", session, JSONObject().put("user_id", number), profile).onSuccess {
                                error = null; notice = "已向 $name 提交戳一戳"
                            }.onFailure { error = it.message }
                        } }) { Icon(Icons.Rounded.TouchApp, "戳一戳 $name") }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
