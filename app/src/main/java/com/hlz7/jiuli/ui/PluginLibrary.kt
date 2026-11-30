package com.hlz7.jiuli.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hlz7.jiuli.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

internal data class ManagementFeedback(val busy: Boolean = false, val error: String? = null, val result: String? = null)
internal val LocalManagementFeedback = staticCompositionLocalOf { ManagementFeedback() }

@Composable
internal fun PluginLibrary(local: LocalManagement, api: PanelApi?, plugins: List<ManagedPlugin>, recycled: Boolean,
    busy: Boolean, run: (String, suspend () -> Unit) -> Unit, confirm: (String, suspend () -> Unit) -> Unit,
    modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var opened by remember { mutableStateOf<ManagedPlugin?>(null) }
    var versions by remember { mutableStateOf<ManagedPlugin?>(null) }
    var docs by remember { mutableStateOf<List<String>>(emptyList()) }
    var markdown by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    val shown = plugins.filter { it.recycled == recycled && it.name.contains(query, true) }
    LaunchedEffect(plugins) { selected = selected.intersect(plugins.filter { it.recycled }.map { it.storageId }.toSet()) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeading(if (recycled) "插件回收站" else "已安装插件",
            if (recycled) "恢复后重新启用；彻底删除不可撤回" else "点击查看文档 · Git 插件可切换历史版本")
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("筛选插件 · ${shown.size} 项") })
        if (recycled) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = if (shown.all { it.storageId in selected }) emptySet() else shown.map { it.storageId }.toSet() }) { Text("全选 / 取消") }
                TextButton(enabled = selected.isNotEmpty() && !busy, onClick = {
                    val entries = plugins.filter { it.recycled && it.storageId in selected }
                    confirm("恢复所选 ${entries.size} 个插件？同名冲突时停止，已恢复的条目会保留。") {
                        entries.forEach { if (api == null) local.recycle(it.name, true, it.storageId)
                            else api.call("/api/plugins-market/restore", JSONObject().put("dir", it.storageId)) }
                        selected = emptySet()
                    }
                }) { Text("恢复 (${selected.size})") }
                TextButton(enabled = selected.isNotEmpty() && !busy, onClick = {
                    val entries = selected.toSet()
                    confirm("永久删除回收站中 ${entries.size} 项？此操作无法恢复。") {
                        if (api == null) local.purgePlugins(entries)
                        else api.call("/api/plugins-market/trash/remove", JSONObject().put("dirs", JSONArray(entries.toList())))
                        selected = emptySet()
                    }
                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
            }
        }
        if (shown.isEmpty()) EmptyPanel(if (recycled) Icons.Rounded.DeleteOutline else Icons.Rounded.Extension,
            if (recycled) "回收站为空" else "暂无匹配插件", "可以在插件市场安装，或在交互终端使用 Git 安装。")
        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(shown, key = { it.storageId }) { plugin ->
                ListItem(modifier = Modifier.clickable(enabled = !busy) {
                    if (recycled) selected = if (plugin.storageId in selected) selected - plugin.storageId else selected + plugin.storageId
                    else {
                        opened = plugin; docs = emptyList(); markdown = null; title = plugin.name
                        run("读取插件文档") {
                            if (api == null) {
                                docs = local.pluginDocuments(plugin.name)
                                docs.firstOrNull()?.let { document ->
                                    markdown = local.readPluginDocument(plugin.name, document)
                                    title = "${plugin.name} / $document"
                                }
                            }
                            else markdown = api.call("/api/plugins-market/readme?name=${encode(plugin.name)}").let {
                                it.optString("markdown").ifBlank { it.optString("content") }
                            }
                        }
                    }
                }, headlineContent = { Text(plugin.name) },
                    supportingContent = { Text(if (recycled) "已停用 · 可恢复" else if (plugin.git) "Git 仓库 · 文档与历史版本" else "目录插件 · Markdown 文档") },
                    leadingContent = {
                        if (recycled) Checkbox(plugin.storageId in selected, { selected = if (plugin.storageId in selected) selected - plugin.storageId else selected + plugin.storageId })
                        else Icon(Icons.Rounded.Extension, null, tint = MaterialTheme.colorScheme.primary)
                    }, trailingContent = {
                        if (!recycled) Row {
                            if (plugin.git) IconButton(onClick = { versions = plugin }, enabled = !busy) { Icon(Icons.Rounded.History, "查看 ${plugin.name} 历史版本") }
                            IconButton(onClick = { confirm("卸载 ${plugin.name} 并移到回收站？") {
                                if (api == null) local.recycle(plugin.name, false)
                                else api.call("/api/plugins-market/uninstall", JSONObject().put("name", plugin.name))
                            } }, enabled = !busy) { Icon(Icons.Rounded.DeleteOutline, "卸载 ${plugin.name} 到回收站") }
                        }
                    })
            }
        }
    }
    opened?.let { plugin ->
        ManagementDocument(title, { opened = null }) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (api == null) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    docs.forEach { name -> TextButton(onClick = {
                        run("读取 $name") { markdown = local.readPluginDocument(plugin.name, name); title = "${plugin.name} / $name" }
                    }, enabled = !busy) { Text(name) } }
                }
                if (docs.isEmpty() && !busy) Text("此插件没有 Markdown 文档。")
            }
            markdown?.let { MarkdownDocument(it) }
        }
    }
    versions?.let { plugin ->
        RepositoryVersions(local, api, plugin.name, plugin.name, true, busy, run, confirm) { versions = null }
    }
}

@Composable
internal fun RepositoryVersions(local: LocalManagement, api: PanelApi?, id: String, name: String, plugin: Boolean,
    busy: Boolean, run: (String, suspend () -> Unit) -> Unit, confirm: (String, suspend () -> Unit) -> Unit,
    dismiss: () -> Unit) {
    var detail by remember(id) { mutableStateOf("") }
    var ref by remember(id) { mutableStateOf("") }
    var references by remember(id) { mutableStateOf<List<String>>(emptyList()) }
    var historyTab by remember { mutableIntStateOf(0) }
    suspend fun read(fetch: Boolean) {
        detail = if (api == null) local.repositoryHistory(id, fetch).toString()
        else api.call(if (plugin) "/api/plugins-market/versions?name=${encode(name)}" else "/api/git/logs?id=${encode(id)}").toString(2)
        references = if (api == null) local.versionReferences(id) else {
            val value = runCatching { JSONObject(detail) }.getOrDefault(JSONObject())
            val tags = value.optJSONArray("tags") ?: JSONArray()
            buildList {
                value.optString("branch").takeIf(String::isNotBlank)?.let(::add)
                for (index in 0 until tags.length()) add(tags.optJSONObject(index)?.optString("name") ?: tags.optString(index))
            }.filter(String::isNotBlank)
        }
    }
    LaunchedEffect(id) { run("读取历史版本") { read(false) } }
    ManagementDocument("$name · 版本", dismiss) {
        Text("输入标签、分支或提交哈希。切换前保存回退点；本地修改冲突时停止。", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(ref, { ref = it }, Modifier.fillMaxWidth(), label = { Text("历史版本 / 标签 / 提交") }, singleLine = true)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            references.take(80).forEach { value -> FilterChip(ref == value, { ref = value }, { Text(value) }, enabled = !busy) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { run("读取版本") { read(false) } }, enabled = !busy) { Text("刷新记录") }
            if (api == null) TextButton(onClick = { run("拉取远端引用") { read(true) } }, enabled = !busy) { Text("拉取标签与分支") }
            TextButton(onClick = {
                val chosen = ref
                confirm("将 $name 切换到 $chosen？") {
                    detail = if (api == null) { local.checkoutVersion(id, chosen); local.repositoryHistory(id).toString() }
                    else api.call(if (plugin) "/api/plugins-market/checkout" else "/api/git/checkout",
                        JSONObject().put(if (plugin) "name" else "id", if (plugin) name else id).put("ref", chosen)).toString(2)
                }
            }, enabled = !busy && ref.isNotBlank()) { Text("切换版本") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val model = runCatching { JSONObject(detail) }.getOrDefault(JSONObject())
        Text("当前分支：${model.optString("branch").ifBlank { "分离提交" }}", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("提交历史", "工作区改动").forEachIndexed { index, label -> FilterChip(historyTab == index, { historyTab = index }, { Text(label) }) }
        }
        LazyColumn(Modifier.weight(1f)) {
            val history = runCatching { JSONObject(detail).optJSONArray("logs") }.getOrNull()
            if (history != null && historyTab == 0) items(history.length()) { index ->
                val commit = history.optJSONObject(index)
                if (commit != null) TextButton({ ref = commit.optString("hash") }) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(commit.optString("subject"), style = MaterialTheme.typography.titleSmall)
                        Text("${commit.optString("hash").take(10)} · ${commit.optString("author")} · ${commit.optString("date").take(10)}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (historyTab == 1) item { MarkdownContent("```diff\n${model.optString("status")}\n${model.optString("diff").ifBlank { "没有本地差异或服务端未提供差异" }}\n```", {}) }
            if (historyTab == 0 && history?.length() == 0) item { Text("尚无提交记录，请刷新或检查仓库状态") }
        }
    }
}

@Composable
internal fun ManagementDocument(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val feedback = LocalManagementFeedback.current
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars()
        CompositionLocalProvider(LocalGlassEnabled provides false) {
            Surface(Modifier.fillMaxSize().then(entranceMotion(title, panel = true)), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceHeader(title) { IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, "关闭详情") } }
                    feedback.error?.let { ErrorNotice(it) }
                    feedback.result?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                    content()
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.MarkdownDocument(markdown: String) {
    val context = LocalContext.current
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            MarkdownContent(markdown.take(200_000), { text ->
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Markdown", text))
            })
            if (markdown.length > 200_000) Text("文档过长，仅预览前200000字符。完整文档可通过文件编辑器打开。")
        }
    }
}

private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
