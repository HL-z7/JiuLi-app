package com.hlz7.jiuli.ai

import org.json.JSONArray
import org.json.JSONObject

object AiUsage {
    fun normalize(api: AiApi, usage: JSONObject): JSONObject {
        val input = when (api) {
            AiApi.CHAT -> usage.optLong("prompt_tokens", -1)
            AiApi.RESPONSES -> usage.optLong("input_tokens", -1)
            AiApi.ANTHROPIC -> usage.optLong("input_tokens", -1).let { if (it < 0) -1 else it +
                usage.optLong("cache_read_input_tokens") + usage.optLong("cache_creation_input_tokens") }
        }
        val cached = when (api) {
            AiApi.CHAT -> usage.optJSONObject("prompt_tokens_details")?.optLong("cached_tokens", -1)
                ?: usage.optLong("prompt_cache_hit_tokens", -1)
            AiApi.RESPONSES -> usage.optJSONObject("input_tokens_details")?.optLong("cached_tokens", -1) ?: -1
            AiApi.ANTHROPIC -> usage.optLong("cache_read_input_tokens", -1)
        }
        val output = usage.optLong(if (api == AiApi.CHAT) "completion_tokens" else "output_tokens", -1)
        return JSONObject().put("input", input).put("output", output).put("cached", cached)
            .put("reasoning", usage.optJSONObject("output_tokens_details")?.optLong("reasoning_tokens")
                ?: usage.optJSONObject("completion_tokens_details")?.optLong("reasoning_tokens") ?: 0)
    }

    data class Summary(val calls: Int, val turns: Int, val tools: Int, val characters: Int,
        val input: Long, val output: Long, val cached: Long, val cacheInput: Long, val elapsedMs: Long,
        val lastInput: Long, val requests: Int) {
        val cacheRate: Double? get() = if (cacheInput > 0) cached.toDouble() * 100 / cacheInput else null
        val tokensPerSecond: Double? get() = if (elapsedMs > 0 && output > 0) output * 1000.0 / elapsedMs else null
    }

    fun summarize(messages: JSONArray): Summary {
        var calls = 0; var turns = 0; var tools = 0; var characters = 0
        var input = 0L; var output = 0L; var cached = 0L; var cacheInput = 0L; var elapsed = 0L
        var lastInput = -1L; var requests = 0
        messages.objects().forEach { row ->
            characters += row.text("content").length
            when (row.text("role")) { "user" -> turns++; "tool" -> tools++; "assistant" -> {
                calls++
                row.optJSONObject("_usage")?.let { use ->
                    requests++
                    val inTokens = use.optLong("input", -1); val outTokens = use.optLong("output", -1)
                    lastInput = inTokens
                    if (inTokens >= 0) input += inTokens
                    if (outTokens >= 0) { output += outTokens; elapsed += row.optLong("_durationMs") }
                    if (inTokens > 0 && use.optLong("cached", -1) >= 0) { cached += use.optLong("cached"); cacheInput += inTokens }
                }
            } }
        }
        return Summary(calls, turns, tools, characters, input, output, cached, cacheInput, elapsed, lastInput, requests)
    }
}
