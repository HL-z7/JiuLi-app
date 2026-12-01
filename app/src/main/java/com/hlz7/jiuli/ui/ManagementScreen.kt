package com.hlz7.jiuli.ui

import android.os.Debug
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ManagementTab(val title: String) {
    OVERVIEW("仪表盘"), PLUGINS("插件市场"), CONFIG("插件配置"), SANDBOX("插件沙盒"),
    DATABASE("数据库"), VERSIONS("版本管理"), ACCOUNTS("账号管理")
}
private typealias Operation = (String, suspend () -> Unit) -> Unit

@Composable
fun ManagementScreen(runtime: RuntimeManager, protocols: ProtocolController, initialTab: ManagementTab = ManagementTab.PLUGINS,
    onAssistant: (() -> Unit)? = null, onDismiss: () -> Unit) {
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
    var installedCount by remember { mutableStateOf("—") }
    var recycledCount by remember { mutableStateOf("—") }
    var databaseCount by remember { mutableStateOf("—") }
    LaunchedEffect(revision, target) {
        if (target == null) try {
            val plugins = local.plugins()
            installedCount = plugins.count { !it.recycled }.toString()
            recycledCount = plugins.count { it.recycled }.toString()
            databaseCount = local.databaseFiles().size.toString()
        } catch (_: Exception) { installedCount = "—"; databaseCount = "—"; recycledCount = "—" }
    }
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
    CompositionLocalProvider(LocalManagementFeedback provides ManagementFeedback(busy, error, result)) {
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars()
        Surface(Modifier.fillMaxSize().then(entranceMotion("management", panel = true)), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = .5f), MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.surfaceContainerLow))).windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("管理工作台", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    if (onAssistant != null) IconButton(onClick = onAssistant, enabled = !busy) { Icon(Icons.Rounded.AutoAwesome, "用 AI 诊断当前问题") }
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
                        val active = tab == item
                        Surface(onClick = { if (!busy) { tab = item; error = null; result = null } },
                            shape = RoundedCornerShape(18.dp), enabled = !busy,
                            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = .65f),
                            border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary.copy(alpha = .6f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(when (item) {
                                    ManagementTab.PLUGINS -> Icons.Rounded.Extension
                                    ManagementTab.DATABASE -> Icons.Rounded.Storage
                                    ManagementTab.VERSIONS -> Icons.Rounded.History
                                    ManagementTab.CONFIG -> Icons.Rounded.Tune
                                    ManagementTab.SANDBOX -> Icons.Rounded.Science
                                    else -> Icons.Rounded.ManageAccounts
                                }, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(item.title, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                Text(when (tab) {
                    ManagementTab.PLUGINS -> "发现扩展 · 管理文档与历史版本 · 回收站恢复"
                    ManagementTab.DATABASE -> "浏览表与记录 · SQL 工作区 · 备份与还原"
                    ManagementTab.VERSIONS -> "检查本地修改 · 比较提交 · 回退到可靠版本"
                    ManagementTab.ACCOUNTS -> "协议连接 · 登录状态 · 账号资料与管理"
                    ManagementTab.CONFIG -> "插件配置 · 框架配置 · 版本检查与保存"
                    ManagementTab.SANDBOX -> "框架插件沙盒 · 规则匹配 · 捕获回复"
                    else -> "查看运行状态"
                }, Modifier.padding(horizontal = 18.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { ErrorNotice(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                result?.takeIf { busy }?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                key(target, tab) {
                    if (tab == ManagementTab.PLUGINS) Box(Modifier.weight(1f).fillMaxWidth().then(entranceMotion(tab)).padding(horizontal = 16.dp)) {
                        PluginManagement(local, api, revision, busy, run, confirm)
                    } else LazyColumn(Modifier.weight(1f).then(entranceMotion(tab)), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            when (tab) {
                                ManagementTab.OVERVIEW -> ManagementDashboard(runtime, api, revision, run)
                                ManagementTab.DATABASE -> DatabaseManagement(local, api, revision, busy, run, confirm)
                                ManagementTab.VERSIONS -> VersionManagement(local, api, revision, busy, run, confirm)
                                ManagementTab.ACCOUNTS -> AccountManagement(target, api, protocols, revision, busy, run, confirm)
                                ManagementTab.CONFIG -> ConfigurationManagement(local, api, revision, busy, run, confirm)
                                ManagementTab.SANDBOX -> SandboxManagement(api ?: remember { PanelApi.local(context) }, busy, run, confirm)
                                ManagementTab.PLUGINS -> Unit
                            }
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
                confirmation = null; run(title) { try { action() } finally { revision++ } }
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
    var section by remember { mutableIntStateOf(0) }
    var installRef by remember { mutableStateOf("") }
    var replaceExisting by remember { mutableStateOf(false) }
    var gitUsername by remember { mutableStateOf("") }
    var gitToken by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(if (api == null) prefs.getString("source", PluginCatalog.DEFAULT_SOURCE).orEmpty() else "") }
    var keyword by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf<List<ManagedPlugin>>(emptyList()) }
    var catalog by remember { mutableStateOf<List<CatalogPlugin>>(emptyList()) }
    var tasks by remember { mutableStateOf<JSONArray?>(null) }
    var readme by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf("") }
    var installDialog by remember { mutableStateOf<String?>(null) }
    var sourceOptions by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogRefresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(section, catalogRefresh, revision) {
        if (section == 1) {
            catalogLoading = true
            catalogError = null
            try {
                catalog = if (api == null) PluginCatalog.search(context, source, "") else api.call("/api/plugins-market/search?kw=").optJSONArray("plugins").objects()
                    .map { CatalogPlugin(it.optString("name"), it.optString("url"), it.optString("desc")) }
                if (api == null) prefs.edit().putString("source", source).apply()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { catalogError = LogRedactor.clean(failure.message ?: "插件库读取失败") }
            finally { catalogLoading = false }
        }
    }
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
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("已安装", "插件市场", "回收站").forEachIndexed { index, label ->
                FilterChip(section == index, { section = index }, { Text(label) })
            }
        }
        if (section != 1) PluginLibrary(local, api, installed, section == 2, busy, run, confirm, Modifier.weight(1f))
        if (section == 1) LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
        Panel {
            Row { Text("插件库 · ${catalog.size} 项", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton({ sourceOptions = !sourceOptions }) { Text("源设置") } }
            if (sourceOptions) OutlinedTextField(source, { source = it }, label = { Text(if (api == null) "Markdown 索引源" else "添加服务端索引仓库（可选）") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            if (api != null && source.isNotBlank()) TextButton(onClick = { val selected = source
                confirm("向服务端添加插件索引源 $selected？") {
                    api.call("/api/plugins-market/sources", JSONObject().put("name", "App 自定义源").put("url", selected))
                    api.call("/api/plugins-market/refresh", JSONObject())
                    catalogRefresh++
                }
            }, enabled = !busy) { Text("添加并刷新索引") }
            OutlinedTextField(keyword, { keyword = it }, label = { Text("搜索名称或功能") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            TextButton({ catalogRefresh++ }, enabled = !catalogLoading) { Text("刷新市场") }
            if (catalogLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            catalogError?.let { ErrorNotice(it) }
            if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall)
        }
        }
        items(catalog.filter { "${it.name} ${it.description}".contains(keyword, true) }.distinctBy { it.url }, key = { it.url }) { plugin ->
            Panel {
                TextButton({ run("读取插件说明") {
                    readme = if (api == null) PluginCatalog.readme(context, plugin.url) else api.call("/api/plugins-market/readme?name=${enc(plugin.name)}&url=${enc(plugin.url)}").let { it.optString("markdown").ifBlank { it.optString("content") }.ifBlank { it.optString("readme") } }
                } }, enabled = !busy) { Text(plugin.name, style = MaterialTheme.typography.titleMedium) }
                Text(plugin.description, style = MaterialTheme.typography.bodySmall)
                Text(plugin.url, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        url = plugin.url
                        name = plugin.url.trimEnd('/').substringAfterLast('/').removeSuffix(".git")
                        installDialog = plugin.url
                    }) { Text("选择安装") }
                    TextButton(onClick = { run("读取插件说明") {
                        readme = if (api == null) PluginCatalog.readme(context, plugin.url) else api.call("/api/plugins-market/readme?name=${enc(plugin.name)}&url=${enc(plugin.url)}").let { it.optString("markdown").ifBlank { it.optString("content") }.ifBlank { it.optString("readme") } }
                    } }, enabled = !busy) { Text("说明") }
                }
            }
        }
        item { Panel {
            SectionHeading("从仓库安装", if (api == null) "安装到本机 plugins；运行时会执行插件代码" else "交给服务端插件管理器")
            OutlinedTextField(url, { value ->
                val address = value.toHttpUrlOrNull()
                if (address != null && (address.username.isNotEmpty() || address.password.isNotEmpty())) {
                    if (api == null) { gitUsername = address.username; gitToken = address.password }
                    else info = "已从地址移除凭据；远程安装请在服务端配置 Git 认证。"
                    url = address.newBuilder().username("").password("").build().toString()
                } else url = value
            }, label = { Text("HTTPS Git 仓库地址") }, modifier = Modifier.fillMaxWidth())
            if (api == null) OutlinedTextField(name, { name = it }, label = { Text("插件目录名") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            if (api == null) {
                OutlinedTextField(gitUsername, { gitUsername = it }, label = { Text("Git 用户名（私有仓库选填）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(gitToken, { gitToken = it }, label = { Text("Git 访问密钥 / 密码（仅本次安装使用）") },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text("仓库地址请去掉用户名和密钥；凭据通过私有输入管道发送，不保存到设置。", style = MaterialTheme.typography.bodySmall)
            }
            if (api == null) OutlinedTextField(installRef, { installRef = it }, label = { Text("指定历史版本（可选：标签 / 分支 / 提交）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            if (api == null) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(replaceExisting, { replaceExisting = it })
                Text("保留旧目录到回收站并重新安装；保留 config / data", style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { val selectedUrl = url; val selectedName = name; val selectedRef = installRef; val replacing = replaceExisting
                confirm("安装插件：$selectedUrl${if (api == null) "\n目录：$selectedName\n${if (replacing) "若目录已存在，将在下载成功后移入回收站，保留配置与数据。\n" else ""}安装后可在终端按插件文档补依赖。" else ""}") {
                    if (api == null) {
                        val credentials = if (gitToken.isBlank()) null else PluginGitCredentials(gitUsername, gitToken)
                        try { info = local.installPlugin(selectedUrl, selectedName, selectedRef, replacing, credentials) }
                        finally { gitToken = "" }
                    }
                    else { api.call("/api/plugins-market/install", JSONObject().put("url", selectedUrl)); tasks = api.call("/api/plugins-market/tasks").optJSONArray("tasks") }
                }
            }, enabled = !busy && url.isNotBlank() && (api != null || name.isNotBlank())) { Text("安装所选仓库") }
        } }
        items(tasks.objects().takeLast(10)) { task -> Panel {
            Text(task.optString("title"), style = MaterialTheme.typography.titleSmall)
            Text("${task.optString("status")} · ${task.optString("step")} · ${task.optInt("percent")}%")
            task.optString("error").takeIf(String::isNotBlank)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }
        }
    }
    readme?.let { content -> ManagementDocument("插件说明", { readme = null }) { MarkdownDocument(content) } }
    installDialog?.let { selected -> PluginInstallDialog(selected, api == null, busy, { installDialog = null }) { address, folder, ref, replace, credentials, proxy ->
        installDialog = null
        confirm("安装插件 $folder？\n$address\n${if (api == null) "本机安装需要先安装运行环境，并停止框架和终端；安装不需要启动框架。" else "由服务端安装并显示任务进度。"}") {
            if (api == null) info = local.installPlugin(address, folder, ref, replace, credentials, proxy)
            else {
                api.call("/api/plugins-market/install", JSONObject().put("url", address).put("ref", ref))
                tasks = api.call("/api/plugins-market/tasks").optJSONArray("tasks")
            }
        }
    } }
}

@Composable
private fun DatabaseManagement(local: LocalManagement, api: PanelApi?, revision: Int, busy: Boolean, run: Operation, confirm: Operation) {
    val dbContext = LocalContext.current
    val localRedis = remember { PanelApi.local(dbContext) }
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!redis, { redis = false }, { Text("SQLite") })
            FilterChip(redis, { redis = true }, { Text("Redis") })
        }
        if (redis) RedisManagement(api ?: localRedis, busy, run, confirm)
        else {
            Panel {
                SectionHeading("SQLite 数据库", if (api == null) "本机写入前会保存数据库备份" else "写入由服务端权限控制")
                if (files.isEmpty()) Text("未发现 .db / .sqlite / .sqlite3 文件")
                FileTreePicker(files, path, busy) { value ->
                    run("读取数据表") {
                        path = value; page = null; table = ""; offset = 0
                        tables = if (api == null) local.tables(value) else api.call("/api/db/sqlite/tables?path=${enc(value)}")
                            .optJSONArray("tables").objects().map { it.optString("name") }
                    }
                }
                if (path.isNotBlank()) Text(path, style = MaterialTheme.typography.labelSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tables) { item -> FilterChip(table == item, { run("浏览数据表") { browse(item, 0) } }, { Text(item) }, enabled = !busy) }
                }
            }
            if (api == null && path.isNotBlank()) DatabaseTools(local, path, table, page, busy, run, confirm) { page = it }
            if (api != null && path.isNotBlank()) RemoteDatabaseTools(api, path, table, page, busy, run, confirm)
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
    var browser by remember { mutableStateOf<VersionEntry?>(null) }
    var checkout by remember { mutableStateOf<VersionEntry?>(null) }
    var ref by remember { mutableStateOf("") }
    var selectedRepos by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(revision) { run("读取版本") {
        repos = if (api == null) local.versions() else api.call("/api/git/repos").optJSONArray("repos").objects().map {
            VersionEntry(it.optString("id"), it.optString("name"), it.optString("branch"),
                "领先 ${it.optInt("ahead")} · 落后 ${it.optInt("behind")}", it.optBoolean("dirty"))
        }
    } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (api == null) "框架跟随 release 分支。普通更新保留跟踪文件修改并在冲突时停止；更新前提交会保存为回退点。"
            else "通过 icqq-web 管理服务端框架及插件版本。更新采用非强制模式。")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ selectedRepos = if (selectedRepos.size == repos.size) emptySet() else repos.map { it.id }.toSet() }, enabled = !busy) { Text("全选 / 取消") }
            TextButton({
                val chosen = selectedRepos.toList()
                run("拉取所选仓库引用") {
                    if (api == null) chosen.forEach { detail = local.gitDetails(it, true) }
                    else detail = api.call("/api/git/fetch", JSONObject().put("ids", JSONArray(chosen))).toString(2)
                }
            }, enabled = !busy && selectedRepos.isNotEmpty()) { Text("检查远程更新") }
            TextButton({
                val chosen = selectedRepos.toList()
                confirm("批量更新所选 ${chosen.size} 个仓库？本地修改冲突时停止，不强制覆盖。") {
                    if (api == null) chosen.forEach { detail = local.changeVersion(it, false) }
                    else detail = api.call("/api/git/batch-update", JSONObject().put("ids", JSONArray(chosen)).put("force", false)).toString(2)
                }
            }, enabled = !busy && selectedRepos.isNotEmpty()) { Text("批量更新 ${selectedRepos.size}") }
        }
        repos.forEach { repo -> Panel {
            Row {
                Checkbox(repo.id in selectedRepos, { selectedRepos = if (repo.id in selectedRepos) selectedRepos - repo.id else selectedRepos + repo.id }, enabled = !busy)
                Text("选择 ${repo.name}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp))
            }
            SectionHeading(repo.name, "${repo.branch} · ${repo.revision}")
            if (repo.dirty) Text("有跟踪文件修改，更新前请先处理", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { browser = repo }, enabled = !busy) { Text("历史版本 · 分支 · 标签 · 修改差异") }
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
    browser?.let { repo -> RepositoryVersions(local, api, repo.id, repo.name, false, busy, run, confirm) { browser = null } }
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
    var editor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var diagnostics by remember { mutableStateOf<String?>(null) }
    var requests by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var requestProfile by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(protocolState.activeIndex) { requests = emptyList(); requestProfile = null }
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
            SectionHeading("连接与账号", "编辑协议端、查看连接诊断、管理离线记录")
            FilledTonalButton(onClick = { editing = null; editor = true }, enabled = !busy) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("添加账号连接")
            }
            protocolState.error?.let { ErrorNotice(it) }
            protocolState.configs.forEachIndexed { index, connection -> Panel {
                SectionHeading(connection.selfId, connection.kind.label)
                Text(if (protocolState.activeIndex == index) protocolState.status else "未选中")
                Text(connection.baseUrl, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { run("连接账号") { controller.connect(index) } }, enabled = !busy) { Text("连接") }
                    TextButton(onClick = { run("读取离线记录") { controller.loadOffline(index) } }, enabled = !busy) { Text("离线记录") }
                    if (protocolState.activeIndex == index) TextButton(onClick = { run("断开 App 连接") { controller.disconnect() } }, enabled = !busy) { Text("断开") }
                }
                Row {
                    TextButton(onClick = { editing = index; editor = true }, enabled = !busy) { Text("编辑连接") }
                    TextButton(onClick = { run("连接诊断") {
                        val profile = protocolState.historyProfileKey
                        val started = android.os.SystemClock.elapsedRealtime()
                        diagnostics = buildString {
                            appendLine("账号：${connection.selfId}\n协议：${connection.kind.label}")
                            for (action in listOf("account", "status", "version")) {
                                val response = controller.action(action, null, expectedProfile = profile)
                                appendLine("\n=== $action ===")
                                appendLine(response.fold({ it.toString(2) }, { "不支持或失败：${it.message}" }))
                            }
                            appendLine("\n耗时 ${android.os.SystemClock.elapsedRealtime() - started} ms")
                        }
                    } }, enabled = !busy && protocolState.activeIndex == index) { Text("诊断与版本") }
                    TextButton(onClick = { confirm("删除账号 ${connection.selfId} 的 App 连接？本机离线消息保留。") {
                        controller.remove(index)
                    } }, enabled = !busy) { Text("删除连接", color = MaterialTheme.colorScheme.error) }
                }
                if (protocolState.activeIndex == index && connection.kind == ProtocolKind.ICQQ_WEB) TextButton(onClick = {
                    run("读取入群申请") {
                        val profile = protocolState.historyProfileKey
                        val response = controller.action("groupRequests", null, expectedProfile = profile).getOrThrow()
                        check(controller.state.value.historyProfileKey == profile) { "连接已切换，请重新读取申请" }
                        requests = response.optJSONArray("requests").objects()
                        requestProfile = profile
                        if (requests.isEmpty()) diagnostics = "没有待处理的入群申请。"
                    }
                }, enabled = !busy) { Text("入群申请") }
            } }
            requests.forEach { request ->
                Panel {
                    SectionHeading(request.optString("nickname").ifBlank { request.optString("userId") }, "群 ${request.optString("groupId")}")
                    Text(request.optString("comment").ifBlank { request.optString("message") })
                    Row {
                        listOf(true to "同意", false to "拒绝").forEach { (approve, label) ->
                            TextButton(onClick = {
                                val profile = requestProfile
                                confirm("$label ${request.optString("nickname")} 的入群申请？") {
                                    controller.action("groupRequest", null, JSONObject().put("seq", request.optString("seq")).put("approve", approve), profile).getOrThrow()
                                    requests = requests.filterNot { it == request }
                                }
                            }, enabled = !busy) { Text(label) }
                        }
                    }
                }
            }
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
    if (editor) ProtocolEditor(protocolState.configs.getOrNull(editing ?: -1), controller, editing) { editor = false }
    diagnostics?.let { TextDocumentDialog("账号连接诊断", it) { diagnostics = null } }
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
