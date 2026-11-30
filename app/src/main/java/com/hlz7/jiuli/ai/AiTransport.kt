package com.hlz7.jiuli.ai

import com.hlz7.jiuli.runtime.LogRedactor
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class AiTransport(private val http: OkHttpClient = OkHttpClient.Builder().followRedirects(false)
    .followSslRedirects(false).connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
    .callTimeout(300, TimeUnit.SECONDS).build()) {
    suspend fun models(settings: AiSettings): List<String> = exchange(settings, null, true) { response ->
        val source = response.body?.source() ?: error("接口返回空响应")
        require(!source.request(2_000_001)) { "模型列表超过2MB" }
        JSONObject(source.readUtf8()).getJSONArray("data").objects().map { it.getString("id") }.distinct().sorted().take(1000)
    }
    suspend fun complete(settings: AiSettings, messages: JSONArray, tools: JSONArray,
        onThinking: (String) -> Unit = {}, onText: (String) -> Unit): JSONObject {
        val started = System.nanoTime()
        return exchange(settings, AiWire.request(settings, messages, tools)) { response ->
            val source = response.body?.source() ?: error("接口返回空响应")
            if (!settings.streaming || response.header("Content-Type").orEmpty().contains("application/json")) {
                require(!source.request(2_000_001)) { "AI 回复超过2MB" }
                AiWire.response(settings.api, JSONObject(source.readUtf8())).also {
                    it.put("_durationMs", (System.nanoTime() - started) / 1_000_000)
                    it.put("_provider_profile", settings.connectionIdentity); onText(it.text("content")); onThinking(it.text("_thinking"))
                }
            } else {
                val stream = AiStream(settings.api, onText, onThinking)
                var event = StringBuilder()
                var received = 0L
                fun consume() { if (event.isNotBlank()) stream.consume(event.toString().trim()); event = StringBuilder() }
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    received += line.length
                    require(received <= 4_000_000) { "AI 流式回复超过4MB" }
                    if (line.isEmpty()) consume() else if (line.startsWith("data:")) {
                        if (event.isNotEmpty()) event.append('\n')
                        event.append(line.removePrefix("data:").trimStart())
                    }
                    require(event.length <= 2_000_000)
                    if (stream.done) break
                }
                consume(); stream.finish().put("_provider_profile", settings.connectionIdentity)
                    .put("_durationMs", (System.nanoTime() - started) / 1_000_000)
            }
        }
    }
    private suspend fun <T> exchange(settings: AiSettings, body: JSONObject?, models: Boolean = false,
        parse: suspend (okhttp3.Response) -> T): T = withContext(Dispatchers.IO) {
        settings.validateKey()
        val builder = Request.Builder().url(settings.url(models)).header("Accept", if (settings.streaming && !models) "text/event-stream" else "application/json")
        if (settings.api == AiApi.ANTHROPIC) builder.header("anthropic-version", "2023-06-01")
        val auth = if (settings.auth == AiAuth.AUTO) (if (settings.api == AiApi.ANTHROPIC) AiAuth.API_KEY else AiAuth.BEARER) else settings.auth
        if (settings.key.isNotBlank()) when (auth) {
            AiAuth.BEARER -> builder.header("Authorization", "Bearer ${settings.key}")
            AiAuth.API_KEY -> builder.header("x-api-key", settings.key)
            else -> Unit
        }
        settings.customHeaders().forEach { (name, value) -> builder.header(name, value) }
        if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
        val call = http.newCall(builder.build())
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val detail = runCatching { JSONObject(response.peekBody(4096).string()).optJSONObject("error")?.optString("message").orEmpty() }.getOrDefault("")
                    error("接口 HTTP ${response.code}：${redact(settings, detail).take(350).ifBlank { "请检查地址、格式、模型和凭据" }}")
                }
                parse(response)
            }
        } catch (failure: java.io.IOException) {
            currentCoroutineContext().ensureActive()
            throw IllegalStateException(redact(settings, failure.message.orEmpty()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            throw IllegalStateException(redact(settings, failure.message ?: "接口响应无效").take(1200))
        } finally { watcher.cancel() }
    }
    private fun redact(settings: AiSettings, value: String): String {
        var result = LogRedactor.clean(value)
        (listOf(settings.key) + settings.customHeaders().values).filter { it.isNotBlank() }.forEach { result = result.replace(it, "[已隐藏]") }
        return result
    }
}
