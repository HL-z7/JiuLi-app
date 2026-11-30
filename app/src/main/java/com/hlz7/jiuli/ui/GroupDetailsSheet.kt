package com.hlz7.jiuli.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupDetailsSheet(session: ChatSession, config: ProtocolConfig?, profile: String?, controller: ProtocolController,
    online: Boolean, clear: () -> Unit, manage: () -> Unit, files: () -> Unit, showProfile: (String, String) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember { SessionPreferences.get(context) }
    val revision by preferences.revision.collectAsStateWithLifecycle()
    val quiet = remember(revision) { preferences.quiet(profile, session.id) }
    var members by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var mutedMembers by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var info by remember { mutableStateOf(JSONObject()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var mutedOnly by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf<Pair<String, JSONObject>?>(null) }
    val scope = rememberCoroutineScope()
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) error = "系统通知未开启，仍可在 App 内查看消息"
    }
    LaunchedEffect(profile, session.id) {
        if (online) {
            busy = true
            controller.action("groupInfo", session, expectedProfile = profile).onSuccess { info = it.optJSONObject("data") ?: it.optJSONObject("info") ?: it }.onFailure { error = it.message }
            controller.action("members", session, expectedProfile = profile).onSuccess { response ->
                val list = response.optJSONArray("members") ?: response.optJSONArray("items") ?: JSONArray()
                members = (0 until list.length()).mapNotNull(list::optJSONObject)
            }.onFailure { error = it.message }
            busy = false
        }
    }
    LaunchedEffect(mutedOnly) {
        if (mutedOnly && online && config?.kind == ProtocolKind.ICQQ_WEB) {
            busy = true
            controller.action("muteList", session, expectedProfile = profile).onSuccess { result ->
                val list = result.optJSONArray("members") ?: result.optJSONObject("data")?.optJSONArray("members") ?: JSONArray()
                mutedMembers = (0 until list.length()).mapNotNull(list::optJSONObject)
            }.onFailure { error = it.message }
            busy = false
        }
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.92f).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(info.optString("group_name").ifBlank { session.title }, style = MaterialTheme.typography.headlineSmall)
            Text("${members.size.takeIf { it > 0 } ?: info.optInt("member_count")} 人 · 群 ${session.id.substringAfter(':')}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { ErrorNotice(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.NotificationsOff, null)
                Column(Modifier.weight(1f).padding(12.dp)) {
                    Text("消息免打扰", style = MaterialTheme.typography.titleMedium)
                    Text("开启后只提醒 @我 / @全体；通知需系统授权", style = MaterialTheme.typography.bodySmall)
                }
                Switch(quiet, { value -> preferences.quiet(profile, session.id, value) }, enabled = profile != null)
            }
            if (Build.VERSION.SDK_INT >= 33) TextButton({ notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("启用系统消息通知") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ confirmation = "muteAll" to JSONObject().put("enable", true) }, enabled = online && !busy) { Text("全员禁言") }
                FilledTonalButton({ confirmation = "muteAll" to JSONObject().put("enable", false) }, enabled = online && !busy) { Text("解除禁言") }
                IconButton(files, enabled = online) { Icon(Icons.Rounded.FolderOpen, "群文件") }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("群成员 · 搜索昵称 / QQ") }, leadingIcon = { Icon(Icons.Rounded.Search, null) })
            val shown = (if (mutedOnly && config?.kind == ProtocolKind.ICQQ_WEB) mutedMembers else members).filter { member ->
                val text = "${member.optString("card")} ${member.optString("nickname")} ${member.optString("user_id")}"
                val muted = member.optLong("mute_left") > 0 || member.optLong("remainSeconds") > 0 || member.optLong("shutup_time") > System.currentTimeMillis() / 1000
                text.contains(query, true) && (!mutedOnly || muted)
            }
            LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(shown, key = { it.optString("user_id") }) { member ->
                    val id = member.optString("user_id")
                    val name = member.optString("card").ifBlank { member.optString("nickname") }.ifBlank { id }
                    val role = when (member.optString("role")) { "owner" -> "群主"; "admin" -> "管理员"; else -> "成员" }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        QqAvatar(id, name, config, modifier = Modifier.size(50.dp), online = online, click = { showProfile(id, name) })
                        Text(name, Modifier.padding(top = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        Text(role, style = MaterialTheme.typography.labelSmall, color = if (role == "成员") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                    }
                }
                item(span = { GridItemSpan(4) }) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(mutedOnly, { mutedOnly = !mutedOnly }, { Text("禁言名单") })
                    TextButton(clear) { Text("清聊天缓存") }
                    TextButton(manage) { Text("更多管理") }
                } }
                item(span = { GridItemSpan(4) }) {
                    TextButton({ confirmation = "quit" to JSONObject() }, enabled = online) { Text("退出群聊", color = MaterialTheme.colorScheme.error) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    confirmation?.let { (action, body) -> AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("确认群管理操作？") },
        text = { Text(if (action == "quit") "让机器人退出 ${session.title}？" else if (body.optBoolean("enable")) "开启 ${session.title} 全员禁言？" else "解除 ${session.title} 全员禁言？") },
        confirmButton = { TextButton({
            confirmation = null
            scope.launch { busy = true; controller.action(action, session, body, profile).onFailure { error = it.message }; busy = false }
        }) { Text("确认") } }, dismissButton = { TextButton({ confirmation = null }) { Text("取消") } }) }
}

@Composable
internal fun ForwardDraftDialog(self: String, dismiss: () -> Unit, prepared: (JSONArray) -> Unit) {
    var sender by remember { mutableStateOf(self) }
    var name by remember { mutableStateOf("我") }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("合并转发编辑器") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("用空行分隔消息节点。生成后可预览标准消息段，再明确点击发送。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(sender, { sender = it }, Modifier.fillMaxWidth(), label = { Text("显示发送者 QQ") }, singleLine = true)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("显示昵称") }, singleLine = true)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("转发内容") }, minLines = 4, maxLines = 9)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton({
        try {
            require(sender.toLongOrNull()?.let { it > 0 } == true && name.isNotBlank()) { "请填写有效 QQ 和昵称" }
            val lines = text.split(Regex("\\n\\s*\\n")).filter(String::isNotBlank)
            require(lines.size in 1..64 && text.length <= 30_000) { "最多64个节点、30000字符" }
            prepared(JSONArray().apply { lines.forEach { content -> put(JSONObject().put("type", "node").put("data", JSONObject()
                .put("uin", sender).put("name", name).put("content", JSONArray().put(MessageContent.segment("text", "text", content))))) } })
        } catch (failure: Exception) { error = failure.message }
    }, enabled = text.isNotBlank()) { Text("预览消息段") } }, dismissButton = { TextButton(dismiss) { Text("取消") } })
}
