package com.hlz7.jiuli.ai

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AiApi(val label: String, val path: String) {
    CHAT("Chat Completions", "chat/completions"), RESPONSES("Responses 原生", "responses"), ANTHROPIC("Anthropic Messages", "messages")
}
enum class AiAuth(val label: String) { AUTO("按格式默认"), BEARER("Bearer"), API_KEY("x-api-key"), NONE("无鉴权") }
enum class AiReasoning(val label: String, val wire: String) {
    DEFAULT("跟随模型", ""), NONE("关闭", "none"), LOW("低", "low"), MEDIUM("中", "medium"), HIGH("高", "high")
}

enum class AiPermission(val label: String, val description: String) {
    READ_ONLY("只读诊断", "只读取状态、文件和资料，不修改内容或执行命令"),
    CONFIRM("逐次确认", "修改文件、配置和执行命令前逐次确认"),
    WORKSPACE("工作区编辑", "自动编辑当前工作区，命令和管理操作仍需确认"),
    FULL("完全控制", "自动执行已启用的文件、配置与命令工具；受 Android 授权范围约束")
}

object AiPermissions {
    private val editing = setOf("write_file", "create_file", "create_directory", "patch_file")
    fun allowed(mode: AiPermission, spec: AiToolSpec) = mode != AiPermission.READ_ONLY || !spec.changes
    fun confirm(mode: AiPermission, spec: AiToolSpec) = spec.changes && mode != AiPermission.FULL &&
        !(mode == AiPermission.WORKSPACE && spec.name in editing)
}

data class AiProviderPreset(val label: String, val endpoint: String, val api: AiApi) {
    fun apply(current: AiSettings) = current.copy(endpoint = endpoint, api = api, key = "", model = "", headers = "{}", auth = AiAuth.AUTO, allowLanHttp = false)
    companion object {
        val all = listOf(
            AiProviderPreset("自定义兼容接口", "", AiApi.CHAT),
            AiProviderPreset("OpenAI · Responses", "https://api.openai.com/v1", AiApi.RESPONSES),
            AiProviderPreset("OpenAI · Chat", "https://api.openai.com/v1", AiApi.CHAT),
            AiProviderPreset("Anthropic", "https://api.anthropic.com/v1", AiApi.ANTHROPIC),
            AiProviderPreset("DeepSeek", "https://api.deepseek.com/v1", AiApi.CHAT),
            AiProviderPreset("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", AiApi.CHAT),
            AiProviderPreset("硅基流动", "https://api.siliconflow.cn/v1", AiApi.CHAT),
        )
    }
}

fun suggestChatModel(models: List<String>): String {
    val candidates = models.filter { name ->
        listOf("embedding", "rerank", "whisper", "tts", "dall-e", "image", "moderation", "transcribe", "audio").none { name.contains(it, true) }
    }
    return listOf("deepseek-chat", "gpt-4.1-mini", "gpt-4o-mini").firstOrNull { it in candidates }
        ?: candidates.firstOrNull { it.contains("sonnet", true) }
        ?: candidates.firstOrNull { it.contains("chat", true) || it.contains("gpt", true) || it.contains("claude", true) || it.contains("qwen", true) }
        ?: candidates.firstOrNull().orEmpty()
}

data class AiSettings(
    val endpoint: String = "", val key: String = "", val model: String = "",
    val streaming: Boolean = true, val tools: Boolean = true, val allowLanHttp: Boolean = false,
    val rounds: Int = 0, val instructions: String = "",
    val api: AiApi = AiApi.CHAT, val permission: AiPermission = AiPermission.CONFIRM,
    val maxOutputTokens: Int = 8192, val headers: String = "{}", val repeatedErrorLimit: Int = 3,
    val contextCharacters: Int = 96_000, val responseFontSize: Int = 15, val auth: AiAuth = AiAuth.AUTO,
    val reasoning: AiReasoning = AiReasoning.DEFAULT,
) {
    override fun toString() = "AiSettings(model=$model, credentials=hidden)"
    internal val connectionIdentity: String get() = java.security.MessageDigest.getInstance("SHA-256")
        .digest("$api|${endpoint.trim().trimEnd('/')}|$model|$auth|$key|$headers".toByteArray()).joinToString("") { "%02x".format(it) }
    fun url(models: Boolean = false): HttpUrl {
        require(endpoint.isNotBlank()) { "请填写 API 地址" }
        val parsed = try { endpoint.trim().toHttpUrl() } catch (_: IllegalArgumentException) { error("API 地址格式无效，请填写完整的 HTTP 或 HTTPS 地址") }
        require(parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null) {
            "接口地址不能包含账号、密钥、查询参数或片段"
        }
        val host = parsed.host
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        val lan = host in setOf("localhost", "::1") || (parts.size == 4 && parts.all { it in 0..255 } &&
            (parts[0] == 10 || parts[0] == 127 || (parts[0] == 192 && parts[1] == 168) ||
                (parts[0] == 172 && parts[1] in 16..31)))
        require(parsed.isHttps || (allowLanHttp && lan)) { "请使用 HTTPS；本机或局域网 HTTP 需要单独开启" }
        var path = parsed.encodedPath.trimEnd('/')
        for (suffix in listOf("/chat/completions", "/responses", "/messages", "/models"))
            if (path.endsWith(suffix)) { path = path.removeSuffix(suffix); break }
        if (path.isBlank()) path = "/v1"
        return parsed.newBuilder().encodedPath("$path/${if (models) "models" else api.path}").build()
    }
    fun validate() {
        url()
        require(model.isNotBlank() && model.length <= 200) { "请填写模型名称" }
        validateKey()
        require(rounds in 0..10_000 && instructions.length <= 16_000)
        require(maxOutputTokens in 256..65_536 && repeatedErrorLimit in 0..20 && contextCharacters in 16_000..500_000)
        require(responseFontSize in 12..24)
        customHeaders()
    }
    internal fun validateKey() {
        require(key.length <= 4096 && key.all { it.code in 32..126 }) { "API 密钥包含无效字符，请只粘贴服务提供的密钥" }
    }
    fun customHeaders(): Map<String, String> {
        val value = try { JSONObject(headers.ifBlank { "{}" }) } catch (_: Exception) { error("自定义请求头需要有效的 JSON 对象") }
        require(value.length() <= 20) { "自定义请求头最多20项" }
        return value.keys().asSequence().associateWith { name ->
            require(name.matches(Regex("[A-Za-z0-9-]{1,80}")) &&
                name.lowercase() !in setOf("authorization", "x-api-key", "host", "content-length", "content-type", "cookie")) { "此请求头由接口配置管理：$name" }
            value.getString(name).also { require(it.length <= 4096 && it.all { char -> char == '\t' || char.code in 32..126 }) { "请求头包含无效字符" } }
        }
    }
    fun json() = JSONObject().put("endpoint", endpoint).put("key", key).put("model", model)
        .put("streaming", streaming).put("tools", tools).put("allowLanHttp", allowLanHttp)
        .put("rounds", rounds).put("instructions", instructions).put("api", api.name).put("permission", permission.name)
        .put("maxOutputTokens", maxOutputTokens).put("headers", headers).put("repeatedErrorLimit", repeatedErrorLimit)
        .put("contextCharacters", contextCharacters).put("responseFontSize", responseFontSize).put("unlimitedSupported", true).put("auth", auth.name)
        .put("reasoning", reasoning.name)
    companion object {
        fun read(o: JSONObject) = AiSettings(o.optString("endpoint"), o.optString("key"), o.optString("model"),
            o.optBoolean("streaming", true), o.optBoolean("tools", true), o.optBoolean("allowLanHttp"),
            if (o.optBoolean("unlimitedSupported")) o.optInt("rounds", 0).coerceIn(0, 10_000) else 0, o.optString("instructions"),
            runCatching { AiApi.valueOf(o.optString("api", "CHAT")) }.getOrDefault(AiApi.CHAT),
            runCatching { AiPermission.valueOf(o.optString("permission", "CONFIRM")) }.getOrDefault(AiPermission.CONFIRM),
            o.optInt("maxOutputTokens", 8192).coerceIn(256, 65_536), o.optString("headers", "{}"),
            o.optInt("repeatedErrorLimit", 3).coerceIn(0, 20), o.optInt("contextCharacters", 96_000).coerceIn(16_000, 500_000),
            o.optInt("responseFontSize", 15).coerceIn(12, 24),
            runCatching { AiAuth.valueOf(o.optString("auth", "AUTO")) }.getOrDefault(AiAuth.AUTO),
            runCatching { AiReasoning.valueOf(o.optString("reasoning", "DEFAULT")) }.getOrDefault(AiReasoning.DEFAULT))
    }
}

data class AiProvider(val id: String = UUID.randomUUID().toString(), val label: String, val settings: AiSettings,
    val models: List<String> = emptyList()) {
    fun json() = JSONObject().put("id", id).put("label", label).put("settings", settings.json()).put("models", JSONArray(models))
    companion object { fun read(value: JSONObject) = AiProvider(value.getString("id"), value.getString("label"),
        AiSettings.read(value.getJSONObject("settings")), value.optJSONArray("models")?.let { list -> (0 until list.length()).map { list.getString(it) } }.orEmpty()) }
}

data class AiWorkspace(val id: String = UUID.randomUUID().toString(), val name: String, val tree: String = "",
    val framework: Boolean = false, val instructions: String = "", val permission: AiPermission? = null) {
    fun json() = JSONObject().put("id", id).put("name", name).put("tree", tree).put("framework", framework).put("instructions", instructions)
        .put("permission", permission?.name)
    companion object {
        fun read(o: JSONObject) = AiWorkspace(o.getString("id"), o.getString("name"), o.optString("tree"),
            o.optBoolean("framework"), o.optString("instructions"), runCatching { AiPermission.valueOf(o.getString("permission")) }.getOrNull())
    }
}

data class AiSession(val id: String = UUID.randomUUID().toString(), val workspace: String, val title: String = "新会话",
    val messages: String = "[]", val updated: Long = System.currentTimeMillis(), val interrupted: Boolean = false) {
    fun json() = JSONObject().put("id", id).put("workspace", workspace).put("title", title)
        .put("messages", JSONArray(messages)).put("updated", updated).put("interrupted", interrupted)
    companion object {
        fun read(o: JSONObject) = AiSession(o.getString("id"), o.getString("workspace"), o.getString("title"),
            o.getJSONArray("messages").toString(), o.optLong("updated"), o.optBoolean("interrupted"))
    }
}

/** Keep complete user turns, including every assistant tool call and its result. */
object AiHistory {
    fun bounded(source: JSONArray, budget: Int = 72_000): JSONArray {
        val turns = mutableListOf<MutableList<JSONObject>>()
        for (i in 0 until source.length()) {
            val row = source.getJSONObject(i)
            if (row.optString("role") == "user") turns.add(mutableListOf())
            turns.lastOrNull()?.add(row)
        }
        while (turns.size > 1 && turns.sumOf { it.sumOf { row -> row.toString().length } } > budget) turns.removeAt(0)
        return JSONArray().apply { turns.forEach { turn -> turn.forEach(::put) } }
    }
}
