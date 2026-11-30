package com.hlz7.jiuli.ai

import android.content.Context
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.TimeUnit

data class AiToolSpec(val name: String, val title: String, val description: String, val properties: String = "{}", val required: List<String> = emptyList(),
    val changes: Boolean = false) {
    fun json() = JSONObject().put("type", "function").put("function", JSONObject().put("name", name).put("description", description)
        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject(properties)).put("required", JSONArray(required)).put("additionalProperties", false)))
}

class AiTools(private val app: Context, private val protocols: ProtocolController) {
    private val runtime get() = RuntimeManager.get(app)
    private val local by lazy { LocalManagement(app) }
    private val files = AiWorkspaceFiles(app)
    suspend fun preview(workspace: AiWorkspace, name: String, args: JSONObject): String {
        if (name !in setOf("write_file", "patch_file", "create_file", "create_directory", "set_appearance", "run_command", "cancel_command")) requireFramework(workspace)
        if (name == "patch_file") {
            val original = files.read(workspace, args.getString("path"))
            val modified = patch(original, args)
            return "工作区：${workspace.name}\n文件：${args.getString("path")}\n替换片段：\n${LogRedactor.clean(args.getString("find")).take(5000)}\n→\n${LogRedactor.clean(args.getString("replace")).take(5000)}\n\n文件 ${original.length} → ${modified.length} 字符；写入前备份。"
        }
        if (name == "write_file") {
            val previous = files.read(workspace, args.getString("path"))
            require(previous.length <= 24_000 && args.getString("content").length <= 24_000) { "AI 整文件修改限24000字符；更大的文件请使用编辑器" }
            require(LogRedactor.clean(previous) == previous) { "文件含密钥字段，请用本机编辑器修改，避免脱敏占位符覆盖原密钥" }
            check(RuntimeFiles.hash(previous) == args.getString("revision")) { "文件已变化，请重新读取后生成修改" }
            val next = args.getString("content")
            return "工作区：${workspace.name}\n文件：${args.getString("path")}\n原内容（前 6000 字）：\n${previous.take(6000)}\n\n新内容（前 6000 字）：\n${next.take(6000)}\n\n完整修改 ${previous.length} → ${next.length} 字符，保存前自动备份。"
        }
        return "工作区：${workspace.name}\n${specs.first { it.name == name }.title}\n${args.toString(2)}"
    }
    suspend fun execute(workspace: AiWorkspace, name: String, args: JSONObject): String {
        require(specs.any { it.name == name }) { "未知工具" }
        return when (name) {
            "appearance" -> {
                val value = com.hlz7.jiuli.ui.AppearancePreferences(app).state.value
                JSONObject().put("theme", value.theme.name.lowercase()).put("design", value.design.name.lowercase()).put("accent", "#%06X".format(value.accentArgb and 0xFFFFFF))
                    .put("glassOpacity", value.glassOpacity).put("blurRadius", value.blurRadius)
                    .put("reduceMotion", value.reduceMotion).put("chatFontSize", value.chatFontSize).toString()
            }
            "set_appearance" -> {
                val prefs = com.hlz7.jiuli.ui.AppearancePreferences(app)
                var value = prefs.state.value
                require(args.length() > 0 && args.keys().asSequence().all { it in setOf("theme", "design", "accent", "glassOpacity", "blurRadius", "reduceMotion", "chatFontSize") })
                if (args.has("design")) {
                    val design = com.hlz7.jiuli.ui.ThemeDesign.valueOf(args.getString("design").uppercase())
                    value = value.copy(design = design, glassEnabled = design == com.hlz7.jiuli.ui.ThemeDesign.GLASS,
                        accentArgb = if (design == com.hlz7.jiuli.ui.ThemeDesign.WARM) 0xFF0878C1 else 0xFF5261C9)
                }
                if (args.has("theme")) value = value.copy(theme = com.hlz7.jiuli.ui.ThemeMode.valueOf(args.getString("theme").uppercase()))
                if (args.has("accent")) {
                    val color = args.getString("accent"); require(color.matches(Regex("#[a-fA-F0-9]{6}")))
                    value = value.copy(accentArgb = 0xFF000000L or color.removePrefix("#").toLong(16))
                }
                if (args.has("glassOpacity")) { val opacity = args.getDouble("glassOpacity").toFloat(); require(opacity in .25f.. .90f); value = value.copy(glassOpacity = opacity) }
                if (args.has("blurRadius")) { val radius = args.getDouble("blurRadius").toFloat(); require(radius in 0f..32f); value = value.copy(blurRadius = radius) }
                if (args.has("chatFontSize")) { val size = args.getInt("chatFontSize"); require(size in 12..20); value = value.copy(chatFontSize = size) }
                if (args.has("reduceMotion")) value = value.copy(reduceMotion = args.getBoolean("reduceMotion"))
                prefs.update(value); "外观设置已更新"
            }
            "knowledge" -> if (args.optString("query").isBlank()) AiKnowledge.tree() else AiKnowledge.search(args.getString("query"))
            "runtime_status" -> {
                val s = runtime.state.value
                JSONObject().put("installed", s.installed).put("running", s.running).put("busy", s.busy).put("phase", s.phase)
                    .put("error", s.error).put("workspace", s.workspaceStatus).put("terminalActive", InteractiveTerminal.get(app).state.value.running)
                    .put("heapMb", s.heapMb).put("logs", JSONArray(s.logs.takeLast(120).map(LogRedactor::clean)))
                    .put("protocols", JSONArray().apply { protocols.state.value.configs.forEach { put(JSONObject().put("kind", it.kind.name).put("self", it.selfId)) } }).toString()
            }
            "list_files" -> files.list(workspace, args.optString("path"))
            "read_file" -> {
                val text = files.read(workspace, args.getString("path"))
                JSONObject().put("revision", RuntimeFiles.hash(text))
                    .put("content", LogRedactor.clean(text).take(24_000)).put("truncated", text.length > 24_000)
                    .put("redacted", text != LogRedactor.clean(text)).toString()
            }
            "write_file" -> {
                preview(workspace, name, args) // recheck content/hash after approval
                files.write(workspace, args.getString("path"), args.getString("content"), args.getString("revision"))
            }
            "run_command" -> {
                val jobs = AiCommandJobs.get(app)
                val seconds = args.optInt("timeout_seconds", 180).also { require(it in 1..3600) }
                val id = jobs.start(workspace, args.getString("command"), args.optString("directory"), seconds)
                if (args.optBoolean("background")) jobs.record(id, workspace.id)!!.json().toString()
                else try {
                    val record = jobs.await(id, workspace.id, seconds + 5)
                    record.json().apply { if (record.state in setOf("failed", "timed_out", "cancelled")) put("error", "命令${record.state}，请查看output与exit") }.toString()
                } catch (cancelled: CancellationException) {
                    jobs.cancel(id, workspace.id)
                    withContext(NonCancellable) { jobs.await(id, workspace.id, 5) }
                    throw cancelled
                }
            }
            "command_result" -> AiCommandJobs.get(app).await(args.getString("id"), workspace.id, args.optInt("wait_seconds", 0).also { require(it in 0..60) }).json().toString()
            "list_commands" -> JSONArray(AiCommandJobs.get(app).state.value.filter { it.workspace == workspace.id }.map { it.json() }).toString()
            "cancel_command" -> { AiCommandJobs.get(app).cancel(args.getString("id"), workspace.id); "已请求停止命令" }
            "create_file" -> files.create(workspace, args.getString("path"), args.getString("content"))
            "create_directory" -> files.create(workspace, args.getString("path"), directory = true)
            "patch_file" -> {
                val original = files.read(workspace, args.getString("path"))
                files.write(workspace, args.getString("path"), patch(original, args), args.getString("revision"))
            }
            "search_files" -> {
                val query = args.getString("query"); require(query.isNotBlank() && query.length <= 200)
                val namesOnly = args.optBoolean("names_only")
                val candidates = files.scan(workspace, args.optString("path"))
                var scanned = 0
                val matches = JSONArray()
                for (path in candidates) {
                    currentCoroutineContext().ensureActive()
                    if (matches.length() >= 80) break
                    if (namesOnly) { if (path.contains(query, true)) matches.put(JSONObject().put("path", path)); continue }
                    try {
                        val text = files.read(workspace, path); scanned++
                        text.lineSequence().forEachIndexed { index, line ->
                            if (line.contains(query, true) && matches.length() < 80) matches.put(JSONObject().put("path", path)
                                .put("line", index + 1).put("text", LogRedactor.clean(line).take(300)))
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { }
                }
                JSONObject().put("matches", matches).put("scanned", scanned).put("candidateFiles", candidates.size).put("limit", "最多1500个文件、80条匹配；可缩小目录继续搜索").toString()
            }
            "web_fetch" -> {
                val address = args.getString("url").toHttpUrl()
                require(address.isHttps && address.username.isEmpty() && address.password.isEmpty()) { "网页工具仅支持无内嵌凭据的 HTTPS" }
                val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
                val call = client.newCall(Request.Builder().url(address).header("Accept", "text/plain,text/html,application/json").build())
                withContext(Dispatchers.IO) {
                    val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
                    try { call.execute().use { response ->
                        check(response.isSuccessful) { "网页 HTTP ${response.code}；请直接提供重定向后的地址" }
                        val source = response.body?.source() ?: error("网页内容为空")
                        require(!source.request(512_001)) { "网页超过512KB，请提供更具体的文档地址" }
                        val text = source.readUtf8().replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
                            .replace(Regex("<[^>]+>"), " ").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
                        JSONObject().put("url", address.toString()).put("content", LogRedactor.clean(text).take(24_000)).toString()
                    } } catch (failure: java.io.IOException) { currentCoroutineContext().ensureActive(); throw failure }
                    finally { watcher.cancel() }
                }
            }
            "restore_plugin" -> { requireFramework(workspace); local.recycle(args.getString("name"), true, args.optString("storage_id").ifBlank { null }); "插件已恢复" }
            "database_info" -> { requireFramework(workspace); local.databaseInfo(args.getString("path")) }
            "backup_database" -> { requireFramework(workspace); local.backupDatabase(args.getString("path")) }
            "plugins" -> { requireFramework(workspace); JSONArray().apply { local.plugins().forEach {
                put(JSONObject().put("name", it.name).put("git", it.git).put("recycled", it.recycled).put("storageId", it.storageId))
            } }.toString() }
            "plugin_docs" -> { requireFramework(workspace); if (args.optString("path").isBlank())
                JSONArray(local.pluginDocuments(args.getString("name"))).toString()
                else local.readPluginDocument(args.getString("name"), args.getString("path")).take(30_000) }
            "versions" -> { requireFramework(workspace); if (args.optString("name").isNotBlank()) local.gitDetails(args.getString("name"), false)
                else JSONArray().apply { local.versions().forEach { put(JSONObject().put("name", it.name).put("id", it.id).put("revision", it.revision).put("branch", it.branch).put("dirty", it.dirty)) } }.toString() }
            "checkout_version" -> { requireFramework(workspace); local.checkoutVersion(args.getString("name"), args.getString("ref")) }
            "install_plugin" -> { requireFramework(workspace); local.installPlugin(args.getString("url"), args.getString("name"), args.optString("ref")); "插件安装完成" }
            "recycle_plugin" -> { requireFramework(workspace); local.recycle(args.getString("name"), false); "插件已移入回收站" }
            "databases" -> { requireFramework(workspace); JSONArray(local.databaseFiles()).toString() }
            "query_database" -> { requireFramework(workspace); val data = local.readDatabase(args.getString("path"), args.getString("sql"))
                JSONObject().put("columns", JSONArray(data.columns)).put("rows", JSONArray(data.rows.map { JSONArray(it) })).toString() }
            "set_heap" -> { requireFramework(workspace); val mb = args.getInt("mb"); require(mb in 128..2048); runtime.setHeap(mb); "堆上限已设为 $mb MiB，下次启动生效" }
            "runtime_control" -> {
                requireFramework(workspace)
                check(!InteractiveTerminal.get(app).state.value.running && !runtime.state.value.busy) { "请先结束交互终端和当前操作" }
                val action = when (args.getString("action")) {
                    "start" -> RuntimeService.ACTION_START; "stop" -> RuntimeService.ACTION_STOP; "restart" -> RuntimeService.ACTION_RESTART
                    else -> error("未知操作")
                }
                RuntimeService.request(app, action); "已提交运行请求；请再次调用 runtime_status 确认结果，不要假定已经成功"
            }
            else -> error("未知工具")
        }
    }
    private fun requireFramework(workspace: AiWorkspace) { require(workspace.framework) { "当前是独立工作区；请切换到 JiuLi 框架工作区后操作框架" } }
    private fun patch(original: String, args: JSONObject): String {
        check(RuntimeFiles.hash(original) == args.getString("revision")) { "文件已变化，请重新读取" }
        val find = args.getString("find"); val replace = args.getString("replace")
        require(find.isNotBlank() && find.length <= 24_000 && replace.length <= 24_000 && !find.contains("[已隐藏]") && !replace.contains("[已隐藏]"))
        val count = original.split(find).size - 1
        require(count > 0 && (count == 1 || args.optBoolean("all"))) { "匹配${count}处；多处匹配请补充上下文或明确all=true" }
        return if (args.optBoolean("all")) original.replace(find, replace) else original.replaceFirst(find, replace)
    }
    companion object {
        val specs = listOf(
            AiToolSpec("update_plan", "更新任务计划", "展示任务步骤与完成状态，不执行业务操作", """{"steps":{"type":"array","items":{"type":"object","properties":{"title":{"type":"string"},"status":{"type":"string","enum":["pending","in_progress","completed"]}},"required":["title","status"],"additionalProperties":false}}}""", listOf("steps")),
            AiToolSpec("ask_user", "向用户询问", "缺少必要信息时提出问题，可给最多6个选项，等待用户回答后继续", """{"question":{"type":"string"},"options":{"type":"array","items":{"type":"string"}}}""", listOf("question")),
            AiToolSpec("session_search", "检索工作区会话", "搜索同一工作区内的其他AI会话，不访问其他工作区或渠道凭据", """{"query":{"type":"string"}}""", listOf("query")),
            AiToolSpec("search_files", "搜索工作区", "在当前工作区按文件名或正文关键字搜索，跳过.git/node_modules/build", """{"path":{"type":"string"},"query":{"type":"string"},"names_only":{"type":"boolean"}}""", listOf("query")),
            AiToolSpec("create_file", "新建文件", "创建当前工作区内的文本文件，父目录须存在；拒绝覆盖", """{"path":{"type":"string"},"content":{"type":"string"}}""", listOf("path", "content"), true),
            AiToolSpec("create_directory", "新建目录", "创建工作区目录，父目录须存在", """{"path":{"type":"string"}}""", listOf("path"), true),
            AiToolSpec("patch_file", "定点替换文件", "提供原revision及精确find/replace；默认只允许唯一匹配，自动备份并保留其他内容", """{"path":{"type":"string"},"revision":{"type":"string"},"find":{"type":"string"},"replace":{"type":"string"},"all":{"type":"boolean"}}""", listOf("path", "revision", "find", "replace"), true),
            AiToolSpec("web_fetch", "阅读网页文档", "读取公开HTTPS页面，不携带任何模型或协议密钥；最多512KB", """{"url":{"type":"string"}}""", listOf("url")),
            AiToolSpec("list_commands", "命令任务列表", "查看当前工作区的命令执行历史和状态"),
            AiToolSpec("command_result", "读取命令结果", "按任务ID查询当前工作区命令，可等待0到60秒", """{"id":{"type":"string"},"wait_seconds":{"type":"integer","minimum":0,"maximum":60}}""", listOf("id")),
            AiToolSpec("cancel_command", "停止命令任务", "取消当前工作区命令并释放运行锁", """{"id":{"type":"string"}}""", listOf("id"), true),
            AiToolSpec("restore_plugin", "恢复回收站插件", "恢复指定归档，重名冲突会停止", """{"name":{"type":"string"},"storage_id":{"type":"string"}}""", listOf("name"), true),
            AiToolSpec("database_info", "数据库结构诊断", "查看数据库结构与完整性信息", """{"path":{"type":"string"}}""", listOf("path")),
            AiToolSpec("backup_database", "备份数据库", "创建数据库恢复副本", """{"path":{"type":"string"}}""", listOf("path"), true),
            AiToolSpec("appearance", "读取外观配置", "读取App主题、配色、玻璃和字号，不含凭据"),
            AiToolSpec("set_appearance", "调整外观配置", "修改App主题、配色、玻璃和字号，是否确认由权限策略决定", """{"theme":{"type":"string","enum":["system","light","dark"]},"design":{"type":"string","enum":["glass","warm"]},"accent":{"type":"string"},"glassOpacity":{"type":"number","minimum":0.25,"maximum":0.9},"blurRadius":{"type":"number","minimum":0,"maximum":32},"reduceMotion":{"type":"boolean"},"chatFontSize":{"type":"integer","minimum":12,"maximum":20}}""", changes = true),
            AiToolSpec("open_page", "打开功能页面", "本次回复结束后打开App配置或管理页面，不能更改配置", """{"page":{"type":"string","enum":["home","messages","environment","files","settings","plugins","database","versions","accounts","plugin_config","sandbox","assistant","ai_settings"]}}""", listOf("page")),
            AiToolSpec("knowledge", "搜索知识树", "查询 App 配置入口、框架和插件排障知识；空 query 返回完整目录", """{"query":{"type":"string"}}"""),
            AiToolSpec("runtime_status", "读取运行状态", "读取本机状态、最近120行脱敏日志和协议类型，不含密钥"),
            AiToolSpec("list_files", "浏览工作区", "只浏览当前工作区的相对目录，最多300项", """{"path":{"type":"string"}}"""),
            AiToolSpec("read_file", "读取文件", "读取当前工作区内现有文本，返回 revision；密钥会脱敏，最大128KB", """{"path":{"type":"string"}}""", listOf("path")),
            AiToolSpec("write_file", "修改文件", "修改现有文件，需要先read_file并提供原revision；自动备份，必须用户确认", """{"path":{"type":"string"},"revision":{"type":"string"},"content":{"type":"string"}}""", listOf("path", "revision", "content"), true),
            AiToolSpec("run_command", "执行命令", "框架工作区使用Ubuntu且须先停止框架/终端；独立本机工作区使用Android Shell。可background=true后台运行，使用command_result查询。默认180秒，最长3600秒", """{"command":{"type":"string"},"directory":{"type":"string"},"background":{"type":"boolean"},"timeout_seconds":{"type":"integer","minimum":1,"maximum":3600}}""", listOf("command"), true),
            AiToolSpec("plugins", "读取插件清单", "框架工作区：列出已安装和回收站插件"),
            AiToolSpec("plugin_docs", "阅读插件文档", "框架工作区：空path列出该插件Markdown文件，否则读取指定文档", """{"name":{"type":"string"},"path":{"type":"string"}}""", listOf("name")),
            AiToolSpec("versions", "查看版本", "框架工作区：空name列出版本；name=framework或插件名查看Git本地历史与修改", """{"name":{"type":"string"}}"""),
            AiToolSpec("checkout_version", "切换历史版本", "框架工作区：切换已存在ref，保存检查点，拒绝覆盖本地修改，需确认", """{"name":{"type":"string"},"ref":{"type":"string"}}""", listOf("name", "ref"), true),
            AiToolSpec("install_plugin", "安装插件", "框架工作区：安装公开HTTPS Git仓库，可指定ref，已有目录拒绝覆盖，需确认", """{"name":{"type":"string"},"url":{"type":"string"},"ref":{"type":"string"}}""", listOf("name", "url"), true),
            AiToolSpec("recycle_plugin", "回收插件", "框架工作区：移入回收站，不永久删除，需确认", """{"name":{"type":"string"}}""", listOf("name"), true),
            AiToolSpec("databases", "列出数据库", "框架工作区：列出数据库文件"),
            AiToolSpec("query_database", "只读数据库查询", "框架工作区：只允许SELECT/WITH/EXPLAIN，最多200行，需停止框架", """{"path":{"type":"string"},"sql":{"type":"string"}}""", listOf("path", "sql")),
            AiToolSpec("set_heap", "配置堆上限", "框架工作区：设置128到2048MiB堆上限，下次启动生效，需确认", """{"mb":{"type":"integer","minimum":128,"maximum":2048}}""", listOf("mb"), true),
            AiToolSpec("runtime_control", "运行控制", "框架工作区：请求启动/停止/重启框架，需确认后再读状态验证", """{"action":{"type":"string","enum":["start","stop","restart"]}}""", listOf("action"), true),
        )
        fun schema(permission: AiPermission = AiPermission.CONFIRM) = JSONArray().apply {
            specs.filter { AiPermissions.allowed(permission, it) }.forEach { put(it.json()) }
        }
    }
}
