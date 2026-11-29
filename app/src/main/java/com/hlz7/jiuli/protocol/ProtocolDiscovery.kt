package com.hlz7.jiuli.protocol

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class DiscoveredAccount(val id: String, val name: String, val online: Boolean)

object ProtocolDiscovery {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(25, TimeUnit.SECONDS).build()
    fun parse(value: JSONObject): List<DiscoveredAccount> {
        val bots = value.optJSONArray("bots") ?: value.optJSONObject("data")?.optJSONArray("bots") ?: return emptyList()
        return (0 until bots.length()).mapNotNull { index ->
            val bot = bots.optJSONObject(index) ?: return@mapNotNull null
            val id = bot.optString("self_id").ifBlank { bot.optString("uin") }.ifBlank { bot.optString("selfId") }
            if (!id.matches(Regex("[0-9]{5,20}"))) return@mapNotNull null
            DiscoveredAccount(id, bot.optString("nickname").ifBlank { bot.optString("name") }.ifBlank { "QQ $id" }, bot.optBoolean("online", true))
        }.distinctBy { it.id }
    }
    suspend fun accounts(config: ProtocolConfig): List<DiscoveredAccount> = withContext(Dispatchers.IO) {
        require(config.kind == ProtocolKind.ICQQ_WEB)
        ProtocolSecurity.validate(config.copy(selfId = config.selfId.ifBlank { "10000" }))
        val request = Request.Builder().url(config.baseUrl.trimEnd('/') + "/api/bots")
        if (config.accessToken.isNotBlank()) request.header("Authorization", "Bearer ${config.accessToken}")
        val call = client.newCall(request.build())
        val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
        try { call.execute().use { response ->
            check(response.isSuccessful) { "读取账号 HTTP ${response.code}，请核对服务地址和访问令牌" }
            val source = response.body?.source() ?: error("服务返回空内容")
            require(!source.request(1_000_001))
            parse(JSONObject(source.readUtf8()))
        } } catch (failure: java.io.IOException) { currentCoroutineContext().ensureActive(); throw failure }
        finally { watcher.cancel() }
    }
}
