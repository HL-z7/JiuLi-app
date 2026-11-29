package com.hlz7.jiuli.ai

import com.hlz7.jiuli.runtime.LogRedactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** OpenAI-compatible wire protocol, including streamed function argument fragments.
 * No SDK, framework process or protocol connection is needed. Never forward auth on redirects. */
class AiTransport(private val http: OkHttpClient = OkHttpClient.Builder().followRedirects(false)
    .followSslRedirects(false).connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
    .callTimeout(180, TimeUnit.SECONDS).build()) {
    suspend fun models(settings: AiSettings): List<String> = request(settings, null, true) { text ->
        val data = JSONObject(text).getJSONArray("data")
        (0 until data.length()).map { data.getJSONObject(it).getString("id") }.sorted().take(500)
    }

    suspend fun complete(settings: AiSettings, messages: JSONArray, tools: JSONArray, onText: (String) -> Unit): JSONObject {
        val body = JSONObject().put("model", settings.model).put("messages", messages).put("stream", settings.streaming)
        if (settings.tools) body.put("tools", tools).put("tool_choice", "auto")
        return exchange(settings, body) { response ->
            val source = response.body?.source() ?: error("接口返回空响应")
            if (!settings.streaming || response.header("Content-Type").orEmpty().contains("application/json")) {
                require(!source.request(2_000_001)) { "AI 响应超过 2 MB" }
                val json = JSONObject(source.readUtf8())
                require(!json.has("error")) { "AI 接口返回错误，请检查模型和工具调用支持情况" }
                val message = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                onText(message.optString("content").takeUnless { it == "null" }.orEmpty())
                message
            } else {
                val text = StringBuilder()
                val calls = sortedMapOf<Int, JSONObject>()
                var bytes = 0L
                var finished = false
                var emitted = 0L
                var event = StringBuilder()
                fun consume() {
                    val raw = event.toString().trim(); event = StringBuilder()
                    if (raw.isEmpty()) return
                    if (raw == "[DONE]") { finished = true; return }
                    val item = JSONObject(raw)
                    require(!item.has("error")) { "AI 流式接口返回错误" }
                    val choice = item.optJSONArray("choices")?.optJSONObject(0) ?: return
                    if (!choice.isNull("finish_reason") && choice.optString("finish_reason").isNotBlank()) finished = true
                    val delta = choice.optJSONObject("delta") ?: return
                    if (!delta.isNull("content")) text.append(delta.optString("content"))
                    val changes = delta.optJSONArray("tool_calls") ?: JSONArray()
                    for (i in 0 until changes.length()) {
                        val part = changes.getJSONObject(i)
                        val index = part.getInt("index")
                        require(index in 0..7) { "单轮工具调用超过 8 个" }
                        val target = calls.getOrPut(index) { JSONObject().put("id", "").put("type", "function")
                            .put("function", JSONObject().put("name", "").put("arguments", "")) }
                        if (!part.isNull("id")) target.put("id", target.getString("id") + part.getString("id"))
                        part.optJSONObject("function")?.let { fragment ->
                            val fn = target.getJSONObject("function")
                            for (field in listOf("name", "arguments")) if (!fragment.isNull(field))
                                fn.put(field, fn.getString(field) + fragment.getString(field))
                        }
                    }
                }
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8LineStrict(512_000)
                    bytes += line.length
                    require(bytes <= 2_000_000) { "AI 响应超过 2 MB" }
                    if (line.isEmpty()) consume()
                    else if (line.startsWith("data:")) {
                        if (event.isNotEmpty()) event.append('\n')
                        event.append(line.removePrefix("data:").trimStart())
                    }
                    val now = System.nanoTime()
                    if (now - emitted > 50_000_000L) { onText(text.toString()); emitted = now }
                    if (finished && event.isEmpty()) break
                }
                if (event.isNotEmpty()) consume()
                check(finished) { "AI 响应中途断开，请重试" }
                onText(text.toString())
                JSONObject().put("role", "assistant").put("content", text.toString()).apply {
                    if (calls.isNotEmpty()) put("tool_calls", JSONArray().apply { calls.values.forEach(::put) })
                }
            }
        }
    }

    private suspend fun <T> request(settings: AiSettings, body: JSONObject?, models: Boolean, parse: (String) -> T): T =
        exchange(settings, body, models) { response ->
            val source = response.body?.source() ?: error("接口返回空响应")
            require(!source.request(2_000_001)) { "响应超过 2 MB" }
            parse(source.readUtf8())
        }

    private suspend fun <T> exchange(settings: AiSettings, body: JSONObject?, models: Boolean = false,
        parse: suspend (okhttp3.Response) -> T): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(settings.url(models)).header("Accept", if (settings.streaming && !models) "text/event-stream" else "application/json")
        if (settings.key.isNotBlank()) request.header("Authorization", "Bearer ${settings.key}")
        if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
        val call = http.newCall(request.build())
        val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
        try {
            call.execute().use { response ->
                check(response.isSuccessful) { "AI 接口 HTTP ${response.code}，请检查地址、模型、密钥和接口权限" }
                parse(response)
            }
        } catch (failure: java.io.IOException) {
            currentCoroutineContext().ensureActive()
            throw IllegalStateException(LogRedactor.clean(failure.message.orEmpty()).replace(settings.key.ifBlank { "\u0000" }, "[已隐藏]"), failure)
        } finally { watcher.cancel() }
    }
}
