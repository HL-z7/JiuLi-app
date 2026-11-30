package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hlz7.jiuli.protocol.ChatSession
import com.hlz7.jiuli.protocol.MessageEnvelope
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.protocol.ProtocolUiState
import com.hlz7.jiuli.protocol.SessionPreferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    val travel = LocalAppearance.current.motion.travel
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
            (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { (sign * it * travel / 5).toInt() }) togetherWith
                (fadeOut(tween(duration / 2)) + slideOutHorizontally(tween(duration)) { (-sign * it * travel / 7).toInt() })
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    var sessionMenu by remember { mutableStateOf<ChatSession?>(null) }
    var remark by remember { mutableStateOf<ChatSession?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val appearance = LocalAppearance.current
    val context = LocalContext.current
    val options = remember { SessionPreferences.get(context) }
    val optionsRevision by options.revision.collectAsStateWithLifecycle()
    val avatarConfig = state.configs.getOrNull(state.activeIndex) ?: state.configs.firstOrNull {
        runCatching { com.hlz7.jiuli.protocol.MessageIdentity.profileKey(it) }.getOrNull() == state.historyProfileKey
    }
    var sortByName by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(query, state.sessions, state.historyProfileKey, optionsRevision) {
        searching = true
        try {
            if (query.isBlank()) visible = state.sessions else {
                delay(250)
                visible = (controller.searchSessions(query) + state.sessions.filter {
                    options.alias(state.historyProfileKey, it.id).contains(query, true)
                }).distinctBy { it.id }
            }
        } finally { searching = false }
    }
    Column(modifier) {
        WorkspaceHeader("消息", state.configs.getOrNull(state.activeIndex)?.let { "${it.selfId} · ${state.status}" } ?: state.status) {
            IconButton(onClick = onManage) { Icon(Icons.Rounded.ManageAccounts, "管理协议连接") }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreVert, "消息管理菜单") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text("新建会话") }, onClick = { more = false; newSession = true }, enabled = state.historyProfileKey != null)
                    DropdownMenuItem(text = { Text("刷新会话") }, onClick = { more = false; scope.launch { controller.refreshSessions() } })
                    DropdownMenuItem(text = { Text(if (sortByName) "按最近消息排序" else "按名称排序") }, onClick = { sortByName = !sortByName; more = false })
                    DropdownMenuItem(text = { Text("清空全部本地记录") }, onClick = { more = false; onClearAll() })
                }
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true,
            shape = RoundedCornerShape(16.dp), placeholder = { Text("搜索会话或消息") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清除搜索") } })
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("全部", "群聊", "私聊", "置顶").forEachIndexed { index, label ->
                FilterChip(filter == index, { filter = index }, label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary))
            }
            Spacer(Modifier.weight(1f))
            Text("${visible.size} 个", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (searching) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        }
        state.error?.let { ErrorNotice(it, Modifier.padding(horizontal = 12.dp)) }
        val sessions = remember(visible, filter, sortByName, optionsRevision) {
            visible.filter { filter == 0 || filter == 3 && options.pinned(state.historyProfileKey, it.id) ||
                filter == 1 && it.isGroup || filter == 2 && !it.isGroup }
                .let { if (sortByName) it.sortedBy { row -> options.alias(state.historyProfileKey, row.id).ifBlank { row.title }.lowercase() } else it }
                .sortedByDescending { options.pinned(state.historyProfileKey, it.id) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp + LocalNavigationClearance.current)) {
            if (sessions.isEmpty() && !searching) item {
                EmptyPanel(Icons.AutoMirrored.Rounded.Message, if (query.isBlank()) "连接你的消息账号" else "没有找到相关会话",
                    "支持 OneBot 11、NapCat 和 icqq-web；可管理连接或查看离线记录。",
                    action = { FilledTonalButton(onClick = onManage) { Text("管理协议连接") } })
            }
            items(sessions, key = { it.id }) { session ->
                Surface(modifier = Modifier.animateItem(
                    fadeInSpec = tween(motionDuration(180)), placementSpec = tween(motionDuration(220)))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .combinedClickable(onClick = { focus.clearFocus(); onOpen(session) }, onLongClick = { sessionMenu = session }),
                    shape = RoundedCornerShape(18.dp), border = surfaceOutline(if (openId == session.id) .8f else .48f),
                    color = if (openId == session.id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = .91f)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = if (appearance.compactLists) 68.dp else 84.dp).padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (appearance.showAvatars) QqAvatar(session.id.substringAfter(':'), session.title, avatarConfig,
                            group = session.isGroup, provided = session.avatar, online = state.activeIndex >= 0, modifier = Modifier.size(46.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(options.alias(state.historyProfileKey, session.id).ifBlank { session.title }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatTime(session.updatedAt, if (isToday(session.updatedAt)) "HH:mm" else "MM-dd"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (appearance.showPreviews) Text(session.lastMessage.take(160).ifBlank { session.id.substringAfter(':') },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val unread = options.unread(state.historyProfileKey, session.id)
                        if (unread > 0) Badge(containerColor = MaterialTheme.colorScheme.error) { Text(if (unread > 99) "99+" else unread.toString()) }
                        if (options.pinned(state.historyProfileKey, session.id)) Icon(Icons.Rounded.PushPin, "已置顶", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    sessionMenu?.let { session ->
        ModalBottomSheet(onDismissRequest = { sessionMenu = null }) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(options.alias(state.historyProfileKey, session.id).ifBlank { session.title }, style = MaterialTheme.typography.titleLarge)
                Text("${if (session.isGroup) "群" else "QQ"} ${session.id.substringAfter(':')}", style = MaterialTheme.typography.bodySmall)
                TextButton({ sessionMenu = null; onOpen(session) }) { Text("打开聊天") }
                TextButton({
                    options.pin(state.historyProfileKey, session.id, !options.pinned(state.historyProfileKey, session.id)); sessionMenu = null
                }, enabled = state.historyProfileKey != null) { Text(if (options.pinned(state.historyProfileKey, session.id)) "取消置顶" else "置顶会话") }
                TextButton({ remark = session; sessionMenu = null }) { Text("修改本地备注") }
                TextButton({
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("QQ", session.id.substringAfter(':'))); sessionMenu = null
                }) { Text("复制号码") }
            }
        }
    }
    remark?.let { session ->
        var text by remember(session.id) { mutableStateOf(options.alias(state.historyProfileKey, session.id)) }
        AlertDialog(onDismissRequest = { remark = null }, title = { Text("本地会话备注") },
            text = { OutlinedTextField(text, { text = it.take(100) }, label = { Text("备注名称") }, singleLine = true) },
            confirmButton = { TextButton({ options.alias(state.historyProfileKey, session.id, text); remark = null }, enabled = state.historyProfileKey != null) { Text("保存") } },
            dismissButton = { TextButton({ remark = null }) { Text("取消") } })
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

private fun isToday(timestamp: Long): Boolean = formatTime(timestamp, "yyyy-MM-dd") == formatTime(System.currentTimeMillis(), "yyyy-MM-dd")
