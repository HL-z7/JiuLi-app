package com.hlz7.jiuli.ai

import org.json.JSONArray
import org.json.JSONObject

/** Keep native reasoning blocks and signatures alongside canonical tool calls. */
object AiWire {
    fun request(settings: AiSettings, history: JSONArray, tools: JSONArray): JSONObject {
        val body = JSONObject().put("model", settings.model).put("stream", settings.streaming)
        when (settings.api) {
            AiApi.CHAT -> {
                body.put("messages", JSONArray().apply { history.objects().forEach { row ->
                    put(JSONObject().put("role", row.getString("role")).put("content", row.text("content")).apply {
                        if (row.has("tool_calls")) put("tool_calls", row.getJSONArray("tool_calls"))
                        if (row.has("tool_call_id")) put("tool_call_id", row.getString("tool_call_id"))
                    })
                } }).put(if (settings.endpoint.contains("api.openai.com") || settings.model.startsWith("gpt-5") || settings.model.matches(Regex("^o[134].*"))) "max_completion_tokens" else "max_tokens", settings.maxOutputTokens)
                if (settings.tools && tools.length() > 0) body.put("tools", tools).put("tool_choice", "auto")
                if (settings.streaming) body.put("stream_options", JSONObject().put("include_usage", true))
                if (settings.reasoning != AiReasoning.DEFAULT) body.put("reasoning_effort", settings.reasoning.wire)
            }
            AiApi.RESPONSES -> {
                val input = JSONArray()
                history.objects().forEach { row ->
                    when (row.optString("role")) {
                        "tool" -> input.put(JSONObject().put("type", "function_call_output").put("call_id", row.getString("tool_call_id")).put("output", row.text("content")))
                        "assistant" -> {
                            val native = row.optJSONArray("_provider_items")?.takeIf { row.text("_provider_api") == settings.api.name &&
                                (row.text("_provider_profile").isBlank() || row.text("_provider_profile") == settings.connectionIdentity) }
                            if (native != null) native.objects().forEach(input::put) else {
                                if (row.text("content").isNotBlank()) input.put(JSONObject().put("role", "assistant").put("content", row.text("content")))
                                row.optJSONArray("tool_calls")?.objects()?.forEach { call ->
                                    val fn = call.getJSONObject("function")
                                    input.put(JSONObject().put("type", "function_call").put("call_id", call.getString("id"))
                                        .put("name", fn.getString("name")).put("arguments", fn.getString("arguments")))
                                }
                            }
                        }
                        else -> input.put(JSONObject().put("role", row.getString("role")).put("content", row.text("content")))
                    }
                }
                body.put("input", input).put("store", false).put("max_output_tokens", settings.maxOutputTokens)
                    .put("include", JSONArray().put("reasoning.encrypted_content"))
                if (settings.tools && tools.length() > 0) body.put("tools", JSONArray().apply {
                    tools.objects().forEach { put(JSONObject(it.getJSONObject("function").toString()).put("type", "function")) }
                }).put("tool_choice", "auto")
                if (settings.reasoning != AiReasoning.DEFAULT) body.put("reasoning", JSONObject().put("effort", settings.reasoning.wire).put("summary", "auto"))
            }
            AiApi.ANTHROPIC -> {
                val system = history.objects().filter { it.optString("role") in setOf("system", "developer") }.joinToString("\n\n") { it.text("content") }
                val messages = JSONArray()
                fun append(role: String, blocks: JSONArray) {
                    val last = messages.optJSONObject(messages.length() - 1)
                    if (last?.optString("role") == role) blocks.objects().forEach(last.getJSONArray("content")::put)
                    else messages.put(JSONObject().put("role", role).put("content", blocks))
                }
                history.objects().filter { it.optString("role") !in setOf("system", "developer") }.forEach { row ->
                    val blocks = JSONArray()
                    when (row.optString("role")) {
                        "tool" -> append("user", blocks.put(JSONObject().put("type", "tool_result").put("tool_use_id", row.getString("tool_call_id")).put("content", row.text("content"))))
                        "assistant" -> {
                            val native = row.optJSONArray("_provider_items")?.takeIf { row.text("_provider_api") == settings.api.name &&
                                (row.text("_provider_profile").isBlank() || row.text("_provider_profile") == settings.connectionIdentity) }
                            if (native != null) native.objects().forEach(blocks::put) else {
                                if (row.text("content").isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", row.text("content")))
                                row.optJSONArray("tool_calls")?.objects()?.forEach { call ->
                                    val fn = call.getJSONObject("function")
                                    blocks.put(JSONObject().put("type", "tool_use").put("id", call.getString("id"))
                                        .put("name", fn.getString("name")).put("input", JSONObject(fn.getString("arguments"))))
                                }
                            }
                            if (blocks.length() > 0) append("assistant", blocks)
                        }
                        else -> append("user", blocks.put(JSONObject().put("type", "text").put("text", row.text("content"))))
                    }
                }
                body.put("system", system).put("messages", messages).put("max_tokens", settings.maxOutputTokens)
                if (settings.reasoning == AiReasoning.NONE) body.put("thinking", JSONObject().put("type", "disabled"))
                else if (settings.reasoning != AiReasoning.DEFAULT) {
                    require(settings.maxOutputTokens > 1024) { "Anthropic 思考需要最大输出 Token 大于1024" }
                    val budget = when (settings.reasoning) { AiReasoning.LOW -> 1024; AiReasoning.MEDIUM -> 4096; else -> 8192 }
                    body.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget.coerceAtMost(settings.maxOutputTokens - 1)))
                }
                if (settings.tools && tools.length() > 0) body.put("tools", JSONArray().apply {
                    tools.objects().forEach {
                        val fn = it.getJSONObject("function")
                        put(JSONObject().put("name", fn.getString("name")).put("description", fn.optString("description")).put("input_schema", fn.getJSONObject("parameters")))
                    }
                })
            }
        }
        return body
    }
    fun response(api: AiApi, value: JSONObject): JSONObject {
        require(!value.has("error")) { "模型接口返回错误" }
        if (api == AiApi.CHAT) {
            val choice = value.getJSONArray("choices").getJSONObject(0)
            require(choice.text("finish_reason") != "length") { "回复达到输出上限，请增加最大输出长度" }
            return choice.getJSONObject("message").apply { put("role", "assistant")
                if (text("content").isBlank() && text("refusal").isNotBlank()) put("content", text("refusal"))
                if (!isNull("reasoning_content")) { put("_thinking", getString("reasoning_content")); remove("reasoning_content") }
                value.optJSONObject("usage")?.let { put("_usage", AiUsage.normalize(api, it)) } }
        }
        require(value.text("status") !in setOf("failed", "incomplete") && value.text("stop_reason") != "max_tokens") { "回复没有完整结束，请检查输出长度后重试" }
        val blocks = value.optJSONArray(if (api == AiApi.RESPONSES) "output" else "content") ?: JSONArray()
        val calls = JSONArray(); val text = StringBuilder(); val thinking = StringBuilder()
        blocks.objects().forEach { block ->
            when (block.text("type")) {
                "message" -> block.optJSONArray("content")?.objects()?.forEach { part ->
                    if (part.text("type") == "output_text") text.append(part.text("text"))
                    if (part.text("type") == "refusal") text.append(part.text("refusal"))
                }
                "text" -> text.append(block.text("text"))
                "thinking" -> thinking.append(block.text("thinking"))
                "reasoning" -> block.optJSONArray("summary")?.objects()?.forEach { thinking.append(it.text("text")) }
                "function_call" -> calls.put(call(block.getString("call_id"), block.getString("name"), block.getString("arguments")))
                "tool_use" -> calls.put(call(block.getString("id"), block.getString("name"), block.getJSONObject("input").toString()))
            }
        }
        return JSONObject().put("role", "assistant").put("content", text.toString()).put("_provider_items", blocks).put("_provider_api", api.name).apply {
            value.optJSONObject("usage")?.takeIf { it.length() > 0 }?.let { put("_usage", AiUsage.normalize(api, it)) }
            if (calls.length() > 0) put("tool_calls", calls)
            if (thinking.isNotEmpty()) put("_thinking", thinking.toString())
        }
    }
    internal fun call(id: String, name: String, arguments: String) = JSONObject().put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", name).put("arguments", arguments))
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
internal fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

internal class AiStream(private val api: AiApi, private val onText: (String) -> Unit, private val onThinking: (String) -> Unit) {
    var done = false
        private set
    private val text = StringBuilder()
    private val thinking = StringBuilder()
    private val calls = sortedMapOf<Int, JSONObject>()
    private val items = sortedMapOf<Int, JSONObject>()
    private val inputs = mutableMapOf<Int, StringBuilder>()
    private var finalResponse: JSONObject? = null
    private var lastEmit = 0L
    private var stopReason = ""
    private var usage = JSONObject()
    private var chatFinished = false
    fun consume(raw: String) {
        if (raw == "[DONE]") { done = true; return }
        val value = JSONObject(raw)
        value.optJSONObject("usage")?.let { next -> next.keys().forEach { usage.put(it, next.get(it)) } }
        require(!value.has("error") && value.text("type") !in setOf("error", "response.failed", "response.incomplete")) { "模型流式回复失败或没有完整结束" }
        when (api) {
            AiApi.CHAT -> value.optJSONArray("choices")?.optJSONObject(0)?.let { choice ->
                if (!choice.isNull("finish_reason")) { require(choice.text("finish_reason") != "length") { "回复达到输出上限" }; chatFinished = true }
                choice.optJSONObject("delta")?.let { delta ->
                    text.append(delta.text("content")); thinking.append(delta.text("reasoning_content"))
                    delta.optJSONArray("tool_calls")?.objects()?.forEach { part ->
                        val index = part.getInt("index"); require(index in 0..1023)
                        val call = calls.getOrPut(index) { AiWire.call("", "", "") }
                        call.put("id", call.getString("id") + part.text("id"))
                        part.optJSONObject("function")?.let { fragment ->
                            val fn = call.getJSONObject("function")
                            for (field in listOf("name", "arguments")) fn.put(field, fn.getString(field) + fragment.text(field))
                        }
                    }
                }
            }
            AiApi.RESPONSES -> when (value.text("type")) {
                "response.output_text.delta" -> text.append(value.text("delta"))
                "response.reasoning_summary_text.delta" -> thinking.append(value.text("delta"))
                "response.output_item.added", "response.output_item.done" -> {
                    val index = value.optInt("output_index"); require(index in 0..1023); items[index] = value.getJSONObject("item")
                }
                "response.function_call_arguments.delta" -> {
                    val index = value.optInt("output_index"); require(index in 0..1023)
                    inputs.getOrPut(index) { StringBuilder() }.append(value.text("delta"))
                }
                "response.completed" -> { finalResponse = value.optJSONObject("response"); done = true }
            }
            AiApi.ANTHROPIC -> when (value.text("type")) {
                "message_start" -> value.optJSONObject("message")?.optJSONObject("usage")?.let { next -> next.keys().forEach { usage.put(it, next.get(it)) } }
                "content_block_start" -> { val index = value.getInt("index"); require(index in 0..1023); items[index] = value.getJSONObject("content_block") }
                "content_block_delta" -> {
                    val index = value.getInt("index"); require(index in 0..1023)
                    val delta = value.getJSONObject("delta"); val item = items[index] ?: error("接口缺少内容块起始事件")
                    when (delta.text("type")) {
                        "text_delta" -> { val part = delta.text("text"); text.append(part); item.put("text", item.text("text") + part) }
                        "thinking_delta" -> { val part = delta.text("thinking"); thinking.append(part); item.put("thinking", item.text("thinking") + part) }
                        "signature_delta" -> item.put("signature", item.text("signature") + delta.text("signature"))
                        "input_json_delta" -> inputs.getOrPut(index) { StringBuilder() }.append(delta.text("partial_json"))
                    }
                }
                "message_delta" -> { stopReason = value.optJSONObject("delta")?.text("stop_reason").orEmpty(); require(stopReason != "max_tokens") { "回复达到输出上限" } }
                "message_stop" -> done = true
            }
        }
        val now = System.nanoTime()
        if (now - lastEmit > 50_000_000L) { emit(); lastEmit = now }
    }
    fun finish(): JSONObject {
        check(done || api == AiApi.CHAT && chatFinished) { "模型响应中途断开，请重试" }
        emit()
        if (api == AiApi.CHAT) return JSONObject().put("role", "assistant").put("content", text.toString()).apply {
            if (calls.isNotEmpty()) put("tool_calls", JSONArray(calls.values.toList()))
            if (thinking.isNotEmpty()) put("_thinking", thinking.toString())
            if (usage.length() > 0) put("_usage", AiUsage.normalize(api, usage))
        }
        if (finalResponse != null) return AiWire.response(api, finalResponse!!)
        items.forEach { (index, item) -> inputs[index]?.let { input ->
            if (api == AiApi.ANTHROPIC) item.put("input", JSONObject(input.toString()))
            else if (item.text("arguments").isBlank()) item.put("arguments", input.toString())
        } }
        return AiWire.response(api, JSONObject().put(if (api == AiApi.RESPONSES) "output" else "content", JSONArray(items.values.toList()))
            .put("stop_reason", stopReason).put("usage", usage))
    }
    private fun emit() { onText(text.toString()); onThinking(thinking.toString()) }
}
