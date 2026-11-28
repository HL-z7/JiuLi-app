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
                RichConversation(state, destination, controller, { openId = null }, { clearSession = true }, modifier)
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
    var newSession by remember { mutableStateOf(false) }
    var newQq by remember { mutableStateOf("") }
    var newGroup by remember { mutableStateOf(false) }
    var newError by remember { mutableStateOf<String?>(null) }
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
                    DropdownMenuItem(text = { Text("新建会话") }, onClick = { more = false; newSession = true },
                        enabled = state.historyProfileKey != null, leadingIcon = { Icon(Icons.Rounded.AddComment, null) })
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
    if (newSession) AlertDialog(onDismissRequest = { newSession = false }, title = { Text("打开新会话") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(newQq, { newQq = it }, label = { Text(if (newGroup) "群号" else "好友 QQ 号") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(newGroup, { newGroup = it }); Text("群聊") }
            Text("使用当前协议账号；能否发送由账号关系与协议权限决定。", style = MaterialTheme.typography.bodySmall)
            newError?.let { ErrorNotice(it) }
        }
    }, confirmButton = { TextButton(onClick = { scope.launch {
        try { val session = controller.openSession(newQq.trim(), newGroup); newSession = false; onOpen(session) }
        catch (failure: Exception) { newError = failure.message }
    } }, enabled = newQq.isNotBlank()) { Text("打开会话") } },
        dismissButton = { TextButton(onClick = { newSession = false }) { Text("取消") } })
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

private fun isToday(timestamp: Long): Boolean = formatTime(timestamp, "yyyy-MM-dd") == formatTime(System.currentTimeMillis(), "yyyy-MM-dd")
