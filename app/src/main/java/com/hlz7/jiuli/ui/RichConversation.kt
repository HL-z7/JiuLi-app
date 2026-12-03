package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.BasicTextField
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(state.historyProfileKey, openId, lifecycleOwner) {
        val options = SessionPreferences.get(context)
        fun visible() { options.visibleSession = "${state.historyProfileKey}:$openId"; options.read(state.historyProfileKey, openId) }
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) visible()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) visible()
            if (event == Lifecycle.Event.ON_PAUSE) options.visibleSession = null
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); options.visibleSession = null }
    }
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
    var stickerDraft by remember { mutableStateOf<Pair<MessagePart, ProtocolConfig>?>(null) }
    var attachMenu by remember { mutableStateOf(false) }
    var targetPicker by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf(false) }
    var faces by remember { mutableStateOf(false) }
    var reactionTarget by remember(openId) { mutableStateOf<MessageEnvelope?>(null) }
    var pokeBusy by remember(openId) { mutableStateOf(false) }
    var expandedComposer by rememberSaveable { mutableStateOf(false) }
    var rawComposer by remember { mutableStateOf(false) }
    var groupDetails by remember { mutableStateOf(false) }
    var chatSettings by remember { mutableStateOf(false) }
    var createForward by remember { mutableStateOf(false) }
    var fileUpload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voice by remember { mutableStateOf(false) }
    var audioKey by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraFile by remember { mutableStateOf<java.io.File?>(null) }
    var rawDraft by rememberSaveable { mutableStateOf("""[{"type":"text","data":{"text":""}}]""") }
    var newBelow by remember(openId) { mutableIntStateOf(0) }
    var lastCount by remember(openId) { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var inspection by remember { mutableStateOf<String?>(null) }
    var tools by remember { mutableStateOf<Int?>(null) }
    var profileTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var selectingImageFor by remember { mutableStateOf<Pair<String?, String>?>(null) }
    val list = rememberLazyListState()
    var firstScroll by remember(openId) { mutableStateOf(true) }
    val motion = LocalMotionEnabled.current
    fun poke(userId: String? = null) {
        val target = session ?: return
        if (!online || pokeBusy) return
        val profile = state.historyProfileKey
        pokeBusy = true
        scope.launch {
            try {
                controller.action("poke", target, JSONObject().apply { if (userId != null) put("user_id", userId) }, profile)
                    .onSuccess { error = null; notice = "已发送戳一戳" }
                    .onFailure { error = it.message }
            } finally { pokeBusy = false }
        }
    }
    LaunchedEffect(messages.lastOrNull()?.let(MessageIdentity::messageKey), messages.size) {
        if (messages.isNotEmpty()) {
            val closeToBottom = (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 3
            if (firstScroll || closeToBottom || messages.last().isOutgoing) {
                if (firstScroll || !motion) list.scrollToItem(messages.size) else list.animateScrollToItem(messages.size)
                firstScroll = false
                newBelow = 0
            } else if (messages.size > lastCount) newBelow += messages.size - lastCount
            lastCount = messages.size
        }
    }
    fun queueImages(uris: List<android.net.Uri>) {
        if (uris.isNotEmpty()) scope.launch {
            try {
                check(selectingImageFor == (controller.state.value.historyProfileKey to controller.state.value.selected?.id)) { "会话已切换，请重新选择图片" }
                check(attachments.size < 9) { "每条消息最多附带9张图片" }
                for (uri in uris.take(9 - attachments.size)) {
                    val key = media.importImage(uri)
                    check(selectingImageFor == (controller.state.value.historyProfileKey to controller.state.value.selected?.id)) { "会话已切换" }
                    attachments = attachments + key
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "图片读取失败" }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> queueImages(uris) }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = selectingImageFor
        if (uri != null) scope.launch {
            try {
                val key = media.importAudio(uri)
                check(expected == (controller.state.value.historyProfileKey to controller.state.value.selected?.id)) { "会话已切换，请重新选择音频" }
                audioKey = key
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = selectingImageFor
        if (uri != null) scope.launch {
            try {
                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "附件.bin"
                val key = media.importFile(uri)
                check(expected == (controller.state.value.historyProfileKey to controller.state.value.selected?.id)) { "会话已切换，请重新选择文件" }
                fileUpload = key to name
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraFile
        if (success && file != null) scope.launch {
            try {
                check(selectingImageFor == (controller.state.value.historyProfileKey to controller.state.value.selected?.id) && attachments.size < 9)
                attachments = attachments + media.importImage(android.net.Uri.fromFile(file))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
            finally { file.delete(); cameraFile = null }
        } else { file?.delete(); cameraFile = null }
    }
    fun send() {
        if (!online || state.sending || config == null) return
        val text = draft
        val keys = attachments.toList()
        val additional = extras.toList()
        val quote = replyId
        val audio = audioKey
        val profile = state.historyProfileKey
        scope.launch {
            try {
                require(keys.sumOf { media.local(it).length() } <= 20L * 1024 * 1024) { "图片附件总大小超过20MB，请减少图片后发送" }
                val content = JSONArray()
                if (quote.isNotBlank()) content.put(MessageContent.segment("reply", "id", quote))
                additional.forEach { content.put(JSONObject(it)) }
                if (text.isNotBlank()) content.put(MessageContent.segment("text", "text", text))
                keys.forEach { content.put(media.imageSegment(it)) }
                if (audio != null) content.put(media.recordSegment(audio))
                if (content.length() == 0) return@launch
                if (controller.sendSegments(content, session, profile)) {
                    if (draft == text) draft = ""
                    if (attachments == keys) attachments = emptyList()
                    if (extras == additional) extras = emptyList()
                    if (replyId == quote) { replyId = ""; replyLabel = "" }
                    if (audioKey == audio) audioKey = null
                    error = null
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "发送失败" }
        }
    }
    Column(modifier) {
        Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = .96f), border = surfaceOutline(), shadowElevation = 1.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回会话列表") }
                if (session != null) QqAvatar(session.id.substringAfter(':'), session.title, config,
                    group = session.isGroup, provided = session.avatar, online = online, modifier = Modifier.size(34.dp),
                    click = { if (session.isGroup) groupDetails = true else profileTarget = session.id.substringAfter(':') to session.title })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(session?.title ?: "正在打开会话…", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (online) "${if (session?.isGroup == true) "群聊" else "私聊"} · ${state.status}" else "离线缓存 · 只读",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "会话功能") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("聊天显示与交互设置") }, onClick = { menu = false; chatSettings = true })
                        if (session?.isGroup == true) DropdownMenuItem(text = { Text("群详情 · 成员与设置") }, onClick = { menu = false; groupDetails = true })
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
        else Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(messages, key = { _, row -> MessageIdentity.messageKey(row) }) { index, message ->
                val key = MessageIdentity.messageKey(message)
                val canPoke = online && !message.isOutgoing && message.senderId.toLongOrNull()?.let { it > 0 } == true
                val seq = ChatReactions.sequence(message)
                val reactions = state.reactions[ChatReactions.key(message.sessionId, seq)].orEmpty()
                val toggle = { selected = if (key in selected) selected - key else (selected + key).take(20) }
                ConversationMessageRow(message, messages.getOrNull(index - 1), messages, config, session, controller, online,
                    selected.isNotEmpty(), key in selected, toggle, { messageMenu = message }, {
                        replyId = message.id; replyLabel = "${message.senderName}：${message.text.take(100)}"
                    }, { profileTarget = message.senderId to message.senderName }, {
                        extras = extras + MessageContent.segment("at", "qq", message.senderId).apply {
                            getJSONObject("data").put("_app_name", message.senderName)
                        }.toString()
                    }, { id ->
                        val destination = messages.indexOfFirst { it.id == id }
                        if (destination >= 0) scope.launch { list.animateScrollToItem(destination) }
                        else notice = "被引用的消息未在当前记录中，可尝试刷新历史"
                    }, Modifier.animateItem(fadeInSpec = tween(motionDuration(140)), placementSpec = tween(motionDuration(180))),
                    pokeAvatar = if (canPoke) ({ poke(message.senderId) }) else null, reactions = reactions)
            }
            item(key = "chat-end") { Spacer(Modifier.height(1.dp)) }
        }
        if (list.canScrollForward) FilledTonalButton(onClick = { scope.launch { list.animateScrollToItem(messages.size); newBelow = 0 } },
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp))
            Text(if (newBelow > 0) "$newBelow 条新消息" else "回到最新")
        }
        }
        Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).navigationBarsPadding().imePadding(),
            shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .96f), border = surfaceOutline()) {
            Column(Modifier.padding(bottom = 5.dp)) {
                if (selected.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = emptyList() }) { Text("取消") }
                    Text("已选 ${selected.size} 条", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { targetPicker = true }, enabled = online && !state.sending) { Text("合并转发") }
                } else {
                    androidx.compose.animation.AnimatedVisibility(replyId.isNotBlank(), enter = expandingPanelEnter(), exit = expandingPanelExit()) {
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), shape = RoundedCornerShape(13.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh, border = surfaceOutline(.72f)) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Reply, "正在引用", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(replyLabel, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { replyId = ""; replyLabel = "" }) { Icon(Icons.Rounded.Close, "取消引用", Modifier.size(16.dp)) }
                    }
                    }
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
                    audioKey?.let { InputChip(true, { audioKey = null }, label = { Text("语音附件 · 点此移除") }, leadingIcon = { Icon(Icons.Rounded.Mic, null, Modifier.size(16.dp)) }, modifier = Modifier.padding(horizontal = 12.dp)) }
                    ChatComposer(draft, { draft = it }, online, state.sending,
                        attachments.isNotEmpty() || extras.isNotEmpty() || audioKey != null, session?.isGroup == true,
                        send = { send() }, image = { selectingImageFor = state.historyProfileKey to openId; picker.launch("image/*") },
                        attachImages = { uris -> selectingImageFor = state.historyProfileKey to openId; queueImages(uris) },
                        mention = { members = true }, faces = { faces = true }, stickers = { stickers = true },
                        camera = {
                            try {
                                selectingImageFor = state.historyProfileKey to openId
                                val directory = java.io.File(context.cacheDir, "media-exports").apply { mkdirs() }
                                val file = java.io.File.createTempFile("camera-", ".jpg", directory)
                                cameraFile = file
                                camera.launch(androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                            } catch (failure: Exception) { error = failure.message }
                        }, voice = { voice = true },
                        audio = { selectingImageFor = state.historyProfileKey to openId; audioPicker.launch(arrayOf("audio/*", "application/octet-stream")) },
                        attachment = { selectingImageFor = state.historyProfileKey to openId; filePicker.launch(arrayOf("*/*")) },
                        clear = { attachments = emptyList(); extras = emptyList(); audioKey = null; draft = ""; replyId = ""; replyLabel = "" },
                        forward = { createForward = true }, search = { tools = 0 }, files = { tools = 3 }, expand = { expandedComposer = true },
                        expandRaw = { rawComposer = true }, more = { attachMenu = true })
                }
            }
        }
    }
    if (groupDetails && session != null) GroupDetailsSheet(session, config, state.historyProfileKey, controller, online, onClear,
        { tools = 2; groupDetails = false }, { tools = 3; groupDetails = false },
        { id, name -> profileTarget = id to name; groupDetails = false }) { groupDetails = false }
    if (chatSettings) ChatSettingsDialog { chatSettings = false }
    if (createForward) ForwardDraftDialog(config?.selfId.orEmpty(), { createForward = false }) { nodes ->
        rawDraft = nodes.toString(2); rawComposer = true; createForward = false
    }
    fileUpload?.let { (key, name) ->
        val profile = state.historyProfileKey
        AlertDialog(onDismissRequest = { fileUpload = null }, title = { Text("发送文件附件") },
            text = { Text("$name\n${formatBytes(media.local(key).length())}\n使用协议端文件上传扩展。部分纯 OneBot 服务和 icqq-web 版本不支持，失败会保留明确错误。") },
            confirmButton = { TextButton({
                fileUpload = null
                scope.launch {
                    try {
                        val body = media.fileUpload(key, name)
                        controller.action("uploadFile", session, body, profile).onSuccess { notice = "文件上传成功" }.onFailure { error = it.message }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = failure.message }
                }
            }, enabled = online && !state.sending) { Text("发送文件") } },
            dismissButton = { TextButton({ fileUpload = null }) { Text("取消") } })
    }
    if (attachMenu) ModalBottomSheet(onDismissRequest = { attachMenu = false }) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("聊天工具", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = {
                attachMenu = false; selectingImageFor = state.historyProfileKey to openId; picker.launch("image/*")
            }) { Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(12.dp)); Text("选择图片") }
            TextButton(onClick = { attachMenu = false; stickers = true }) { Icon(Icons.Rounded.AddReaction, null); Spacer(Modifier.width(12.dp)); Text("本地表情库") }
            TextButton(onClick = { attachMenu = false; faces = true }) { Icon(Icons.Rounded.EmojiEmotions, null); Spacer(Modifier.width(12.dp)); Text("QQ 表情") }
            TextButton(onClick = { attachMenu = false; rawComposer = true }) { Icon(Icons.Rounded.DataObject, null); Spacer(Modifier.width(12.dp)); Text("标准消息段编辑器") }
            TextButton(onClick = { attachMenu = false; tools = 1 }) { Icon(Icons.Rounded.PermMedia, null); Spacer(Modifier.width(12.dp)); Text("图片、语音、视频与文件") }
            if (session?.isGroup == true) TextButton(onClick = { attachMenu = false; tools = 3 }) {
                Icon(Icons.Rounded.FolderOpen, null); Spacer(Modifier.width(12.dp)); Text("群文件管理")
            }
            if (session?.isGroup == true) TextButton(onClick = { attachMenu = false; members = true }) {
                Icon(Icons.Rounded.AlternateEmail, null); Spacer(Modifier.width(12.dp)); Text("群成员与 @ 提及")
            }
            TextButton(onClick = {
                attachMenu = false
                if (session?.isGroup == true) members = true else poke()
            }) { Icon(Icons.Rounded.TouchApp, null); Spacer(Modifier.width(12.dp)); Text("戳一戳") }
        }
    }
    if (expandedComposer) Dialog(onDismissRequest = { expandedComposer = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().then(entranceMotion("chat-editor", panel = true)), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                WorkspaceHeader("编辑消息", session?.title) {
                    IconButton(onClick = { expandedComposer = false }) { Icon(Icons.Rounded.CloseFullscreen, "收起消息编辑器") }
                    TextButton(onClick = { send(); expandedComposer = false }, enabled = online && !state.sending && draft.isNotBlank()) { Text("发送") }
                }
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f).fillMaxWidth().padding(12.dp), placeholder = { Text("输入消息内容") })
                Text("与聊天输入框共享草稿；收起后保留附件和引用。", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (rawComposer) AlertDialog(onDismissRequest = { rawComposer = false }, title = { Text("标准消息段") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("编辑 OneBot 风格消息数组。内容由当前协议兼容层转换，是否支持取决于协议端。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(rawDraft, { rawDraft = it }, Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 320.dp), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
            error?.let { ErrorNotice(it) }
        }
    }, confirmButton = { TextButton(onClick = {
        scope.launch {
            try {
                require(rawDraft.length <= 100_000)
                val content = JSONArray(rawDraft)
                require(content.length() in 1..64 && MessageContent.parse(content).size == content.length()) { "请输入有效的消息段数组" }
                if (controller.sendSegments(content, session, state.historyProfileKey)) { rawComposer = false; error = null }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
        }
    }, enabled = online && !state.sending) { Text("发送这些消息段") } }, dismissButton = { TextButton(onClick = { rawComposer = false }) { Text("取消") } })
    stickerDraft?.let { (image, source) ->
        StickerSaveDialog(null, { stickerDraft = null }, { notice = "已保存到本地表情库" }) {
            media.saveSticker(image, source, it)
        }
    }
    if (stickers) StickerPicker(onDismiss = { stickers = false }, onSelect = {
        if (attachments.size < 9) attachments = attachments + it else error = "每条消息最多附带9张图片"
    })
    if (voice) VoiceMessageDialog({ voice = false }) { uri ->
        val expected = state.historyProfileKey to openId
        scope.launch {
            try {
                val key = media.importAudio(uri)
                check(expected == (controller.state.value.historyProfileKey to controller.state.value.selected?.id)) { "会话已切换，请重新录制" }
                audioKey = key; voice = false
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
        }
    }
    if (faces) AlertDialog(onDismissRequest = { faces = false }, title = { Text("QQ 表情") }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            var faceId by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(faceId, { faceId = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), label = { Text("原生表情 ID") }, singleLine = true)
                TextButton({ extras = extras + MessageContent.segment("face", "id", faceId).toString(); faces = false }, enabled = faceId.toIntOrNull() in 0..9999) { Text("插入") }
            }
            listOf("0", "1", "2", "3", "4", "5", "6", "9", "10", "11", "12", "13", "14", "15", "20", "21", "22", "23",
                "27", "28", "29", "30", "32", "33", "34", "36", "38", "39", "49", "53", "66", "67", "74", "75", "76", "77",
                "78", "79", "85", "89", "96", "97", "98", "99", "100", "101", "104", "105", "106", "107", "109", "111", "124", "178", "277", "307").chunked(4).forEach { row ->
                Row { row.forEach { id ->
                    TextButton(onClick = { extras = extras + MessageContent.segment("face", "id", id).toString(); faces = false }) { Text(faceEmoji(id)) }
                } }
            }
        }
    }, confirmButton = { TextButton(onClick = { faces = false }) { Text("关闭") } })
    messageMenu?.let { message ->
        val raw = remember(message.rawJson) { runCatching { JSONObject(message.rawJson) }.getOrDefault(JSONObject()) }
        val system = raw.optBoolean("_app_notice") || raw.optBoolean("is_notice") || MessageContent.isPokeNotice(raw)
        val actions = mutableListOf<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit>>()
        fun addAction(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, click: () -> Unit) {
            actions.add(Triple(title, icon, click))
        }
        if (online && !system && message.id.isNotBlank()) addAction("引用回复", Icons.Rounded.Reply) {
            replyId = message.id; replyLabel = "${message.senderName}：${message.text.take(100)}"; messageMenu = null
        }
        addAction("复制消息", Icons.Rounded.ContentCopy) {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("消息", message.text.take(120_000))); messageMenu = null
        }
        val senderId = message.senderId.toLongOrNull()?.takeIf { it > 0 }
        if (online && !system && !message.isOutgoing && senderId != null) addAction("戳一戳", Icons.Rounded.TouchApp) {
            messageMenu = null
            poke(senderId.toString())
        }
        if (online && !system && session?.isGroup == true && senderId != null) addAction("@ 提及", Icons.Rounded.AlternateEmail) {
            extras = extras + MessageContent.segment("at", "qq", senderId.toString()).apply {
                getJSONObject("data").put("_app_name", message.senderName)
            }.toString()
            messageMenu = null
        }
        if (online && !system && session?.isGroup == true && config?.kind == ProtocolKind.ICQQ_WEB &&
            ChatReactions.sequence(message).isNotBlank()) addAction("表情回应", Icons.Rounded.AddReaction) {
            reactionTarget = message
            messageMenu = null
        }
        if (online && !system && !state.sending) addAction("加一复读", Icons.Rounded.Repeat) {
            messageMenu = null
            val profile = state.historyProfileKey
            scope.launch {
                try {
                    val content = JSONArray()
                    MessageContent.parts(message).filter { it.type != "reply" }.forEach { part ->
                        content.put(if (part.type == "image" && part.value("_app_local").isNotBlank()) media.imageSegment(part.value("_app_local"))
                            else JSONObject().put("type", part.type).put("data", part.data))
                    }
                    if (controller.sendSegments(content, session, profile)) notice = "已加一复读"
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message }
            }
        }
        if (online && !system) addAction("多选转发", Icons.Rounded.ForwardToInbox) { selected = listOf(MessageIdentity.messageKey(message)); messageMenu = null }
        val image = MessageContent.parts(message).firstOrNull { it.type in setOf("image", "flash", "bface") }
        if (image != null && config != null && online) addAction("保存表情", Icons.Rounded.AddReaction) {
            messageMenu = null
            stickerDraft = image to config
        }
        if (message.isOutgoing && online && !system && message.id.isNotBlank()) addAction("撤回消息", Icons.Rounded.Undo) {
            messageMenu = null
            scope.launch { controller.action("recall", session, JSONObject().put("message_id", message.id), state.historyProfileKey).onFailure { error = it.message } }
        }
        addAction("原始消息", Icons.Rounded.DataObject) { inspection = message.rawJson.ifBlank { message.text }; messageMenu = null }
        ModalBottomSheet(onDismissRequest = { messageMenu = null }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(message.senderName.ifBlank { "消息操作" }, style = MaterialTheme.typography.titleLarge)
                Text(message.text.take(160), maxLines = 3, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                actions.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { (title, icon, click) ->
                            Surface(onClick = click, shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Column(Modifier.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text(title, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    reactionTarget?.let { message ->
        AlertDialog(onDismissRequest = { reactionTarget = null }, title = { Text("选择表情回应") }, text = {
            Column {
                listOf("14", "76", "178", "2", "21", "66", "85", "96").chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        for (face in row) TextButton(onClick = {
                            reactionTarget = null
                            val target = session
                            val profile = state.historyProfileKey
                            if (target?.id == message.sessionId) scope.launch {
                                val params = JSONObject().put("seq", ChatReactions.sequence(message)).put("face_id", face.toInt())
                                controller.action("reaction", target, params, profile)
                                    .onSuccess { error = null; notice = "已发送表情回应" }.onFailure { error = it.message }
                            }
                        }, modifier = Modifier.weight(1f)) { Text(faceEmoji(face), style = MaterialTheme.typography.titleLarge) }
                    }
                }
            }
        }, confirmButton = { TextButton({ reactionTarget = null }) { Text("取消") } })
    }
    if (members && session != null) GroupMembersDialog(session, controller, state.historyProfileKey, onDismiss = { members = false },
        onMention = { id, name ->
            extras = extras + MessageContent.segment("at", "qq", id).apply { getJSONObject("data").put("_app_name", name) }.toString()
            members = false
        })
    profileTarget?.let { (id, name) ->
        UserProfileDialog(id, name, config, session, controller, state.historyProfileKey, { profileTarget = null },
            if (session?.isGroup == true && online) ({
                extras = extras + MessageContent.segment("at", "qq", id).apply { getJSONObject("data").put("_app_name", name) }.toString()
            }) else null)
    }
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
