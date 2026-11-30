package com.hlz7.jiuli.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiUsageTest {
    @Test fun nonStreamingThroughputIncludesGenerationWaitBeforeHeaders() = kotlinx.coroutines.runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.start()
        try {
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeadersDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"role":"assistant","content":"done"},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":10}}"""))
            val settings = AiSettings(endpoint = server.url("/v1").toString(), model = "fixture", allowLanHttp = true, streaming = false)
            val result = AiTransport().complete(settings, JSONArray().put(JSONObject("""{"role":"user","content":"test"}""")), JSONArray(), onText = {})
            assertTrue(result.getLong("_durationMs") >= 250)
            assertTrue(AiUsage.summarize(JSONArray().put(result)).tokensPerSecond!! <= 40)
        } finally { server.shutdown() }
    }
    @Test fun chatKeepsTrailingUsageAfterFinishReason() {
        val stream = AiStream(AiApi.CHAT, {}, {})
        stream.consume("""{"choices":[{"delta":{"content":"answer"},"finish_reason":null}]}""")
        stream.consume("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
        assertFalse(stream.done)
        stream.consume("""{"choices":[],"usage":{"prompt_tokens":1000,"completion_tokens":100,"prompt_tokens_details":{"cached_tokens":800}}}""")
        stream.consume("[DONE]")
        val response = stream.finish().put("_durationMs", 2000)
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "问题")).put(response)
        val summary = AiUsage.summarize(messages)
        assertEquals(80.0, summary.cacheRate!!, .001)
        assertEquals(50.0, summary.tokensPerSecond!!, .001)
        assertEquals(1000, summary.lastInput)
    }
    @Test fun anthropicCacheUsageIsPartOfTotalInput() {
        val usage = AiUsage.normalize(AiApi.ANTHROPIC, JSONObject("""{"input_tokens":20,"cache_read_input_tokens":80,"cache_creation_input_tokens":100,"output_tokens":10}"""))
        assertEquals(200, usage.getInt("input"))
        assertEquals(80, usage.getInt("cached"))
        val stream = AiStream(AiApi.ANTHROPIC, {}, {})
        stream.consume("""{"type":"message_start","message":{"usage":{"input_tokens":20,"cache_read_input_tokens":80,"cache_creation_input_tokens":100}}}""")
        stream.consume("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
        stream.consume("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"ok"}}""")
        stream.consume("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":10}}""")
        stream.consume("""{"type":"message_stop"}""")
        assertEquals(200, stream.finish().getJSONObject("_usage").getInt("input"))
    }
    @Test fun missingCacheUsageIsUnknownRatherThanZeroPercent() {
        val usage = AiUsage.normalize(AiApi.CHAT, JSONObject("""{"prompt_tokens":100,"completion_tokens":10}"""))
        val messages = JSONArray().put(JSONObject().put("role", "assistant").put("_usage", usage).put("_durationMs", 1000))
        assertNull(AiUsage.summarize(messages).cacheRate)
    }
    @Test fun reasoningFollowsSelectedWireFormatAndDefaultsStayCompatible() {
        for (api in AiApi.entries) {
            val base = AiSettings(api = api, maxOutputTokens = 16_384)
            val default = AiWire.request(base, JSONArray().put(JSONObject("""{"role":"user","content":"test"}""")), JSONArray())
            assertFalse(default.has("reasoning"))
            assertFalse(default.has("thinking"))
            assertFalse(default.has("reasoning_effort"))
            val high = AiWire.request(base.copy(reasoning = AiReasoning.HIGH), JSONArray().put(JSONObject("""{"role":"user","content":"test"}""")), JSONArray())
            when (api) {
                AiApi.CHAT -> assertEquals("high", high.getString("reasoning_effort"))
                AiApi.RESPONSES -> assertEquals("high", high.getJSONObject("reasoning").getString("effort"))
                AiApi.ANTHROPIC -> assertEquals(8192, high.getJSONObject("thinking").getInt("budget_tokens"))
            }
        }
    }
    @Test fun providerModelCacheSurvivesSerialization() {
        val provider = AiProvider(label = "自定义供应商", settings = AiSettings(reasoning = AiReasoning.MEDIUM), models = listOf("one", "two"))
        assertEquals(provider, AiProvider.read(provider.json()))
    }
}
