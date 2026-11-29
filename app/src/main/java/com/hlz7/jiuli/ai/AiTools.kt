package com.hlz7.jiuli.ai

import android.content.Context
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Timer
import java.util.TimerTask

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
        if (name !in setOf("write_file", "set_appearance")) requireFramework(workspace)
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
                JSONObject().put("theme", value.theme.name.lowercase()).put("accent", "#%06X".format(value.accentArgb and 0xFFFFFF))
                    .put("glassOpacity", value.glassOpacity).put("blurRadius", value.blurRadius)
                    .put("reduceMotion", value.reduceMotion).put("chatFontSize", value.chatFontSize).toString()
            }
            "set_appearance" -> {
                val prefs = com.hlz7.jiuli.ui.AppearancePreferences(app)
                var value = prefs.state.value
                require(args.length() > 0 && args.keys().asSequence().all { it in setOf("theme", "accent", "glassOpacity", "blurRadius", "reduceMotion", "chatFontSize") })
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
            "run_command" -> { requireFramework(workspace); command(args.getString("command"), args.optString("directory")) }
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
    private suspend fun command(command: String, directory: String): String = withContext(Dispatchers.IO) {
        require(command.isNotBlank() && command.length <= 4096)
        val segments = directory.split('/').filter { it.isNotEmpty() && it != "." }
        require(!directory.startsWith('/') && segments.all(WorkspaceMirror::isSafeName))
        RuntimeFiles(app).resolve(segments).also { require(it.isDirectory) }
        runtime.withStoppedFiles {
            val script = "cd ${LocalManagement.quote("/root/jiuli" + if (segments.isEmpty()) "" else "/" + segments.joinToString("/"))}\n$command"
            val process = runtime.openShell(script)
            val owner = currentCoroutineContext()
            val watcher = launch { try { awaitCancellation() } finally { process.destroy() } }
            val timer = Timer(true)
            timer.schedule(object : TimerTask() { override fun run() { process.destroy() } }, 90_000)
            try {
                process.outputStream.close()
                val output = StringBuilder()
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach {
                    owner.ensureActive()
                    if (output.length < 30_000) output.appendLine(LogRedactor.clean(it))
                } }
                owner.ensureActive()
                "exit=${process.waitFor()}\n$output"
            } catch (failure: java.io.IOException) { owner.ensureActive(); throw failure }
            finally { watcher.cancel(); timer.cancel(); process.destroy() }
        }
    }
    companion object {
        val specs = listOf(
            AiToolSpec("appearance", "读取外观配置", "读取App主题、配色、玻璃和字号，不含凭据"),
            AiToolSpec("set_appearance", "调整外观配置", "修改App主题色、玻璃和字号；需逐次确认", """{"theme":{"type":"string","enum":["system","light","dark"]},"accent":{"type":"string"},"glassOpacity":{"type":"number","minimum":0.25,"maximum":0.9},"blurRadius":{"type":"number","minimum":0,"maximum":32},"reduceMotion":{"type":"boolean"},"chatFontSize":{"type":"integer","minimum":12,"maximum":20}}""", changes = true),
            AiToolSpec("open_page", "打开功能页面", "打开App配置或管理页面，不能更改配置", """{"page":{"type":"string","enum":["home","messages","environment","files","settings","plugins","database","versions","accounts"]}}""", listOf("page")),
            AiToolSpec("knowledge", "搜索知识树", "查询 App 配置入口、框架和插件排障知识；空 query 返回完整目录", """{"query":{"type":"string"}}"""),
            AiToolSpec("runtime_status", "读取运行状态", "读取本机状态、最近120行脱敏日志和协议类型，不含密钥"),
            AiToolSpec("list_files", "浏览工作区", "只浏览当前工作区的相对目录，最多300项", """{"path":{"type":"string"}}"""),
            AiToolSpec("read_file", "读取文件", "读取当前工作区内现有文本，返回 revision；密钥会脱敏，最大128KB", """{"path":{"type":"string"}}""", listOf("path")),
            AiToolSpec("write_file", "修改文件", "修改现有文件，需要先read_file并提供原revision；自动备份，必须用户确认", """{"path":{"type":"string"},"revision":{"type":"string"},"content":{"type":"string"}}""", listOf("path", "revision", "content"), true),
            AiToolSpec("run_command", "执行框架命令", "在框架相对目录执行shell，最长90秒，需停止框架与终端并逐次确认；不要执行未知下载脚本", """{"command":{"type":"string"},"directory":{"type":"string"}}""", listOf("command"), true),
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
        fun schema() = JSONArray().apply { specs.forEach { put(it.json()) } }
    }
}
