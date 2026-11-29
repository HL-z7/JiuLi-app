package com.hlz7.jiuli.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.json.JSONArray
import org.json.JSONObject

/** Common tools target the adapter, never the transport directly; all mutations use the captured profile. */
@Composable
internal fun ConversationTools(session: ChatSession, config: ProtocolConfig?, profile: String?, messages: List<MessageEnvelope>,
    controller: ProtocolController, online: Boolean, initialTab: Int = 0, dismiss: () -> Unit, jump: (MessageEnvelope) -> Unit) {
    var tab by remember { mutableIntStateOf(initialTab) }
    var query by remember { mutableStateOf("") }
    var mediaKind by remember { mutableStateOf("image") }
    var error by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Triple<String, String, JSONObject>?>(null) }
    var user by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var folderStack by remember { mutableStateOf<List<String>>(emptyList()) }
    var files by remember { mutableStateOf(JSONObject()) }
    val context = LocalContext.current
    val options = remember { SessionPreferences.get(context) }
    val optionsRevision by options.revision.collectAsStateWithLifecycle()
    val pinned = remember(optionsRevision) { options.pinned(profile, session.id) }
    var alias by remember { mutableStateOf(options.alias(profile, session.id)) }
    val scope = rememberCoroutineScope()
    fun call(name: String, params: JSONObject = JSONObject(), done: (JSONObject) -> Unit = { output = it.toString(2) }) {
        if (busy) return
        scope.launch {
            busy = true; error = null
            try { controller.action(name, session, params, profile).onSuccess(done).onFailure { error = it.message } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
            finally { busy = false }
        }
    }
    ManagementDocument("${session.title} · 会话工具", dismiss) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("记录搜索", "图片与附件", "资料与管理").forEachIndexed { index, label ->
                FilterChip(tab == index, { tab = index; output = "" }, { Text(label) })
            }
            if (session.isGroup) FilterChip(tab == 3, { tab = 3 }, { Text("群文件") })
        }
        error?.let { ErrorNotice(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (tab) {
            0, 1 -> {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("搜索已加载 ${messages.size} 条：正文 / 昵称 / QQ") }, singleLine = true)
                if (tab == 1) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("image" to "图片", "record" to "语音", "video" to "视频", "file" to "文件", "forward" to "转发").forEach { (kind, label) ->
                        FilterChip(mediaKind == kind, { mediaKind = kind }, { Text(label) }); Spacer(Modifier.width(6.dp))
                    }
                }
                val filtered = remember(messages, query, tab, mediaKind) {
                    messages.filter { row ->
                        (query.isBlank() || row.text.contains(query, true) || row.senderName.contains(query, true) || row.senderId.contains(query)) &&
                            (tab == 0 || MessageContent.parts(row).any { it.type == mediaKind || mediaKind == "image" && it.type in setOf("flash", "bface")
                                || mediaKind == "forward" && it.type in setOf("node", "long_msg") })
                    }
                }
                Row {
                    TextButton(onClick = {
                        val text = filtered.joinToString("\n\n") { "${formatTime(it.timestamp, "yyyy-MM-dd HH:mm:ss")} ${it.senderName} (${it.senderId})\n${it.text}" }
                        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, text.take(250_000)), "导出当前筛选消息")) }.onFailure { error = it.message }
                    }, enabled = filtered.isNotEmpty()) { Text("分享 / 导出 ${filtered.size} 条") }
                    TextButton(onClick = { scope.launch { controller.select(session, profile) } }, enabled = online && !busy) { Text("刷新记录") }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = MessageIdentity::messageKey) { row ->
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${row.senderName} · ${formatTime(row.timestamp, "MM-dd HH:mm:ss")}", style = MaterialTheme.typography.labelMedium)
                                if (tab == 1) RichMessageContent(row, config, controller, online)
                                else Text(row.text, maxLines = 6, style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { jump(row) }) { Text("定位到聊天") }
                            }
                        }
                    }
                }
            }
            2 -> {
                OutlinedTextField(alias, { alias = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("本机会话备注") }, singleLine = true)
                Row {
                    TextButton(onClick = { options.alias(profile, session.id, alias); output = "本机备注已保存" }, enabled = profile != null) { Text("保存备注") }
                    TextButton(onClick = { options.pin(profile, session.id, !pinned) }, enabled = profile != null) { Text(if (pinned) "取消置顶" else "置顶会话") }
                }
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text(if (session.isGroup) "成员 QQ" else "用户 QQ") }, singleLine = true)
                TextButton(onClick = {
                    val id = user.ifBlank { if (!session.isGroup) session.id.substringAfter(':') else config?.selfId.orEmpty() }
                    if (id.toLongOrNull() == null) error = "请输入有效 QQ" else call("profile", JSONObject().put("user_id", id.toLong()))
                }, enabled = online && !busy) { Text("读取用户资料") }
                if (session.isGroup) {
                    OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), label = { Text("名片文字 / 禁言秒数（0 为解除）") }, singleLine = true)
                    LazyColumn(Modifier.weight(1f)) {
                        item {
                            Text("管理操作要求协议端具备能力，机器人有相应群权限。", style = MaterialTheme.typography.bodySmall)
                            listOf(
                                Triple("设置群名片", "setCard", JSONObject().put("card", value)),
                                Triple("禁言此成员", "muteMember", JSONObject().put("duration", value.toIntOrNull() ?: -1)),
                                Triple("设为管理员", "setAdmin", JSONObject().put("enable", true)),
                                Triple("取消管理员", "setAdmin", JSONObject().put("enable", false)),
                                Triple("移出群聊", "kick", JSONObject().put("reject_add_request", false)),
                            ).forEach { (label, action, params) ->
                                TextButton(onClick = {
                                    val id = user.toLongOrNull()
                                    if (id == null || id <= 0) error = "请输入有效成员 QQ"
                                    else if (action == "muteMember" && value.toIntOrNull() !in 0..2_592_000) error = "禁言范围为 0 至 2592000 秒"
                                    else confirm = Triple("$label：$user？", action, params.put("user_id", id))
                                }, enabled = online && !busy) { Text(label) }
                            }
                            Row {
                                TextButton(onClick = { confirm = Triple("开启 ${session.title} 全员禁言？", "muteAll", JSONObject().put("enable", true)) }, enabled = online && !busy) { Text("全员禁言") }
                                TextButton(onClick = { confirm = Triple("解除全员禁言？", "muteAll", JSONObject().put("enable", false)) }, enabled = online && !busy) { Text("解除全员禁言") }
                            }
                            TextButton(onClick = { confirm = Triple("让机器人退出 ${session.title}？", "quit", JSONObject()) }, enabled = online && !busy) { Text("退出群聊", color = MaterialTheme.colorScheme.error) }
                            if (output.isNotBlank()) SelectionContainer { Text(output, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                } else LazyColumn(Modifier.weight(1f)) { item { SelectionContainer { Text(output, style = MaterialTheme.typography.bodySmall) } } }
            }
            3 -> {
                Text("部分群文件接口属于协议端扩展，支持情况以服务端返回为准。", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = {
                        if (folderStack.isNotEmpty()) { folder = folderStack.last(); folderStack = folderStack.dropLast(1) }
                        call(if (folder.isBlank()) "groupFiles" else "folderFiles", JSONObject().put("folder_id", folder)) { files = it }
                    }, enabled = online && !busy && folderStack.isNotEmpty()) { Text("上一级") }
                    TextButton(onClick = { call(if (folder.isBlank()) "groupFiles" else "folderFiles", JSONObject().put("folder_id", folder)) { files = it } }, enabled = online && !busy) { Text("读取 / 刷新") }
                }
                LazyColumn(Modifier.weight(1f)) {
                    val dirs = files.optJSONArray("folders") ?: JSONArray()
                    items(dirs.length()) { index ->
                        val dir = dirs.optJSONObject(index) ?: JSONObject()
                        TextButton(onClick = {
                            val next = dir.optString("folder_id")
                            folderStack = folderStack + folder; folder = next
                            call("folderFiles", JSONObject().put("folder_id", next)) { files = it }
                        }, enabled = !busy) { Text("📁 ${dir.optString("folder_name").ifBlank { dir.optString("name") }}") }
                    }
                    val rows = files.optJSONArray("files") ?: JSONArray()
                    items(rows.length()) { index ->
                        val file = rows.optJSONObject(index) ?: JSONObject()
                        ListItem(headlineContent = { Text(file.optString("file_name").ifBlank { file.optString("name") }) },
                            supportingContent = { Text(formatBytes(file.optLong("file_size", file.optLong("size")))) },
                            trailingContent = { TextButton(onClick = {
                                call("groupFile", JSONObject().put("file_id", file.optString("file_id")).put("busid", file.optInt("busid")).put("folder_id", folder)) {
                                    val uri = Uri.parse(it.optString("url"))
                                    require(uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank()) { "下载地址无效" }
                                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                }
                            }, enabled = online && !busy) { Text("打开") } })
                    }
                }
            }
        }
    }
    confirm?.let { (title, action, params) ->
        AlertDialog({ confirm = null }, title = { Text("确认群操作") }, text = { Text(title) },
            confirmButton = { TextButton(onClick = { confirm = null; call(action, params) { output = "操作已提交成功" } }) { Text("确认") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}
