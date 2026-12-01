package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
    var permissions by remember { mutableStateOf(false) }
    var allowFull by remember { mutableStateOf(false) }
    var showJobs by remember { mutableStateOf(false) }
    var providers by remember { mutableStateOf(false) }
    var quickModel by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<AiSession?>(null) }
    var deleting by remember { mutableStateOf<AiSession?>(null) }
    var editWorkspace by remember { mutableStateOf<AiWorkspace?>(null) }
    var workspaceName by remember { mutableStateOf("我的工作区") }
    var exportText by remember { mutableStateOf("") }
    var uiError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val dragging by list.interactionSource.collectIsDraggedAsState()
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
    LaunchedEffect(state.route, state.busy) {
        if (!state.busy) state.route?.let { route ->
            agent.routeHandled()
            if (route == "ai_settings") settings = true else onNavigate(route)
        }
    }
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(current?.id) { follow = true }
    LaunchedEffect(rows.size, state.live, state.thinking) {
        if (follow) list.scrollToItem(rows.size + (if (rows.isEmpty()) 1 else 0) + (if (state.busy) 1 else 0))
    }
    LaunchedEffect(dragging) { if (dragging) follow = false else if (!list.canScrollForward) follow = true }
    Column(Modifier.fillMaxSize()) {
        WorkspaceHeader("JiuLi 助手", "${workspace.name} · ${archive.settings.model.ifBlank { "配置模型后开始" }}") {
            IconButton(onClick = { drawer = true }) { Icon(Icons.Rounded.Forum, "AI 会话记录") }
            IconButton(onClick = { workspaces = true }, enabled = !state.busy) { Icon(Icons.Rounded.CreateNewFolder, "AI 工作区") }
            IconButton(onClick = { settings = true }, enabled = !state.busy) { Icon(Icons.Rounded.Tune, "AI 接口设置") }
            IconButton(onClick = { usage = true }) { Icon(Icons.Rounded.QueryStats, "上下文与用量") }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
        val statistics = remember(shownMessages) { AiUsage.summarize(JSONArray(shownMessages)) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip(onClick = { providers = true }, label = { Text(archive.providers.firstOrNull { it.id == archive.activeProvider }?.label ?: "供应商") })
            AssistChip(onClick = { quickModel = true }, label = { Text("${archive.settings.model.ifBlank { "选模型" }} · ${archive.settings.reasoning.label}") })
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val interrupted = archive.sessions.firstOrNull { it.id == archive.selected }?.interrupted == true
        if (interrupted && !state.busy && uiError == null && state.error == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("任务已中断，工具结果仍在会话中", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(agent::retry) { Text("继续任务") }
            }
        }
        (uiError ?: state.error)?.let {
            ErrorNotice(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!state.busy && rows.any { row -> row.optString("role") == "user" }) TextButton(agent::retry) {
                    Text(if (interrupted) "继续任务" else "重试")
                }
                TextButton({ uiError = null; agent.clearError() }) { Text("关闭提示") }
            }
        }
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
                                color = MaterialTheme.colorScheme.surface.copy(alpha = .86f), modifier = Modifier.fillMaxWidth(), border = surfaceOutline()) {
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
                            Surface(shape = RoundedCornerShape(20.dp, 20.dp, 10.dp, 20.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .9f),
                                border = surfaceOutline(.5f),
                                modifier = Modifier.widthIn(max = 340.dp)) { SelectionContainer { Text(text, Modifier.padding(14.dp)) } }
                        }
                        "assistant" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.optString("_thinking").takeIf { it.isNotBlank() }?.let { thought -> AiThinking(thought) }
                            if (text.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text("JiuLi", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                MarkdownContent(text, copy, archive.settings.responseFontSize)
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
                        if (state.thinking.isNotBlank()) AiThinking(state.thinking)
                        if (state.live.isNotBlank()) MarkdownContent(state.live, copy, archive.settings.responseFontSize)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(state.status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                item(key = "reply-end") { Spacer(Modifier.height(1.dp)) }
            }
            if (list.canScrollForward) SmallFloatingActionButton(onClick = {
                follow = true; scope.launch { list.animateScrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) }
            }, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "查看最新 AI 内容") }
        }
        if (rows.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable { usage = true }.padding(horizontal = 16.dp, vertical = 5.dp)) {
            val total = if (statistics.requests > 0) "${statistics.input + statistics.output} tok" else "${statistics.characters} 字"
            val cache = statistics.cacheRate?.let { "%.0f%%".format(it) } ?: "—"
            val speed = statistics.tokensPerSecond?.let { "%.0f tok/s".format(it) } ?: "—"
            Text("${statistics.turns}轮 · ${statistics.tools}工具 · $total · 缓存 $cache · $speed",
                Modifier.weight(1f).horizontalScroll(rememberScrollState()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val usedCharacters = remember(shownMessages) { AiHistory.bounded(JSONArray(shownMessages), archive.settings.contextCharacters).toString().length }
            val fraction = (usedCharacters.toFloat() / archive.settings.contextCharacters).coerceIn(0f, 1f)
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxSize(), strokeWidth = 2.dp,
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
            }
        }
        AiComposer(draft, { draft = it }, workspace.name, workspace.permission ?: archive.settings.permission,
            state.busy, !state.loading, send = {
                try {
                    archive.settings.validate()
                    if (current == null) agent.newSession(workspace.id)
                    follow = true; agent.send(draft)
                    if (agent.state.value.busy) { draft = ""; uiError = null }
                } catch (failure: Exception) { uiError = failure.message }
            }, stop = agent::cancel, chooseWorkspace = { workspaces = true }, choosePermission = { permissions = true },
            attach = { logPicker.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
            knowledge = { knowledge = true }, newSession = { agent.newSession(workspace.id) }, jobs = { showJobs = true })
    }
    if (settings) AiSettingsDialog(archive.settings, agent, { settings = false }, archive.providers.firstOrNull { it.id == archive.activeProvider })
    if (providers) AiProviderLibrary(agent) { providers = false }
    if (quickModel) AiQuickModel(agent) { quickModel = false }
    if (usage) AiUsagePanel(JSONArray(shownMessages), archive.settings.contextCharacters,
        state.contextPreview.takeIf { state.contextSession == current?.id }.orEmpty()) { usage = false }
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
    if (knowledge) KnowledgeDialog({ knowledge = false }, { route -> knowledge = false; if (route == "ai_settings") settings = true else onNavigate(route) })
    state.question?.let { question ->
        var answer by remember(question) { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = agent::cancel) {
            Column(Modifier.fillMaxWidth().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("助手需要补充信息", style = MaterialTheme.typography.titleLarge)
                Text(question.text)
                question.options.forEach { option -> OutlinedButton({ question.response.complete(option) }, Modifier.fillMaxWidth()) { Text(option) } }
                OutlinedTextField(answer, { answer = it }, Modifier.fillMaxWidth(), label = { Text("或填写自己的回答") }, maxLines = 5)
                Button({ question.response.complete(answer.take(4000)) }, Modifier.fillMaxWidth(), enabled = answer.isNotBlank()) { Text("回答并继续") }
            }
        }
    }
    if (showJobs) AiJobsSheet({ showJobs = false })
    if (permissions) ModalBottomSheet(onDismissRequest = { permissions = false }) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${workspace.name} · 权限", style = MaterialTheme.typography.titleLarge)
            PermissionChoices(workspace.permission ?: archive.settings.permission) { mode ->
                if (mode == AiPermission.FULL) allowFull = true
                else { agent.workspace(workspace.copy(permission = mode)); permissions = false }
            }
            TextButton({ agent.workspace(workspace.copy(permission = null)); permissions = false }) { Text("跟随全局权限") }
        }
    }
    if (allowFull) AlertDialog(onDismissRequest = { allowFull = false }, title = { Text("授予完全控制权限？") },
        text = { Text("当前工作区的文件、配置和命令工具将自动执行。可随时停止，并可在工具记录查看执行内容。") },
        confirmButton = { TextButton({ agent.workspace(workspace.copy(permission = AiPermission.FULL)); allowFull = false; permissions = false }) { Text("授予完全控制") } },
        dismissButton = { TextButton({ allowFull = false }) { Text("取消") } })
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
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .8f), border = surfaceOutline(.46f)) {
        Column {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                Icon(Icons.Rounded.BuildCircle, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                Text(if (result.contains("\"error\"")) "失败" else if (result.isBlank()) "处理中" else "完成", style = MaterialTheme.typography.labelSmall)
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(16.dp))
            }
            if (fn.optString("name") == "update_plan") {
                val steps = remember(fn.optString("arguments")) { runCatching { JSONObject(fn.getString("arguments")).getJSONArray("steps") }.getOrNull() }
                if (steps != null) Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(minOf(steps.length(), 8)) { index ->
                        val step = steps.getJSONObject(index)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (step.optString("status") == "completed") Icons.Rounded.CheckCircle else if (step.optString("status") == "in_progress") Icons.Rounded.PlayCircleOutline else Icons.Rounded.RadioButtonUnchecked,
                                null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(step.optString("title"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (steps.length() > 8) Text("共${steps.length()}步，展开查看全部", style = MaterialTheme.typography.labelSmall)
                }
            }
            AnimatedVisibility(expanded) { Column(Modifier.padding(12.dp)) {
                SelectionContainer { Text("参数\n${fn.optString("arguments")}\n\n结果\n${result.ifBlank { "等待结果" }}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                TextButton(onClick = { copy(result) }) { Text("复制结果") }
            } }
        }
    }
}

@Composable
private fun AiThinking(thought: String) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        TextButton({ expanded = !expanded }) {
            Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
            Text(if (expanded) "收起思考过程" else "查看思考过程", style = MaterialTheme.typography.labelMedium)
        }
        AnimatedVisibility(expanded) { SelectionContainer { Text(thought, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KnowledgeDialog(dismiss: () -> Unit, navigate: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().then(entranceMotion("knowledge", panel = true)), color = MaterialTheme.colorScheme.background) { Column(Modifier.safeDrawingPadding()) {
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
