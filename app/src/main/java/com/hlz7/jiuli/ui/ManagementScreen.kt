package com.hlz7.jiuli.ui

import android.os.Debug
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.hlz7.jiuli.protocol.*
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

enum class ManagementTab(val title: String) {
    OVERVIEW("仪表盘"), PLUGINS("插件市场"), DATABASE("数据库"), VERSIONS("版本管理"), ACCOUNTS("账号管理")
}
private typealias Operation = (String, suspend () -> Unit) -> Unit

@Composable
fun ManagementScreen(runtime: RuntimeManager, protocols: ProtocolController, initialTab: ManagementTab = ManagementTab.PLUGINS, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val local = remember { LocalManagement(context) }
    val connections by protocols.state.collectAsStateWithLifecycle()
    var target by remember { mutableStateOf<ProtocolConfig?>(null) }
    var tab by remember { mutableStateOf(initialTab) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var confirmation by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }
    val api = remember(target) { target?.let(::PanelApi) }
    val scope = rememberCoroutineScope()
    val run: Operation = { label, action ->
        if (!busy) scope.launch {
            busy = true; error = null; result = "$label…"
            try { action(); result = "$label：完成" }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = LogRedactor.clean(failure.message ?: "$label 失败"); result = null }
            finally { busy = false }
        }
    }
    val confirm: Operation = { label, action -> confirmation = label to action }
    BackHandler { if (!busy) onDismiss() }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("管理工作台", style = MaterialTheme.typography.headlineSmall)
                        Text(target?.let { "远程 · ${it.selfId}" } ?: "本机 JiuLi", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { revision++ }, enabled = !busy) { Icon(Icons.Rounded.Refresh, "刷新工作台") }
                    IconButton(onClick = onDismiss, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭工作台") }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(target == null, { if (!busy) { target = null; error = null } }, { Text("本机") }, enabled = !busy) }
                    items(connections.configs.filter { it.kind == ProtocolKind.ICQQ_WEB }) { connection ->
                        FilterChip(target == connection, { if (!busy) { target = connection; error = null } },
                            { Text("icqq · ${connection.selfId}") }, enabled = !busy)
                    }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ManagementTab.entries.filter { it != ManagementTab.OVERVIEW }) { item ->
                        FilterChip(tab == item, { if (!busy) { tab = item; error = null; result = null } },
                            { Text(item.title) }, enabled = !busy)
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { ErrorNotice(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                result?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                key(target, tab) {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            when (tab) {
                                ManagementTab.OVERVIEW -> ManagementDashboard(runtime, api, revision, run)
                                ManagementTab.PLUGINS -> PluginManagement(local, api, revision, busy, run, confirm)
                                ManagementTab.DATABASE -> DatabaseManagement(local, api, revision, busy, run, confirm)
                                ManagementTab.VERSIONS -> VersionManagement(local, api, revision, busy, run, confirm)
                                ManagementTab.ACCOUNTS -> AccountManagement(target, api, protocols, revision, busy, run, confirm)
                            }
                        }
                    }
                }
            }
        }
    }
    confirmation?.let { (title, action) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("确认操作") },
            text = { Text(title) }, confirmButton = { TextButton(onClick = {
                confirmation = null; run(title) { action(); revision++ }
            }) { Text("确认执行") } }, dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } })
    }
}

@Composable
private fun ManagementDashboard(runtime: RuntimeManager, api: PanelApi?, revision: Int, run: Operation) {
    val context = LocalContext.current
    val state by runtime.state.collectAsStateWithLifecycle()
    var remote by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(revision) { if (api != null) run("读取系统状态") { remote = api.call("/api/system-info") } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (api == null) {
            Panel {
                SectionHeading("本机运行", state.phase)
                Metric("框架", if (state.running) "运行中" else if (state.installed) "已安装 · 停止" else "未安装")
                Metric("应用内存", formatBytes(Debug.getPss() * 1024))
                Metric("可用存储", formatBytes(context.filesDir.usableSpace))
                Metric("框架堆上限", "${state.heapMb} MiB")
                Metric("共享工作区", state.workspaceStatus)
            }
            Panel {
                Text("独立管理", style = MaterialTheme.typography.titleMedium)
                Text("插件、数据库和版本操作在停止框架及交互终端后进行。远程工作台使用已保存的 icqq-web 连接，权限由服务端控制。")
            }
        } else remote?.let { info ->
            val cpu = info.optJSONObject("cpu") ?: JSONObject()
            val memory = info.optJSONObject("memory") ?: JSONObject()
            val system = info.optJSONObject("system") ?: JSONObject()
            Panel {
                SectionHeading("服务端系统", system.optString("hostname"))
                Metric("CPU", cpu.optString("model"))
                Metric("CPU 使用", "${cpu.opt("usagePercent") ?: "—"}% · ${cpu.opt("cores") ?: "—"} 核")
                Metric("内存", "${formatBytes(memory.optLong("used"))} / ${formatBytes(memory.optLong("total"))}")
                Metric("进程内存", formatBytes(memory.optLong("process")))
                Metric("运行时间", formatUptime(info.optLong("uptime") * 1000))
                Metric("机器人 / 插件", "${info.optInt("botCount")} / ${info.optInt("pluginCount")}")
                Metric("环境", "${system.optString("platform")} · ${system.optString("arch")} · Node ${system.optString("nodeVersion")}")
            }
        }
    }
}

@Composable
private fun PluginManagement(local: LocalManagement, api: PanelApi?, revision: Int, busy: Boolean, run: Operation, confirm: Operation) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("market", android.content.Context.MODE_PRIVATE) }
    var source by remember { mutableStateOf(if (api == null) prefs.getString("source", PluginCatalog.DEFAULT_SOURCE).orEmpty() else "") }
    var keyword by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf<List<ManagedPlugin>>(emptyList()) }
    var catalog by remember { mutableStateOf<List<CatalogPlugin>>(emptyList()) }
    var tasks by remember { mutableStateOf<JSONArray?>(null) }
    var readme by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf("") }
    LaunchedEffect(revision) {
        run("读取已安装插件") {
            if (api == null) installed = local.plugins()
            else {
                val response = api.call("/api/plugins-market/local")
                installed = response.optJSONArray("plugins").objects().map { ManagedPlugin(it.optString("name"), it.optBoolean("isGit")) } +
                    response.optJSONArray("trash").objects().map { ManagedPlugin(it.optString("name"), false, true, it.optString("dir")) }
                tasks = api.call("/api/plugins-market/tasks").optJSONArray("tasks")
            }
        }
    }
    // Server installs are asynchronous. Only query progress; never resubmit the mutation.
    LaunchedEffect(tasks.objects().any { it.optString("status") in setOf("pending", "running", "queued") }) {
        while (api != null && tasks.objects().any { it.optString("status") in setOf("pending", "running", "queued") }) {
            delay(2500)
            try { tasks = api.call("/api/plugins-market/tasks").optJSONArray("tasks") }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { info = failure.message ?: "任务查询失败"; break }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            SectionHeading("发现插件", "安装前请核对兼容性与仓库说明")
            OutlinedTextField(source, { source = it }, label = { Text(if (api == null) "Markdown 索引源" else "添加服务端索引仓库（可选）") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            if (api != null && source.isNotBlank()) TextButton(onClick = { val selected = source
                confirm("向服务端添加插件索引源 $selected？") {
                    api.call("/api/plugins-market/sources", JSONObject().put("name", "App 自定义源").put("url", selected))
                    api.call("/api/plugins-market/refresh", JSONObject())
                }
            }, enabled = !busy) { Text("添加并刷新索引") }
            OutlinedTextField(keyword, { keyword = it }, label = { Text("搜索名称或功能") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { run("搜索插件") {
                if (api == null) {
                    catalog = PluginCatalog.search(source, keyword)
                    prefs.edit().putString("source", source).apply()
                } else catalog = api.call("/api/plugins-market/search?kw=${enc(keyword)}").optJSONArray("plugins").objects()
                    .map { CatalogPlugin(it.optString("name"), it.optString("url"), it.optString("desc")) }
                info = "找到 ${catalog.size} 个插件"
            } }, enabled = !busy) { Text("搜索市场") }
            if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall)
        }
        catalog.forEach { plugin ->
            Panel {
                Text(plugin.name, style = MaterialTheme.typography.titleMedium)
                Text(plugin.description, style = MaterialTheme.typography.bodySmall)
                Text(plugin.url, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        url = plugin.url
                        name = plugin.url.trimEnd('/').substringAfterLast('/').removeSuffix(".git")
                    }) { Text("选择安装") }
                    if (api != null) TextButton(onClick = { run("读取插件说明") {
                        val result = api.call("/api/plugins-market/readme?name=${enc(plugin.name)}&url=${enc(plugin.url)}")
                        readme = result.optString("markdown").ifBlank { result.optString("content") }.ifBlank { result.optString("readme") }.ifBlank { "仓库未提供可读说明" }
                    } }, enabled = !busy) { Text("说明") }
                }
            }
        }
        Panel {
            SectionHeading("从仓库安装", if (api == null) "安装到本机 plugins；运行时会执行插件代码" else "交给服务端插件管理器")
            OutlinedTextField(url, { url = it }, label = { Text("HTTPS Git 仓库地址") }, modifier = Modifier.fillMaxWidth())
            if (api == null) OutlinedTextField(name, { name = it }, label = { Text("插件目录名") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { val selectedUrl = url; val selectedName = name
                confirm("安装插件：$selectedUrl${if (api == null) "\n目录：$selectedName\n安装后可在终端按插件文档补依赖。" else ""}") {
                    if (api == null) info = local.installPlugin(selectedUrl, selectedName)
                    else { api.call("/api/plugins-market/install", JSONObject().put("url", selectedUrl)); tasks = api.call("/api/plugins-market/tasks").optJSONArray("tasks") }
                }
            }, enabled = !busy && url.isNotBlank() && (api != null || name.isNotBlank())) { Text("安装所选仓库") }
        }
        tasks.objects().takeLast(10).forEach { task -> Panel {
            Text(task.optString("title"), style = MaterialTheme.typography.titleSmall)
            Text("${task.optString("status")} · ${task.optString("step")} · ${task.optInt("percent")}%")
            task.optString("error").takeIf(String::isNotBlank)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }
        SectionHeading("已安装与回收站", "${installed.count { !it.recycled }} 个已安装")
        installed.forEach { plugin -> Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(plugin.name, style = MaterialTheme.typography.titleSmall)
                    Text(if (plugin.recycled) "回收站 · 可还原" else if (plugin.git) "Git 插件" else "普通目录", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { confirm("${if (plugin.recycled) "恢复" else "卸载到回收站"}插件 ${plugin.name}？") {
                    if (api == null) local.recycle(plugin.name, plugin.recycled)
                    else if (plugin.recycled) api.call("/api/plugins-market/restore", JSONObject().put("dir", plugin.storageId))
                    else api.call("/api/plugins-market/uninstall", JSONObject().put("name", plugin.name))
                } }, enabled = !busy) { Text(if (plugin.recycled) "恢复" else "卸载") }
            }
        } }
        if (installed.isEmpty()) Text("暂无已安装插件。安装环境后可管理本机插件。")
    }
    readme?.let { TextDocumentDialog("插件说明", it) { readme = null } }
}

@Composable
private fun DatabaseManagement(local: LocalManagement, api: PanelApi?, revision: Int, busy: Boolean, run: Operation, confirm: Operation) {
    var files by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var path by remember { mutableStateOf("") }
    var tables by remember { mutableStateOf<List<String>>(emptyList()) }
    var table by remember { mutableStateOf("") }
    var offset by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<DatabasePage?>(null) }
    var sql by remember { mutableStateOf("SELECT name FROM sqlite_master WHERE type='table'") }
    var output by remember { mutableStateOf("") }
    var redis by remember { mutableStateOf(false) }
    LaunchedEffect(revision) { run("读取数据库列表") {
        files = if (api == null) local.databaseFiles().map { it to it }
        else api.call("/api/db/sqlite/files").optJSONArray("files").objects().map { it.optString("name") to it.optString("path") }
    } }
    suspend fun browse(selected: String, start: Int) {
        page = if (api == null) local.browse(path, selected, start) else {
            api.call("/api/db/sqlite/browse?path=${enc(path)}&table=${enc(selected)}&limit=50&offset=$start").databasePage()
        }
        table = selected; offset = start
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (api != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!redis, { redis = false }, { Text("SQLite") })
            FilterChip(redis, { redis = true }, { Text("Redis") })
        }
        if (redis && api != null) RedisManagement(api, busy, run, confirm)
        else {
            Panel {
                SectionHeading("SQLite 数据库", if (api == null) "本机写入前会保存数据库备份" else "写入由服务端权限控制")
                if (files.isEmpty()) Text("未发现 .db / .sqlite / .sqlite3 文件")
                files.forEach { (name, value) ->
                    TextButton(onClick = { run("读取数据表") {
                        path = value; page = null; table = ""; offset = 0
                        tables = if (api == null) local.tables(value) else api.call("/api/db/sqlite/tables?path=${enc(value)}")
                            .optJSONArray("tables").objects().map { it.optString("name") }
                    } }, enabled = !busy) { Text(name) }
                }
                if (path.isNotBlank()) Text(path, style = MaterialTheme.typography.labelSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tables) { item -> FilterChip(table == item, { run("浏览数据表") { browse(item, 0) } }, { Text(item) }, enabled = !busy) }
                }
            }
            page?.let { data ->
                Panel {
                    Text("$table · ${data.total} 行 · 从第 ${offset + 1} 行起")
                    DatabaseGrid(data)
                    Row {
                        TextButton(onClick = { run("上一页") { browse(table, (offset - 50).coerceAtLeast(0)) } },
                            enabled = !busy && offset > 0 && table.isNotBlank()) { Text("上一页") }
                        TextButton(onClick = { run("下一页") { browse(table, offset + 50) } },
                            enabled = !busy && data.rows.size == 50 && table.isNotBlank() && offset + 50 < data.total) { Text("下一页") }
                    }
                }
            }
            if (path.isNotBlank()) Panel {
                SectionHeading("SQL 编辑", "查询最多展示 200 行；修改、插入、删除需确认")
                OutlinedTextField(sql, { sql = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), label = { Text("SQL") })
                if (api == null) TextButton(onClick = { run("只读查询") { page = local.readDatabase(path, sql); table = ""; offset = 0 } },
                    enabled = !busy) { Text("只读查询") }
                Button(onClick = { val selectedPath = path; val statement = sql
                    confirm("在 $selectedPath 执行以下 SQL？\n\n${statement.take(1200)}") {
                        if (api == null) output = local.writeDatabase(selectedPath, statement)
                        else {
                            val result = api.call("/api/db/sqlite/sql", JSONObject().put("path", selectedPath).put("sql", statement))
                            if (result.has("rows")) { page = result.databasePage(); table = "" }
                            output = "已执行 · 影响 ${result.optInt("changes")} 行"
                        }
                    }
                }, enabled = !busy && sql.isNotBlank()) { Text(if (api == null) "备份并执行写入" else "执行 SQL") }
                if (output.isNotBlank()) Text(output)
            }
        }
    }
}

@Composable
private fun RedisManagement(api: PanelApi, busy: Boolean, run: Operation, confirm: Operation) {
    var pattern by remember { mutableStateOf("*") }
    var cursor by remember { mutableStateOf("0") }
    var keys by remember { mutableStateOf<List<String>>(emptyList()) }
    var key by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("string") }
    var value by remember { mutableStateOf("") }
    var ttl by remember { mutableStateOf("-1") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            OutlinedTextField(pattern, { pattern = it; cursor = "0" }, label = { Text("键匹配模式") }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { run("扫描 Redis") {
                val result = api.call("/api/db/redis/scan?pattern=${enc(pattern)}&cursor=${enc(cursor)}&count=100")
                keys = result.optJSONArray("keys").strings(); cursor = result.optString("cursor", "0")
            } }, enabled = !busy) { Text(if (cursor == "0") "扫描" else "继续扫描 · $cursor") }
            keys.forEach { name -> TextButton(onClick = { run("读取 Redis 值") {
                val result = api.call("/api/db/redis/get?key=${enc(name)}")
                key = name; type = result.optString("type"); ttl = result.optString("ttl", "-1")
                value = result.opt("value")?.toString().orEmpty()
            } }, enabled = !busy) { Text(name) } }
        }
        Panel {
            OutlinedTextField(key, { key = it }, label = { Text("键") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(type, { type = it }, label = { Text("类型：string/hash/list/set/zset") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value, { value = it }, label = { Text("值（复合类型填 JSON）") }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
            OutlinedTextField(ttl, { ttl = it }, label = { Text("TTL 秒；-1 为永久") }, modifier = Modifier.fillMaxWidth())
            Row {
                TextButton(onClick = { val k = key; val t = type; val v = value; val expires = ttl
                    confirm("覆盖 Redis 键 $k？") {
                        require(expires.toLongOrNull() != null) { "TTL 必须为整数" }
                        api.call("/api/db/redis/set", JSONObject().put("key", k).put("type", t).put("value", v).put("ttl", expires.toLong()))
                    }
                }, enabled = !busy && key.isNotBlank()) { Text("保存值") }
                TextButton(onClick = { val k = key; confirm("删除 Redis 键 $k？") {
                    api.call("/api/db/redis/del", JSONObject().put("key", k)); value = ""
                } }, enabled = !busy && key.isNotBlank()) { Text("删除键") }
            }
        }
    }
}

@Composable
private fun VersionManagement(local: LocalManagement, api: PanelApi?, revision: Int, busy: Boolean, run: Operation, confirm: Operation) {
    var repos by remember { mutableStateOf<List<VersionEntry>>(emptyList()) }
    var detail by remember { mutableStateOf<String?>(null) }
    var checkout by remember { mutableStateOf<VersionEntry?>(null) }
    var ref by remember { mutableStateOf("") }
    LaunchedEffect(revision) { run("读取版本") {
        repos = if (api == null) local.versions() else api.call("/api/git/repos").optJSONArray("repos").objects().map {
            VersionEntry(it.optString("id"), it.optString("name"), it.optString("branch"),
                "领先 ${it.optInt("ahead")} · 落后 ${it.optInt("behind")}", it.optBoolean("dirty"))
        }
    } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (api == null) "框架跟随 release 分支。普通更新保留跟踪文件修改并在冲突时停止；更新前提交会保存为回退点。"
            else "通过 icqq-web 管理服务端框架及插件版本。更新采用非强制模式。")
        repos.forEach { repo -> Panel {
            SectionHeading(repo.name, "${repo.branch} · ${repo.revision}")
            if (repo.dirty) Text("有跟踪文件修改，更新前请先处理", color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { confirm("更新 ${repo.name}？") {
                    if (api == null) detail = local.changeVersion(repo.id, false)
                    else detail = api.call("/api/git/batch-update", JSONObject().put("ids", JSONArray().put(repo.id)).put("force", false)).toString(2)
                } }, enabled = !busy) { Text("检查并更新") }
                if (api == null) TextButton(onClick = { confirm("将 ${repo.name} 回退到上次更新前提交？") {
                    detail = local.changeVersion(repo.id, true)
                } }, enabled = !busy) { Text("回退检查点") }
                else {
                    TextButton(onClick = { run("读取提交记录") { detail = api.call("/api/git/logs?id=${enc(repo.id)}").toString(2) } }, enabled = !busy) { Text("提交记录") }
                    TextButton(onClick = { checkout = repo; ref = "" }, enabled = !busy) { Text("切换版本") }
                }
            }
        } }
        if (repos.isEmpty()) Text("暂无可管理的 Git 仓库。")
    }
    detail?.let { TextDocumentDialog("版本操作结果", it) { detail = null } }
    checkout?.let { repo -> AlertDialog(onDismissRequest = { checkout = null }, title = { Text("切换 ${repo.name}") },
        text = { OutlinedTextField(ref, { ref = it }, label = { Text("提交 / 分支 / 标签") }) },
        confirmButton = { TextButton(onClick = { val selected = ref; checkout = null
            confirm("把 ${repo.name} 切换到 $selected？") { detail = api!!.call("/api/git/checkout", JSONObject().put("id", repo.id).put("ref", selected)).toString(2) }
        }, enabled = ref.isNotBlank()) { Text("继续") } }, dismissButton = { TextButton(onClick = { checkout = null }) { Text("取消") } }) }
}

@Composable
private fun AccountManagement(config: ProtocolConfig?, api: PanelApi?, controller: ProtocolController, revision: Int,
                              busy: Boolean, run: Operation, confirm: Operation) {
    val protocolState by controller.state.collectAsStateWithLifecycle()
    var accounts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var login by remember { mutableStateOf("") }
    var uin by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var events by remember { mutableStateOf<JSONObject?>(null) }
    var poll by remember { mutableStateOf(false) }
    var eventError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revision) { if (api != null) run("读取账号") { accounts = api.call("/api/accounts").optJSONArray("accounts").objects() } }
    LaunchedEffect(poll, uin) {
        if (api != null && poll && uin.isNotBlank()) {
            while (poll) {
                try {
                    events = api.call("/api/accounts/events?uin=${enc(uin)}")
                    if (events?.optBoolean("done") == true) poll = false
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { eventError = failure.message; poll = false }
                if (poll) delay(2000)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (api == null) {
            Text("协议连接保存在消息页。这里可以查看各 QQ 的连接状态；icqq 登录、验证码与退出操作可在上方选择对应管理连接。")
            protocolState.configs.forEachIndexed { index, connection -> Panel {
                SectionHeading(connection.selfId, connection.kind.label)
                Text(if (protocolState.activeIndex == index) protocolState.status else "未选中")
                Row {
                    TextButton(onClick = { run("连接账号") { controller.connect(index) } }, enabled = !busy) { Text("连接") }
                    TextButton(onClick = { run("读取离线记录") { controller.loadOffline(index) } }, enabled = !busy) { Text("离线记录") }
                    if (protocolState.activeIndex == index) TextButton(onClick = { run("断开 App 连接") { controller.disconnect() } }, enabled = !busy) { Text("断开") }
                }
            } }
        } else {
            accounts.forEach { account ->
                val number = account.optString("uin")
                Panel {
                    SectionHeading(account.optString("nickname").ifBlank { number }, "$number · ${if (account.optBoolean("online")) "在线" else "离线"}")
                    Metric("群 / 好友", "${account.optInt("groupCount")} / ${account.optInt("friendCount")}")
                    Row {
                        TextButton(onClick = { run("重新登录") {
                            api.call("/api/accounts/connect", JSONObject().put("uin", number)); uin = number; poll = true; eventError = null
                        } }, enabled = !busy) { Text("登录") }
                        TextButton(onClick = { confirm("退出账号 $number？机器人将离线。") {
                            api.call("/api/accounts/disconnect", JSONObject().put("uin", number))
                        } }, enabled = !busy) { Text("退出") }
                        TextButton(onClick = { confirm("移除服务端账号 $number？") {
                            api.call("/api/accounts/remove", JSONObject().put("uin", number))
                        } }, enabled = !busy) { Text("移除") }
                    }
                }
            }
            Panel {
                SectionHeading("添加 icqq 账号", "登录信息仅保留在本次页面内存，不保存到偏好设置")
                OutlinedTextField(login, { login = it }, label = { Text("QQ:密码:平台:版本[:签名地址]") },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(onClick = { val token = login
                    run("提交账号登录") {
                        try {
                            api.call("/api/accounts/connect", JSONObject().put("token", token))
                            uin = token.substringBefore(':'); poll = true; events = null; eventError = null
                        } catch (failure: Exception) {
                            throw IllegalStateException((failure.message ?: "登录失败").replace(token, "[登录信息已隐藏]"))
                        } finally { login = "" }
                    }
                }, enabled = !busy && login.isNotBlank()) { Text("开始登录") }
            }
            if (uin.isNotBlank()) Panel {
                Text("登录进度 · $uin", style = MaterialTheme.typography.titleMedium)
                events?.optJSONArray("messages").objects().takeLast(30).forEach { message ->
                    if (message.optString("type") == "image") {
                        val bytes = remember(message.optString("data")) { runCatching {
                            val raw = message.optString("data")
                            require(raw.length < 3 * 1024 * 1024)
                            Base64.decode(raw.substringAfter("base64,", raw), Base64.DEFAULT)
                        }.getOrNull() }
                        if (bytes != null) AsyncImage(bytes, "登录二维码", Modifier.fillMaxWidth().height(230.dp))
                    } else Text(LogRedactor.clean(message.optString("text")), style = MaterialTheme.typography.bodySmall)
                }
                events?.optString("error")?.takeIf(String::isNotBlank)?.let { Text(LogRedactor.clean(it), color = MaterialTheme.colorScheme.error) }
                eventError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(code, { code = it }, label = { Text("验证码 / 滑块结果") }, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { val answer = code; run("提交验证") {
                        api.call("/api/accounts/verify", JSONObject().put("uin", uin).put("code", answer)); code = ""; poll = true
                    } }, enabled = !busy && code.isNotBlank()) { Text("提交验证") }
                    TextButton(onClick = { poll = !poll }) { Text(if (poll) "暂停刷新" else "继续刷新") }
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.widthIn(min = 86.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DatabaseGrid(page: DatabasePage) {
    SelectionContainer {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            Row {
                page.columns.forEach { Text(it, Modifier.width(160.dp).padding(8.dp), style = MaterialTheme.typography.labelLarge) }
            }
            page.rows.forEach { row ->
                HorizontalDivider()
                Row { row.forEach { Text(it, Modifier.width(160.dp).padding(8.dp), maxLines = 5, style = MaterialTheme.typography.bodySmall) } }
            }
        }
    }
}

@Composable
private fun TextDocumentDialog(title: String, text: String, dismiss: () -> Unit) {
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(dismiss) { Icon(Icons.Rounded.Close, "关闭内容") }
                }
                LazyColumn { item { SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall) } } }
            }
        }
    }
}

private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList()
    else (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray?.strings(): List<String> = if (this == null) emptyList()
    else (0 until length()).map { optString(it) }
private fun JSONObject.databasePage(): DatabasePage {
    val rows = optJSONArray("rows").objects()
    val cols = optJSONArray("columns")
    val columns = if (cols != null) (0 until cols.length()).map {
        cols.optJSONObject(it)?.optString("name") ?: cols.optString(it)
    } else rows.firstOrNull()?.keys()?.asSequence()?.toList().orEmpty()
    return DatabasePage(columns, rows.map { row -> columns.map { row.opt(it)?.toString() ?: "NULL" } }, optLong("total", rows.size.toLong()))
}
