package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.ai.*
import com.hlz7.jiuli.protocol.ProtocolController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiScreen(protocols: ProtocolController, onNavigate: (String) -> Unit) {
    val context = LocalContext.current
    val agent = remember { AiAgent.get(context, protocols) }
    val state by agent.state.collectAsStateWithLifecycle()
    val archive = state.archive
    val current = archive.sessions.firstOrNull { it.id == archive.selected }
    var workspaceId by rememberSaveable { mutableStateOf("framework") }
    val workspace = archive.workspaces.firstOrNull { it.id == (current?.workspace ?: workspaceId) } ?: archive.workspaces.first()
    var draft by rememberSaveable(current?.id) { mutableStateOf("") }
    var drawer by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var workspaces by remember { mutableStateOf(false) }
    var knowledge by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<AiSession?>(null) }
    var deleting by remember { mutableStateOf<AiSession?>(null) }
    var editWorkspace by remember { mutableStateOf<AiWorkspace?>(null) }
    var workspaceName by remember { mutableStateOf("我的工作区") }
    var exportText by remember { mutableStateOf("") }
    var uiError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val shownMessages = if (state.busy && state.inProgress.isNotBlank()) state.inProgress else current?.messages ?: "[]"
    val rows = remember(shownMessages) { val data = JSONArray(shownMessages)
        (0 until data.length()).map { data.getJSONObject(it) } }
    val copy: (String) -> Unit = { value -> context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AI 内容", value)) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(exportText.toByteArray()) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { uiError = failure.message }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val next = AiWorkspace(name = workspaceName.ifBlank { "文件夹工作区" }, tree = uri.toString())
            agent.workspace(next); workspaceId = next.id; agent.newSession(next.id); workspaces = false
        } catch (failure: Exception) { uiError = failure.message }
    }
    val logPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        val buffer = ByteArray(64_001); var used = 0
                        while (used < buffer.size) { val count = input.read(buffer, used, buffer.size - used); if (count < 0) break; used += count }
                        require(used <= 64_000) { "诊断附件超过64KB，请先截取相关日志" }
                        com.hlz7.jiuli.runtime.WorkspaceMirror.decodeTextPreview(buffer.copyOf(used), 64_000)
                    }
                }
                val tail = com.hlz7.jiuli.runtime.LogRedactor.clean(text).takeLast(12_000)
                draft = "请分析以下文本附件，先诊断，再告诉我需要确认的修复步骤。\n${if (text.length > 12_000) "（仅附末尾12000字符）" else ""}\n\n$tail"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { uiError = failure.message }
        }
    }
    LaunchedEffect(state.route) { state.route?.let { agent.routeHandled(); onNavigate(it) } }
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(current?.id) { follow = true }
    LaunchedEffect(rows.size, state.live) {
        if (follow && list.layoutInfo.totalItemsCount > 0) list.scrollToItem(list.layoutInfo.totalItemsCount - 1)
    }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) follow = !list.canScrollForward }
    Column(Modifier.fillMaxSize()) {
        WorkspaceHeader("JiuLi 助手", "${workspace.name} · ${archive.settings.model.ifBlank { "配置模型后开始" }}") {
            IconButton(onClick = { drawer = true }) { Icon(Icons.Rounded.Forum, "AI 会话记录") }
            IconButton(onClick = { workspaces = true }, enabled = !state.busy) { Icon(Icons.Rounded.CreateNewFolder, "AI 工作区") }
            IconButton(onClick = { settings = true }, enabled = !state.busy) { Icon(Icons.Rounded.Tune, "AI 接口设置") }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        (uiError ?: state.error)?.let { ErrorNotice(it, Modifier.padding(12.dp)) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                if (rows.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        IconTile(Icons.Rounded.AutoAwesome, Modifier.size(54.dp))
                        Text("把问题交给助手\n把控制留在手里", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("独立于框架运行。检查日志、理解配置、阅读插件文档，再一起完成修复。",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = { workspaces = true }, label = { Text(workspace.name) }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) })
                            AssistChip(onClick = { knowledge = true }, label = { Text("功能知识树") }, leadingIcon = { Icon(Icons.Rounded.AccountTree, null, Modifier.size(16.dp)) })
                        }
                        listOf("检查框架启动失败的原因，先不要修改文件", "看看插件有哪些缺失依赖，给我修复方案", "我想修改背景和主题，帮我找到配置入口").forEach { prompt ->
                            Surface(onClick = { draft = prompt }, shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = .5f), modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(prompt, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    Icon(Icons.Rounded.NorthWest, null, Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                items(rows.indices.toList(), key = { it }) { index ->
                    val row = rows[index]
                    val role = row.optString("role")
                    val text = row.optString("content").takeUnless { it == "null" }.orEmpty()
                    when (role) {
                        "user" -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            Surface(shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .8f),
                                modifier = Modifier.widthIn(max = 340.dp)) { SelectionContainer { Text(text, Modifier.padding(14.dp)) } }
                        }
                        "assistant" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (text.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text("JiuLi", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                AiMarkdown(text, copy)
                                Row {
                                    IconButton(onClick = { copy(text) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.ContentCopy, "复制 AI 回复", Modifier.size(16.dp)) }
                                    if (index == rows.lastIndex && !state.busy) IconButton(onClick = agent::retry, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Rounded.Refresh, "重新生成 AI 回复", Modifier.size(16.dp))
                                    }
                                }
                            }
                            val calls = row.optJSONArray("tool_calls") ?: JSONArray()
                            for (i in 0 until calls.length()) {
                                val call = calls.getJSONObject(i)
                                val result = rows.drop(index + 1).firstOrNull { it.optString("tool_call_id") == call.getString("id") }?.optString("content").orEmpty()
                                AiToolRow(call, result, copy)
                            }
                        }
                    }
                }
                if (state.busy) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.live.isNotBlank()) AiMarkdown(state.live, copy)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(state.status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            if (list.canScrollForward) SmallFloatingActionButton(onClick = {
                follow = true; scope.launch { list.animateScrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) }
            }, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "查看最新 AI 内容") }
        }
        Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = .82f), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
            Column(Modifier.imePadding().padding(horizontal = 12.dp, vertical = 6.dp).padding(bottom = LocalNavigationClearance.current)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (current == null) agent.newSession(workspace.id) else workspaces = true }, enabled = !state.busy) {
                        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)); Text(workspace.name, maxLines = 1)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { logPicker.launch(arrayOf("text/*", "application/json", "application/octet-stream")) }, enabled = !state.busy) {
                        Icon(Icons.Rounded.AttachFile, "附加错误日志或文本文件", Modifier.size(20.dp))
                    }
                    IconButton(onClick = { knowledge = true }) { Icon(Icons.Rounded.AccountTree, "AI 功能知识树", Modifier.size(20.dp)) }
                    IconButton(onClick = { agent.newSession(workspace.id) }, enabled = !state.busy) { Icon(Icons.Rounded.Add, "新建 AI 会话") }
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), maxLines = 6, shape = RoundedCornerShape(18.dp),
                        placeholder = { Text("描述问题，或粘贴错误日志…") })
                    FilledIconButton(onClick = {
                        if (state.busy) agent.cancel() else {
                            if (current == null) agent.newSession(workspace.id)
                            follow = true; agent.send(draft)
                            if (agent.state.value.busy) { draft = ""; uiError = null }
                        }
                    }, enabled = !state.loading && (state.busy || draft.isNotBlank())) {
                        Icon(if (state.busy) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send, if (state.busy) "停止 AI 处理" else "发送给 AI")
                    }
                }
            }
        }
    }
    if (settings) AiSettingsDialog(archive.settings, agent, { settings = false })
    if (drawer) ModalBottomSheet(onDismissRequest = { drawer = false }) {
        WorkspaceHeader("会话", "按工作区保存 · 本机加密") {
            IconButton(onClick = { drawer = false; agent.newSession(workspace.id) }, enabled = !state.busy) { Icon(Icons.Rounded.Add, "新增 AI 会话") }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            archive.workspaces.forEach { group ->
                val sessions = archive.sessions.filter { it.workspace == group.id }.sortedByDescending { it.updated }
                if (sessions.isNotEmpty()) item { Text(group.name, Modifier.padding(16.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                items(sessions, key = { it.id }) { session ->
                    var menu by remember { mutableStateOf(false) }
                    ListItem(headlineContent = { Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { IconButton(onClick = { agent.select(session.id); workspaceId = group.id; drawer = false }, enabled = !state.busy) {
                            Icon(if (session.id == current?.id) Icons.Rounded.Chat else Icons.Rounded.ChatBubbleOutline, "打开 AI 会话 ${session.title}")
                        } },
                        supportingContent = { Text(formatTime(session.updated, "MM-dd HH:mm")) },
                        trailingContent = { Box {
                            IconButton(onClick = { menu = true }, enabled = !state.busy) { Icon(Icons.Rounded.MoreHoriz, "AI 会话操作") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("打开") }, onClick = { agent.select(session.id); drawer = false; menu = false })
                                DropdownMenuItem(text = { Text("重命名") }, onClick = { rename = session; menu = false })
                                DropdownMenuItem(text = { Text("导出会话") }, onClick = { exportText = session.json().toString(2); exporter.launch("JiuLi-AI-${session.id}.json"); menu = false })
                                DropdownMenuItem(text = { Text("删除会话") }, onClick = { deleting = session; menu = false })
                            }
                        } }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .3f)))
                }
            }
            if (archive.sessions.isEmpty()) item { Text("还没有会话", Modifier.padding(24.dp)) }
        }
    }
    if (workspaces) ModalBottomSheet(onDismissRequest = { workspaces = false }) {
        WorkspaceHeader("工作区", "每个会话固定使用自己的文件范围")
        LazyColumn(Modifier.heightIn(max = 450.dp)) {
            items(archive.workspaces, key = { it.id }) { item ->
                ListItem(headlineContent = { Text(item.name) }, supportingContent = {
                    Text(if (item.framework) "框架文件与管理工具" else if (item.tree.isBlank()) "独立文件区 · 不依赖框架" else Uri.parse(item.tree).lastPathSegment.orEmpty())
                }, leadingContent = { IconButton(onClick = { workspaceId = item.id; agent.newSession(item.id); workspaces = false }, enabled = !state.busy) {
                    Icon(if (item.framework) Icons.Rounded.DeveloperBoard else Icons.Rounded.Folder, "使用工作区 ${item.name}")
                } }, trailingContent = { IconButton(onClick = { editWorkspace = item }, enabled = !state.busy) { Icon(Icons.Rounded.EditNote, "编辑工作区说明 ${item.name}") } })
            }
        }
        OutlinedTextField(workspaceName, { workspaceName = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("新工作区名称") }, singleLine = true)
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { folder.launch(null) }, enabled = !state.busy) { Text("选择自定义文件夹") }
            Button(onClick = {
                val next = AiWorkspace(name = workspaceName.ifBlank { "独立工作区" })
                agent.workspace(next); workspaceId = next.id; agent.newSession(next.id); workspaces = false
            }, enabled = !state.busy) { Text("新建独立工作区") }
        }
    }
    editWorkspace?.let { item ->
        var text by remember(item.id) { mutableStateOf(item.instructions) }
        AlertDialog(onDismissRequest = { editWorkspace = null }, title = { Text("${item.name} · 工作区说明") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("项目约定、排障偏好和上下文") }, minLines = 5, maxLines = 10) },
            confirmButton = { TextButton(onClick = { agent.workspace(item.copy(instructions = text)); editWorkspace = null }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editWorkspace = null }) { Text("取消") } })
    }
    rename?.let { item ->
        var text by remember(item.id) { mutableStateOf(item.title) }
        AlertDialog(onDismissRequest = { rename = null }, title = { Text("重命名会话") }, text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { agent.rename(item.id, text); rename = null }) { Text("保存") } })
    }
    deleting?.let { item -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除会话？") },
        text = { Text("删除“${item.title}”的本机 AI 历史。工作区文件保留。") },
        confirmButton = { TextButton(onClick = { agent.delete(item.id); deleting = null }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }) }
    if (knowledge) KnowledgeDialog({ knowledge = false }, { route -> knowledge = false; onNavigate(route) })
    state.approval?.let { approval ->
        Dialog(onDismissRequest = { approval.response.complete(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().fillMaxHeight(.86f).padding(12.dp), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    Text(approval.title, style = MaterialTheme.typography.titleLarge)
                    Text("请检查即将执行的内容", Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Text(approval.detail, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { approval.response.complete(false) }) { Text("拒绝") }
                        Button(onClick = { approval.response.complete(true) }) { Text("确认本次操作") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiToolRow(call: JSONObject, result: String, copy: (String) -> Unit) {
    var expanded by remember(call.optString("id")) { mutableStateOf(false) }
    val fn = call.getJSONObject("function")
    val title = AiTools.specs.firstOrNull { it.name == fn.optString("name") }?.title ?: fn.optString("name")
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .45f)) {
        Column {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                Icon(Icons.Rounded.BuildCircle, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                Text(if (result.contains("\"error\"")) "失败" else if (result.isBlank()) "处理中" else "完成", style = MaterialTheme.typography.labelSmall)
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(16.dp))
            }
            AnimatedVisibility(expanded) { Column(Modifier.padding(12.dp)) {
                SelectionContainer { Text("参数\n${fn.optString("arguments")}\n\n结果\n${result.ifBlank { "等待结果" }}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                TextButton(onClick = { copy(result) }) { Text("复制结果") }
            } }
        }
    }
}

@Composable
private fun AiMarkdown(text: String, copy: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        text.split("```").forEachIndexed { index, block ->
            if (index % 2 == 1) {
                val code = block.substringAfter('\n', block).trimEnd()
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .65f), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(block.substringBefore('\n').take(25), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            IconButton(onClick = { copy(code) }, Modifier.size(28.dp)) { Icon(Icons.Rounded.ContentCopy, "复制代码", Modifier.size(15.dp)) }
                        }
                        SelectionContainer { Text(code, Modifier.horizontalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    }
                }
            } else if (block.isNotBlank()) SelectionContainer { Text(buildAnnotatedString {
                val normalized = block.trim().replace(Regex("(?m)^#{1,6} "), "").replace(Regex("(?m)^[-*] "), "• ")
                var from = 0
                Regex("\\*\\*(.+?)\\*\\*").findAll(normalized).forEach {
                    append(normalized.substring(from, it.range.first)); pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(it.groupValues[1]); pop(); from = it.range.last + 1
                }
                append(normalized.substring(from))
            }, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KnowledgeDialog(dismiss: () -> Unit, navigate: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column(Modifier.safeDrawingPadding()) {
            WorkspaceHeader("功能知识树", "${AiKnowledge.nodes.size} 个知识节点") { IconButton(dismiss) { Icon(Icons.Rounded.Close, "关闭知识树") } }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp), placeholder = { Text("搜索功能、配置或故障") }, singleLine = true)
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AiKnowledge.nodes.filter { query.isBlank() || "$it".contains(query, true) }.groupBy { it.branch }.forEach { (branch, nodes) ->
                    item { Text(branch, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
                    items(nodes, key = { it.id }) { node -> Panel {
                        Text(node.title, style = MaterialTheme.typography.titleMedium)
                        Text(node.body, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { navigate(node.route) }) { Text("打开对应功能") }
                    } }
                }
            }
        } }
    }
}

@Composable
private fun AiSettingsDialog(initial: AiSettings, agent: AiAgent, dismiss: () -> Unit) {
    var settings by remember { mutableStateOf(initial) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column(Modifier.safeDrawingPadding().imePadding()) {
            WorkspaceHeader("AI 接口设置", "兼容 Chat Completions 的第三方服务") { IconButton(dismiss) { Icon(Icons.Rounded.Close, "关闭 AI 设置") } }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Panel {
                    Text("模型服务", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(settings.endpoint, { settings = settings.copy(endpoint = it) }, Modifier.fillMaxWidth(), label = { Text("API 地址") }, placeholder = { Text("https://你的接口/v1") }, singleLine = true)
                    OutlinedTextField(settings.key, { settings = settings.copy(key = it) }, Modifier.fillMaxWidth(), label = { Text("API 密钥（本机加密）") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(settings.model, { settings = settings.copy(model = it) }, Modifier.fillMaxWidth(), label = { Text("模型 ID") }, singleLine = true)
                    OutlinedButton(onClick = { scope.launch {
                        busy = true; message = null
                        try { models = agent.models(settings); message = "连接成功，获取 ${models.size} 个模型" }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { message = failure.message }
                        finally { busy = false }
                    } }, enabled = !busy) { Text(if (busy) "正在测试…" else "测试连接并读取模型") }
                    if (models.isNotEmpty()) Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                        models.forEach { model -> TextButton(onClick = { settings = settings.copy(model = model) }) { Text(model) } }
                    }
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("地址可填写 /v1 根地址或完整 /chat/completions 路径。模型列表接口不可用时，可直接填写模型 ID 保存。", style = MaterialTheme.typography.bodySmall)
                }
                Panel {
                    AiToggle("流式回复", settings.streaming) { settings = settings.copy(streaming = it) }
                    AiToggle("工具链调用", settings.tools) { settings = settings.copy(tools = it) }
                    AiToggle("允许本机／局域网 HTTP", settings.allowLanHttp) { settings = settings.copy(allowLanHttp = it) }
                    Text("不支持 function calling 的接口可关闭工具链，仅进行对话。密钥只发送到你填写的接口，不跟随重定向。", style = MaterialTheme.typography.bodySmall)
                    Text("每次最多 ${settings.rounds} 轮工具处理", style = MaterialTheme.typography.labelLarge)
                    Slider(settings.rounds.toFloat(), { settings = settings.copy(rounds = it.toInt()) }, valueRange = 1f..16f, steps = 14)
                    OutlinedTextField(settings.instructions, { settings = settings.copy(instructions = it) }, Modifier.fillMaxWidth(), label = { Text("全局回复偏好") }, minLines = 3, maxLines = 6)
                }
            }
            Button(onClick = { try { agent.configure(settings); dismiss() } catch (failure: Exception) { message = failure.message } },
                modifier = Modifier.fillMaxWidth().padding(16.dp), enabled = !busy) { Text("保存 AI 配置") }
        } }
    }
}

@Composable
private fun AiToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(checked, change) }
}
