package com.hlz7.jiuli.ai

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AiSettings(
    val endpoint: String = "", val key: String = "", val model: String = "",
    val streaming: Boolean = true, val tools: Boolean = true, val allowLanHttp: Boolean = false,
    val rounds: Int = 8, val instructions: String = "",
) {
    override fun toString() = "AiSettings(model=$model, credentials=hidden)"
    fun url(models: Boolean = false): HttpUrl {
        val parsed = endpoint.trim().toHttpUrl()
        require(parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null) {
            "接口地址不能包含账号、密钥、查询参数或片段"
        }
        val host = parsed.host
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        val lan = host in setOf("localhost", "::1") || (parts.size == 4 && parts.all { it in 0..255 } &&
            (parts[0] == 10 || parts[0] == 127 || (parts[0] == 192 && parts[1] == 168) ||
                (parts[0] == 172 && parts[1] in 16..31)))
        require(parsed.isHttps || (allowLanHttp && lan)) { "请使用 HTTPS；本机或局域网 HTTP 需要单独开启" }
        val path = parsed.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
        return parsed.newBuilder().encodedPath("$path/${if (models) "models" else "chat/completions"}").build()
    }
    fun validate() {
        url()
        require(model.isNotBlank() && model.length <= 200) { "请填写模型名称" }
        require(key.length <= 4096 && key.none { it == '\r' || it == '\n' }) { "密钥格式无效" }
        require(rounds in 1..16 && instructions.length <= 8000)
    }
    fun json() = JSONObject().put("endpoint", endpoint).put("key", key).put("model", model)
        .put("streaming", streaming).put("tools", tools).put("allowLanHttp", allowLanHttp)
        .put("rounds", rounds).put("instructions", instructions)
    companion object {
        fun read(o: JSONObject) = AiSettings(o.optString("endpoint"), o.optString("key"), o.optString("model"),
            o.optBoolean("streaming", true), o.optBoolean("tools", true), o.optBoolean("allowLanHttp"),
            o.optInt("rounds", 8).coerceIn(1, 16), o.optString("instructions"))
    }
}

data class AiWorkspace(val id: String = UUID.randomUUID().toString(), val name: String, val tree: String = "",
    val framework: Boolean = false, val instructions: String = "") {
    fun json() = JSONObject().put("id", id).put("name", name).put("tree", tree).put("framework", framework).put("instructions", instructions)
    companion object {
        fun read(o: JSONObject) = AiWorkspace(o.getString("id"), o.getString("name"), o.optString("tree"),
            o.optBoolean("framework"), o.optString("instructions"))
    }
}

data class AiSession(val id: String = UUID.randomUUID().toString(), val workspace: String, val title: String = "新会话",
    val messages: String = "[]", val updated: Long = System.currentTimeMillis()) {
    fun json() = JSONObject().put("id", id).put("workspace", workspace).put("title", title).put("messages", JSONArray(messages)).put("updated", updated)
    companion object {
        fun read(o: JSONObject) = AiSession(o.getString("id"), o.getString("workspace"), o.getString("title"),
            o.getJSONArray("messages").toString(), o.optLong("updated"))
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
