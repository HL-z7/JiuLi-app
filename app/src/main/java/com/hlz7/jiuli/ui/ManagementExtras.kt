package com.hlz7.jiuli.ui

import android.content.Intent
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.verticalScroll
import java.net.URLEncoder

private typealias PanelOperation = (String, suspend () -> Unit) -> Unit
private fun query(value: String) = URLEncoder.encode(value, "UTF-8")
private fun JSONArray?.rows(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

@Composable
internal fun PluginInstallDialog(initial: String, local: Boolean, busy: Boolean, dismiss: () -> Unit,
    install: (String, String, String, Boolean, PluginGitCredentials?, String?) -> Unit) {
    var url by remember { mutableStateOf(initial) }
    var name by remember { mutableStateOf(initial.trimEnd('/').substringAfterLast('/').removeSuffix(".git")) }
    var ref by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val acceleration = remember(context) { GitHubDownloadProxy(context) }
    var proxy by remember { mutableStateOf(acceleration.address) }
    var route by remember { mutableIntStateOf(0) }
    var branches by remember { mutableStateOf<List<String>>(emptyList()) }
    var branchError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = dismiss, title = { Text("安装插件") }, text = {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (local) "本机安装需要运行环境已安装，框架和终端处于停止状态。选择安装后会立即显示进度或错误。" else "交给所选面板安装，进度在市场任务列表中显示。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("HTTPS 仓库地址") }, maxLines = 2)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("插件目录") }, singleLine = true)
            if (local) {
                OutlinedTextField(ref, { ref = it }, Modifier.fillMaxWidth(), label = { Text("历史版本 / 标签（选填）") }, singleLine = true)
                TextButton({ scope.launch { try { branches = PluginCatalog.branches(context, url); branchError = null }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { branchError = failure.message } } }) { Text("读取分支") }
                Row(Modifier.horizontalScroll(rememberScrollState())) { branches.forEach { branch -> FilterChip(ref == branch, { ref = branch }, { Text(branch) }); Spacer(Modifier.width(5.dp)) } }
                branchError?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(if (acceleration.enabled) "自动加速" else "跟随设置", "直连", "指定代理").forEachIndexed { index, label ->
                        FilterChip(route == index, { route = index }, { Text(label) })
                    }
                }
                if (route == 2) OutlinedTextField(proxy, { proxy = it }, Modifier.fillMaxWidth(), label = { Text("HTTPS GitHub仓库代理前缀") }, placeholder = { Text("https://你的代理/") })
                OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("私库用户名（选填）") }, singleLine = true)
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("私库密钥（本次使用）") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Row { Checkbox(replace, { replace = it }); Text("同名旧插件移到回收站，保留配置与数据", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }, confirmButton = { TextButton({
        install(url.trim(), name.trim(), ref.trim(), replace, if (token.isBlank()) null else PluginGitCredentials(username, token), when (route) { 1 -> ""; 2 -> proxy.trim(); else -> null })
    }, enabled = !busy && url.isNotBlank() && name.isNotBlank()) { Text("确认安装") } },
        dismissButton = { TextButton(dismiss) { Text("取消") } })
}

@Composable
internal fun FileTreePicker(paths: List<Pair<String, String>>, selected: String, busy: Boolean, select: (String) -> Unit) {
    var prefix by remember { mutableStateOf<List<String>>(emptyList()) }
    var needle by remember { mutableStateOf("") }
    val normalized = paths.map { (name, value) -> Triple(value.replace('\\', '/').trimStart('/').split('/').filter(String::isNotBlank), name, value) }
    val matching = normalized.filter { it.third.contains(needle, true) || it.second.contains(needle, true) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(needle, { needle = it; prefix = emptyList() }, Modifier.fillMaxWidth(), placeholder = { Text("搜索文件树 · ${paths.size} 个文件") }, singleLine = true)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ prefix = emptyList() }) { Text("根目录") }
            prefix.forEachIndexed { index, name -> TextButton({ prefix = prefix.take(index + 1) }) { Text(name) } }
        }
        val under = matching.filter { it.first.take(prefix.size) == prefix }
        val directories = under.filter { it.first.size > prefix.size + 1 }.map { it.first[prefix.size] }.distinct().sorted()
        val leaves = under.filter { it.first.size == prefix.size + 1 }
        directories.forEach { dir -> TextButton({ prefix = prefix + dir }, enabled = !busy) { Icon(Icons.Rounded.FolderOpen, null); Text("  $dir") } }
        leaves.forEach { leaf -> TextButton({ select(leaf.third) }, enabled = !busy) {
            Icon(if (leaf.third == selected) Icons.Rounded.CheckCircle else Icons.Rounded.Description, null)
            Text("  ${leaf.first.last()}", maxLines = 2)
        } }
        if (under.isEmpty()) Text("没有匹配文件", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun ConfigurationManagement(local: LocalManagement, remote: PanelApi?, revision: Int, busy: Boolean,
    run: PanelOperation, confirm: PanelOperation) {
    val context = LocalContext.current
    val api = remote ?: remember { PanelApi.local(context) }
    val repository = remember { RuntimeFiles(context) }
    var entries by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var localFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var response by remember { mutableStateOf(JSONObject()) }
    var draft by remember { mutableStateOf("{}") }
    var original by remember { mutableStateOf("{}") }
    var jsonMode by remember { mutableStateOf(false) }
    val fieldDrafts = remember { mutableStateMapOf<String, String>() }
    val fieldErrors = remember { mutableStateMapOf<String, String>() }
    var keyword by remember { mutableStateOf("") }
    var framework by remember { mutableStateOf(false) }
    var configFiles by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var configPath by remember { mutableStateOf("") }
    var configOriginal by remember { mutableStateOf("") }
    var configRaw by remember { mutableStateOf("") }
    suspend fun load() {
        if (remote == null && framework) localFiles = local.configurationFiles()
        else if (framework) configFiles = api.call("/api/bot-config/files").optJSONArray("files").rows().map { it.optString("name", it.optString("path")) to it.getString("path") }
        else entries = api.call("/api/plugins-config/list").optJSONArray("plugins").rows()
    }
    LaunchedEffect(revision, framework) { run("读取配置索引") { load() } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row {
            FilterChip(!framework, { framework = false }, { Text("插件配置") })
            Spacer(Modifier.width(8.dp))
            FilterChip(framework, { framework = true }, { Text("框架配置") })
        }
        Panel {
            SectionHeading(if (framework) "框架配置文件" else "插件配置中心", if (remote == null) "本机锅巴配置 · 启动框架后自动读取guoba.support.js" else "服务端配置表单")
            OutlinedTextField(keyword, { keyword = it }, Modifier.fillMaxWidth(), label = { Text("搜索配置") }, singleLine = true)
            if (remote == null && framework) FileTreePicker(localFiles.filter { it.startsWith("config/") && it.contains(keyword, true) }.map { it to it }, "", busy) { path ->
                context.startActivity(Intent(context, EditorActivity::class.java).putStringArrayListExtra("path", ArrayList(path.split('/'))).putExtra("shared", false))
            } else if (framework) FileTreePicker(configFiles, configPath, busy) { path ->
                run("读取框架配置") {
                    val result = api.call("/api/bot-config/file?path=${query(path)}")
                    configPath = path; configRaw = result.optString("content"); configOriginal = configRaw
                }
            } else {
                entries.filter { it.toString().contains(keyword, true) }.forEach { plugin ->
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(plugin.optString("title", plugin.optString("name")), style = MaterialTheme.typography.titleSmall)
                            Text(plugin.optString("description").take(180), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({
                            selected = plugin
                            response = JSONObject(); draft = "{}"; original = "{}"
                            run("读取插件配置") {
                                response = api.call("/api/plugins-config/${query(plugin.getString("name"))}")
                                draft = (response.optJSONObject("data") ?: JSONObject()).toString(2); original = draft; jsonMode = false
                                fieldDrafts.clear(); fieldErrors.clear()
                            }
                        }, enabled = !busy && plugin.optBoolean("hasConfig", true)) { Text(if (plugin.optBoolean("hasConfig", true)) "配置" else "无配置") }
                    }
                }
                if (entries.isEmpty()) Text("服务端未提供可配置插件；可刷新或检查插件的 guoba.support/configInfo。")
            }
        }
        if (api != null && framework && configPath.isNotBlank()) Panel {
            SectionHeading(configPath, "保存前复查服务端内容，避免覆盖其他人的修改")
            OutlinedTextField(configRaw, { configRaw = it }, Modifier.fillMaxWidth(), minLines = 8, maxLines = 20, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            TextButton({
                val path = configPath; val value = configRaw; val baseline = configOriginal
                confirm("保存服务端配置 $path？") {
                    check(api.call("/api/bot-config/file?path=${query(path)}").optString("content") == baseline) { "配置已被修改，请重新加载后再保存" }
                    api.call("/api/bot-config/file", JSONObject().put("path", path).put("mode", "raw").put("content", value))
                    configOriginal = value
                }
            }, enabled = !busy && configRaw != configOriginal) { Text("确认保存配置") }
        }
    }
    selected?.let { plugin ->
        ManagementDocument("${plugin.optString("title", plugin.optString("name"))} · 配置", { if (!busy) selected = null }) {
            Row {
                FilterChip(!jsonMode, { jsonMode = false }, { Text("可视化表单") })
                Spacer(Modifier.width(8.dp))
                FilterChip(jsonMode, { jsonMode = true }, { Text("JSON") }, enabled = fieldErrors.isEmpty())
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val data = runCatching { JSONObject(draft) }.getOrNull()
            if (jsonMode) OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().weight(1f), label = { Text("配置 JSON") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (data == null) item { ErrorNotice("JSON 格式有误，请切换 JSON 修正") }
                else {
                    val flat = flattenConfig(data)
                    val originalValues = flattenConfig(JSONObject(original))
                    val fields = configFields(response.optJSONArray("schemas")).associateBy { it.optString("field") }
                    items((flat.keys().asSequence().toList() + fields.keys).distinct(), key = { it }) { key ->
                        val field = fields[key]; val value = flat.opt(key)
                        val originalType = originalValues.opt(key) ?: when (field?.optString("component")?.lowercase()) {
                            "switch" -> false; "inputnumber" -> 0; else -> value
                        }
                        val label = field?.optString("label")?.ifBlank { key } ?: key
                        Column {
                            if (originalType is Boolean) Row {
                                Text(label, Modifier.weight(1f)); Switch(value as? Boolean ?: originalType, { enabled ->
                                    flat.put(key, enabled); draft = expandConfig(flat).toString(2)
                                })
                            } else if ((field?.optJSONObject("componentProps")?.optJSONArray("options")?.length() ?: 0) > 0) {
                                Text(label, style = MaterialTheme.typography.titleSmall)
                                val choices = field!!.getJSONObject("componentProps").getJSONArray("options")
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    repeat(choices.length()) { index ->
                                        val option = choices.optJSONObject(index)
                                        val chosen = option?.opt("value") ?: choices.get(index)
                                        val values = if (value is JSONArray) (0 until value.length()).map { value.get(it) } else listOf(value)
                                        FilterChip(values.any { it.toString() == chosen.toString() }, {
                                            flat.put(key, if (value is JSONArray) JSONArray(if (values.any { it.toString() == chosen.toString() }) values.filterNot { it.toString() == chosen.toString() } else values + chosen) else chosen)
                                            draft = expandConfig(flat).toString(2)
                                        }, { Text(option?.optString("label")?.ifBlank { chosen.toString() } ?: chosen.toString()) })
                                    }
                                }
                            } else OutlinedTextField(fieldDrafts[key] ?: if (value == null || value == JSONObject.NULL) "" else value.toString(), { text ->
                                fieldDrafts[key] = text
                                try {
                                    flat.put(key, parseConfigField(originalType, text))
                                    draft = expandConfig(flat).toString(2); fieldErrors.remove(key)
                                } catch (_: Exception) { fieldErrors[key] = "请保留原字段类型：数字、数组或对象需格式正确" }
                            }, Modifier.fillMaxWidth(), label = { Text(label) }, maxLines = 5, isError = key in fieldErrors,
                                supportingText = { fieldErrors[key]?.let { Text(it) } })
                            Text(key + field?.optString("bottomHelpMessage").orEmpty().let { if (it.isBlank()) "" else " · $it" }, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row {
                TextButton({ draft = original; fieldErrors.clear(); fieldDrafts.clear() }) { Text("重置修改") }
                TextButton({ run("格式化 JSON") { draft = JSONObject(draft).toString(2) } }) { Text("格式化") }
                Button({
                    val raw = draft; val baseline = original; val name = plugin.getString("name")
                    confirm("保存 $name 的配置？") {
                        val fresh = api!!.call("/api/plugins-config/${query(name)}").optJSONObject("data") ?: JSONObject()
                        check(canonicalConfig(fresh) == canonicalConfig(JSONObject(baseline))) { "服务端配置已改变，请重新加载后保存" }
                        api.call("/api/plugins-config/${query(name)}", flattenConfig(JSONObject(raw)))
                        original = raw; fieldDrafts.clear(); fieldErrors.clear()
                    }
                }, enabled = !busy && data != null && draft != original && fieldErrors.isEmpty()) { Text("保存") }
            }
        }
    }
}

internal fun flattenConfig(value: JSONObject, prefix: String = "", output: JSONObject = JSONObject()): JSONObject {
    value.keys().forEach { key ->
        require(key !in setOf("__proto__", "constructor", "prototype")) { "配置字段不允许" }
        val name = if (prefix.isBlank()) key else "$prefix.$key"
        val item = value.get(key)
        if (item is JSONObject && item.length() > 0) flattenConfig(item, name, output) else output.put(name, item)
    }
    return output
}
internal fun expandConfig(value: JSONObject): JSONObject = JSONObject().apply {
    value.keys().forEach { key ->
        val parts = key.split('.'); var parent = this
        parts.dropLast(1).forEach { part -> parent = parent.optJSONObject(part) ?: JSONObject().also { parent.put(part, it) } }
        parent.put(parts.last(), value.get(key))
    }
}
internal fun canonicalConfig(value: Any?): String = when (value) {
    is JSONObject -> value.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonicalConfig(value.get(it)) }
    is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonicalConfig(value.get(it)) }
    is String -> JSONObject.quote(value)
    null, JSONObject.NULL -> "null"
    else -> value.toString()
}
internal fun parseConfigField(original: Any?, text: String): Any? = when (original) {
    is Number -> text.toLongOrNull() ?: text.toDoubleOrNull()?.takeIf(Double::isFinite) ?: error("请输入有效数字")
    is JSONArray -> JSONArray(text)
    is JSONObject -> JSONObject(text)
    JSONObject.NULL -> if (text.isEmpty()) JSONObject.NULL else text
    else -> text
}
private fun configFields(nodes: JSONArray?): List<JSONObject> = nodes.rows().flatMap { node ->
    listOfNotNull(node.takeIf { it.optString("field").isNotBlank() }) +
        configFields(node.optJSONArray("children") ?: node.optJSONObject("componentProps")?.optJSONArray("children")) +
        node.optJSONArray("tabs").rows().flatMap { configFields(it.optJSONArray("children")) }
}

@Composable
internal fun SandboxManagement(api: PanelApi, busy: Boolean, run: PanelOperation, confirm: PanelOperation) {
    var rules by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var keyword by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("80000000") }
    var group by remember { mutableStateOf("10000000") }
    var groupMode by remember { mutableStateOf(true) }
    var at by remember { mutableStateOf(false) }
    var master by remember { mutableStateOf(false) }
    var admin by remember { mutableStateOf(false) }
    var owner by remember { mutableStateOf(false) }
    var segments by remember { mutableStateOf("[]") }
    var output by remember { mutableStateOf<JSONObject?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            SectionHeading("插件沙盒", "模拟消息 · 规则匹配 · 捕获回复与执行日志")
            run {
                Text("本机使用App内置框架桥接，无需安装面板插件；本机或远程框架需已启动。沙盒会执行插件代码，运行前请确认。", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text("模拟消息 / 指令") })
                Row {
                    FilterChip(groupMode, { groupMode = true }, { Text("群聊") }); Spacer(Modifier.width(8.dp))
                    FilterChip(!groupMode, { groupMode = false }, { Text("私聊") })
                }
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("模拟用户 QQ") }, singleLine = true)
                if (groupMode) OutlinedTextField(group, { group = it }, Modifier.fillMaxWidth(), label = { Text("模拟群号") }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(at, { at = !at }, { Text("@机器人") }); Spacer(Modifier.width(6.dp))
                    FilterChip(master, { master = !master }, { Text("主人") }); Spacer(Modifier.width(6.dp))
                    FilterChip(admin, { admin = !admin }, { Text("管理员") }); Spacer(Modifier.width(6.dp))
                    FilterChip(owner, { owner = !owner }, { Text("群主") })
                }
                OutlinedTextField(segments, { segments = it }, Modifier.fillMaxWidth(), label = { Text("附加消息段 JSON（可选图片等）") }, maxLines = 4)
                Row {
                    TextButton({ run("匹配指令规则") { output = api.call("/api/sandbox/match", JSONObject().put("text", message)) } }, enabled = !busy && message.isNotBlank()) { Text("仅匹配") }
                    Button({
                        val payload = JSONObject().put("chatType", if (groupMode) "group" else "private").put("userId", user).put("groupId", group)
                            .put("nickname", "沙盒用户").put("groupName", "沙盒群").put("message", message)
                            .put("atBot", at && groupMode).put("asMaster", master).put("isAdmin", admin).put("isOwner", owner)
                        confirm("在所选服务端运行插件沙盒？可能产生插件自身的文件或网络副作用。") {
                            payload.put("segments", JSONArray(segments))
                            output = api.call("/api/sandbox/run", payload)
                        }
                    }, enabled = !busy && message.isNotBlank()) { Text("运行模拟") }
                }
            }
        }
        Panel {
            SectionHeading("插件规则", "${rules.size} 个已加载插件")
            TextButton({ run("读取插件规则") { rules = api.call("/api/sandbox/rules").optJSONArray("plugins").rows() } }, enabled = !busy) { Text("读取 / 刷新规则") }
            OutlinedTextField(keyword, { keyword = it }, Modifier.fillMaxWidth(), label = { Text("搜索插件和规则") }, singleLine = true)
            rules.filter { it.toString().contains(keyword, true) }.forEach { rule ->
                Text(rule.optString("name"), style = MaterialTheme.typography.titleSmall)
                SelectionContainer { Text(rule.optJSONArray("rules")?.toString(2).orEmpty(), style = MaterialTheme.typography.bodySmall) }
            }
        }
        output?.let { result -> Panel {
            SectionHeading("模拟结果", result.optString("note"))
            result.optJSONArray("captured").rows().forEach { captured ->
                MarkdownContent(captured.optString("text").ifBlank { "```json\n${captured.toString(2)}\n```" }, {})
            }
            SelectionContainer { Text(LogRedactor.clean(result.toString(2)), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        } }
    }
}

@Composable
internal fun RemoteDatabaseTools(api: PanelApi, path: String, table: String, page: DatabasePage?, busy: Boolean,
    run: PanelOperation, confirm: PanelOperation) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf(false) }
    var rowId by remember(path, table) { mutableStateOf("") }
    var values by remember(path, table) { mutableStateOf("{}") }
    var output by remember { mutableStateOf("") }
    Panel {
        SectionHeading("远程数据工具", "结构检查 · 记录增删改 · CSV 导出 · 服务端高风险权限")
        Row {
            TextButton({ opened = true }, enabled = !busy) { Text("打开记录编辑器") }
            TextButton({ run("导出当前查询") {
                val data = page ?: error("请先浏览数据表")
                fun cell(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
                val csv = (listOf(data.columns) + data.rows).joinToString("\r\n") { row -> row.joinToString(",", transform = ::cell) }
                require(csv.length <= 250_000) { "当前结果过大，请缩小范围后导出" }
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_TEXT, csv), "导出 CSV"))
            } }, enabled = !busy && page != null) { Text("导出 CSV") }
        }
    }
    if (opened) ManagementDocument("远程数据库 · ${path.substringAfterLast('/')}", { opened = false }) {
        Text("表：${table.ifBlank { "请先选择数据表" }}。写权限由服务端高风险操作开关控制，App 不绕过服务端权限。", style = MaterialTheme.typography.bodySmall)
        Row {
            TextButton({ run("检查服务端写权限") { output = api.call("/api/high-risk/status").toString(2) } }, enabled = !busy) { Text("读取权限状态") }
            TextButton({ confirm("读取所选 SQLite 的结构与完整性？") {
                output = api.call("/api/db/sqlite/sql", JSONObject().put("path", path).put("sql", "PRAGMA quick_check")).toString(2)
            } }, enabled = !busy) { Text("完整性检查") }
        }
        OutlinedTextField(rowId, { rowId = it }, Modifier.fillMaxWidth(), label = { Text("rowid（修改、删除时必填）") }, singleLine = true)
        OutlinedTextField(values, { values = it }, Modifier.fillMaxWidth(), label = { Text("字段值 JSON") }, minLines = 4, maxLines = 8)
        Row {
            listOf("insert" to "插入", "update" to "修改", "delete" to "删除").forEach { (action, label) ->
                TextButton({
                    val raw = values; val id = rowId
                    confirm("$label $table 中${if (action == "insert") "新记录" else " rowid=$id 的记录"}？服务端不一定自动备份，请先确认已有备份。") {
                        val body = JSONObject().put("path", path).put("table", table)
                        if (action != "insert") body.put("rowid", id.toLongOrNull() ?: error("请输入整数 rowid"))
                        if (action != "delete") body.put("values", JSONObject(raw))
                        output = api.call("/api/db/sqlite/$action", body).toString(2)
                    }
                }, enabled = !busy && table.isNotBlank() && (action == "insert" || rowId.toLongOrNull() != null)) { Text(label) }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f)) { item { SelectionContainer { Text(output, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } } }
    }
}
