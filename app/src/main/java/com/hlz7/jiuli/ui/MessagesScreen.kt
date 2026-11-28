package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hlz7.jiuli.protocol.ChatSession
import com.hlz7.jiuli.protocol.MessageEnvelope
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.protocol.ProtocolUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MessagesScreen(state: ProtocolUiState, controller: ProtocolController, onConversationOpen: (Boolean) -> Unit) {
    var manager by rememberSaveable { mutableStateOf(false) }
    var add by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var openId by rememberSaveable(state.historyProfileKey) { mutableStateOf<String?>(null) }
    var clearSession by remember { mutableStateOf(false) }
    var clearAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val drafts = rememberSaveableStateHolder()
    val duration = motionDuration(300)
    DisposableEffect(Unit) { onDispose { onConversationOpen(false) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        LaunchedEffect(openId, wide) { onConversationOpen(openId != null && !wide) }
        BackHandler(openId != null && !wide) { openId = null }
        val open: (ChatSession) -> Unit = { session ->
            openId = session.id
            scope.launch { controller.select(session, state.historyProfileKey) }
        }
        val list: @Composable (Modifier) -> Unit = { modifier ->
            SessionList(state, controller, openId, { manager = true }, { clearAll = true }, open, modifier)
        }
        val conversation: @Composable (String?, Modifier) -> Unit = { destination, modifier ->
            if (destination == null) EmptyPanel(Icons.AutoMirrored.Rounded.Message, "打开一段会话",
                "在左侧选择群聊或私聊，消息会在这里显示。", modifier = modifier)
            else drafts.SaveableStateProvider("${state.historyProfileKey}:$destination") {
                Conversation(state, destination, controller, { openId = null }, { clearSession = true }, modifier)
            }
        }
        if (wide) Row(Modifier.fillMaxSize()) {
            list(Modifier.width(330.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            conversation(openId, Modifier.weight(1f).fillMaxHeight())
        } else AnimatedContent(openId, modifier = Modifier.fillMaxSize(), transitionSpec = {
            val sign = if (targetState != null) 1 else -1
            (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { sign * it / 5 }) togetherWith
                (fadeOut(tween(duration / 2)) + slideOutHorizontally(tween(duration)) { -sign * it / 7 })
        }, label = "conversation-navigation") { destination ->
            if (destination != null) conversation(destination, Modifier.fillMaxSize()) else list(Modifier.fillMaxSize())
        }
    }
    if (manager) ProtocolManagerSheet(state, controller, onDismiss = { manager = false }, onEdit = { index ->
        editing = index; manager = false; add = true
    }, onAdd = { editing = null; manager = false; add = true })
    if (add) ProtocolEditor(state.configs.getOrNull(editing ?: -1), controller, editing,
        onDismiss = { add = false; editing = null; manager = true })
    if (clearSession || clearAll) AlertDialog(onDismissRequest = { clearSession = false; clearAll = false },
        icon = { Icon(Icons.Rounded.DeleteOutline, null) },
        title = { Text(if (clearAll) "清空全部本地消息？" else "清空这段会话的本地消息？") },
        text = { Text("只删除本机加密缓存，不会删除服务端记录。重新读取服务端历史时，消息可能再次出现。") },
        confirmButton = { TextButton(onClick = {
            val all = clearAll
            clearSession = false; clearAll = false
            scope.launch {
                val cleared = if (all) controller.clearAllHistory() else controller.clearSelectedHistory()
                if (cleared) openId = null
            }
        }) { Text("清空本机记录") } },
        dismissButton = { TextButton(onClick = { clearSession = false; clearAll = false }) { Text("取消") } })
}

@Composable
private fun SessionList(state: ProtocolUiState, controller: ProtocolController, openId: String?, onManage: () -> Unit,
                        onClearAll: () -> Unit, onOpen: (ChatSession) -> Unit, modifier: Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var visible by remember(state.historyProfileKey) { mutableStateOf(state.sessions) }
    var searching by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val compact = isCompactHeight()
    LaunchedEffect(query, state.sessions, state.historyProfileKey) {
        searching = true
        try {
            if (query.isBlank()) visible = state.sessions else {
                delay(250)
                visible = controller.searchSessions(query)
            }
        } finally { searching = false }
    }
    Column(modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 14.dp)) {
        PageIntro("消息", "让每一段对话，都井然有序。") {
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreHoriz, "消息管理菜单") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text("刷新会话") }, onClick = { more = false; scope.launch { controller.refreshSessions() } },
                        leadingIcon = { Icon(Icons.Rounded.Refresh, null) })
                    DropdownMenuItem(text = { Text("清空全部本地记录") }, onClick = { more = false; onClearAll() },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) })
                }
            }
        }
        Surface(onClick = onManage, color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
            Row(Modifier.fillMaxWidth().padding(if (compact) 9.dp else 15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                if (!compact) IconTile(Icons.Rounded.Cable, Modifier.size(40.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(state.status, style = MaterialTheme.typography.titleSmall)
                    if (!compact) Text(state.configs.getOrNull(state.activeIndex)?.let { "${it.kind.label} · ${it.selfId}" }
                        ?: "${state.configs.size} 个已保存连接",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(if (state.configs.isEmpty()) "添加" else "管理", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        state.error?.let { ErrorNotice(it) }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            shape = RoundedCornerShape(17.dp), placeholder = { Text("搜索会话或消息…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清除搜索") }
            })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("全部", "群聊", "私聊").forEachIndexed { index, label ->
                FilterChip(filter == index, { filter = index }, label = { Text(label) })
            }
            Spacer(Modifier.weight(1f))
            if (searching) CircularProgressIndicator(Modifier.size(16.dp).align(Alignment.CenterVertically), strokeWidth = 2.dp)
        }
        val sessions = visible.filter { filter == 0 || (filter == 1) == it.isGroup }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (sessions.isEmpty() && !searching) item {
                EmptyPanel(Icons.AutoMirrored.Rounded.Message,
                    if (query.isNotBlank()) "没有找到相关对话" else "对话从连接开始",
                    if (query.isNotBlank()) "试试会话名称、账号或消息中的关键词。"
                    else "添加 OneBot 11、NapCat 或 icqq-web 连接，查看实时消息或本机离线记录。",
                    action = { FilledTonalButton(onClick = onManage) { Text(if (state.configs.isEmpty()) "添加协议连接" else "管理协议连接") } })
            }
            items(sessions, key = { it.id }) { session ->
                Surface(onClick = { onOpen(session) }, modifier = Modifier.animateItem(fadeInSpec = tween(motionDuration(160)),
                    placementSpec = tween(motionDuration(260)), fadeOutSpec = tween(motionDuration(120))),
                    shape = RoundedCornerShape(18.dp),
                    color = if (openId == session.id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SessionAvatar(session)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(session.title, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(7.dp))
                                Text(formatTime(session.updatedAt, if (isToday(session.updatedAt)) "HH:mm" else "MM-dd"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(session.lastMessage.ifBlank { if (session.isGroup) "群聊 · ${session.id.substringAfter(':')}" else "私聊 · ${session.id.substringAfter(':')}" },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionAvatar(session: ChatSession, modifier: Modifier = Modifier) {
    Surface(modifier.size(44.dp), shape = RoundedCornerShape(15.dp),
        color = if (session.isGroup) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            if (session.isGroup) Icon(Icons.Rounded.Group, null, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            else Text(session.title.firstOrNull()?.toString() ?: "?", fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

@Composable
private fun Conversation(state: ProtocolUiState, openId: String, controller: ProtocolController, onBack: () -> Unit,
                         onClear: () -> Unit, modifier: Modifier) {
    var draft by rememberSaveable { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    val session = state.selected?.takeIf { it.id == openId }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val list = rememberLazyListState()
    val motion = LocalMotionEnabled.current
    var initialScroll by remember(openId) { mutableStateOf(true) }
    val messages = if (session == null) emptyList() else state.messages
    LaunchedEffect(messages.lastOrNull()?.id, messages.size, session?.id) {
        if (messages.isNotEmpty()) {
            val nearBottom = (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 3
            if (initialScroll || nearBottom || messages.last().isOutgoing) {
                if (initialScroll || !motion) list.scrollToItem(messages.lastIndex) else list.animateScrollToItem(messages.lastIndex)
                initialScroll = false
            }
        }
    }
    Column(modifier) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回会话列表") }
                session?.let { SessionAvatar(it, Modifier.size(38.dp)) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(session?.title ?: "正在打开会话…", style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (state.activeIndex >= 0) "${if (session?.isGroup == true) "群聊" else "私聊"} · ${state.status}" else "离线记录 · 只读",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreVert, "会话操作") }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text("复制会话编号") }, onClick = {
                            more = false
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("会话编号", openId))
                        })
                        DropdownMenuItem(text = { Text("清空本机会话记录") }, onClick = { more = false; onClear() }, enabled = session != null)
                    }
                }
            }
        }
        state.error?.let { ErrorNotice(it, Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
        if (messages.isEmpty()) EmptyPanel(Icons.AutoMirrored.Rounded.Message, if (session == null) "正在读取会话" else "还没有消息",
            if (session == null) "稍等片刻，或返回列表重试。" else "收到或发送的消息会显示在这里。",
            modifier = Modifier.weight(1f))
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
                Column(Modifier.animateItem(fadeInSpec = tween(motionDuration(160)),
                    placementSpec = tween(motionDuration(260)), fadeOutSpec = tween(motionDuration(120)))) {
                    if (index == 0 || formatTime(messages[index - 1].timestamp, "yyyy-MM-dd") != formatTime(message.timestamp, "yyyy-MM-dd")) {
                        Text(formatTime(message.timestamp, "MM月dd日"), Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    MessageBubble(message, session?.isGroup == true)
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
            Row(Modifier.fillMaxWidth().imePadding().padding(12.dp), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                val enabled = state.activeIndex >= 0 && session != null
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), enabled = enabled, maxLines = 5,
                    placeholder = { Text(if (enabled) "输入消息…" else "连接协议后可发送消息") },
                    shape = RoundedCornerShape(20.dp), textStyle = MaterialTheme.typography.bodyMedium)
                FilledIconButton(enabled = enabled && draft.isNotBlank() && !state.sending,
                    onClick = {
                        val text = draft.trim()
                        scope.launch { if (controller.send(text) && draft.trim() == text) draft = "" }
                    }, modifier = Modifier.size(52.dp), shape = RoundedCornerShape(18.dp)) {
                    if (state.sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Icon(Icons.AutoMirrored.Rounded.Send, "发送消息", Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: MessageEnvelope, group: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bubbleWidth = maxWidth * .88f
        Column(Modifier.fillMaxWidth(), horizontalAlignment = if (message.isOutgoing) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (group && !message.isOutgoing) Text(message.senderName.ifBlank { message.senderId },
                Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(modifier = Modifier.widthIn(max = bubbleWidth),
                color = if (message.isOutgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                    bottomEnd = if (message.isOutgoing) 5.dp else 18.dp, bottomStart = if (message.isOutgoing) 18.dp else 5.dp)) {
                SelectionContainer {
                    Text(message.text.ifBlank { "（非文本消息）" }, Modifier.padding(horizontal = 15.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(formatTime(message.timestamp), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun isToday(timestamp: Long): Boolean = formatTime(timestamp, "yyyy-MM-dd") == formatTime(System.currentTimeMillis(), "yyyy-MM-dd")
