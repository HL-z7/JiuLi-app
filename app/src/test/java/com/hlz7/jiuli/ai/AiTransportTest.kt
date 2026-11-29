package com.hlz7.jiuli.ai

import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class AiTransportTest {
    @Test fun endpointNormalizationAndPlaintextScope() {
        assertEquals("https://example.com/v1/chat/completions", AiSettings(endpoint = "https://example.com/v1/").url().toString())
        assertEquals("https://example.com/v1/models", AiSettings(endpoint = "https://example.com/v1/chat/completions").url(true).toString())
        for (endpoint in listOf("http://public.example/v1", "https://user:secret@example.com/v1", "https://example.com/v1?token=abc"))
            assertTrue(runCatching { AiSettings(endpoint = endpoint, allowLanHttp = true).url() }.isFailure)
        assertTrue(runCatching { AiSettings(endpoint = "http://127.0.0.1:8000/v1").url() }.isFailure)
        assertEquals("127.0.0.1", AiSettings(endpoint = "http://127.0.0.1:8000/v1", allowLanHttp = true).url().host)
    }
    @Test fun nonStreamingRequestsKeepToolCallPairsAndUseConfiguredModel() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"choices":[{"message":{"role":"assistant","content":"诊断完成"}}]}"""))
            val settings = AiSettings(server.url("/v1").toString(), "fixture-key", "fixture-model", streaming = false, allowLanHttp = true)
            val history = JSONArray().put(JSONObject().put("role", "user").put("content", "检查配置"))
            val result = AiTransport().complete(settings, history, AiTools.schema()) {}
            assertEquals("诊断完成", result.getString("content"))
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.path)
            assertEquals("Bearer fixture-key", request.getHeader("Authorization"))
            val body = JSONObject(request.body.readUtf8())
            assertEquals("fixture-model", body.getString("model"))
            assertTrue(body.getJSONArray("tools").length() >= 15)
        }
    }
    @Test fun streamingTextAndFragmentedToolArgumentsAreReassembled() = runBlocking {
        MockWebServer().use { server ->
            val fragments = listOf(
                """{"choices":[{"delta":{"content":"先检查","tool_calls":[{"index":0,"id":"call-1","function":{"name":"read_file","arguments":"{\"path\":"}}]}}]}""",
                """{"choices":[{"delta":{"content":"文件","tool_calls":[{"index":0,"function":{"arguments":"\"config/bot.yaml\"}"}}]}}]}""",
                """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(fragments.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n"))
            val settings = AiSettings(server.url("/v1").toString(), model = "fixture", allowLanHttp = true)
            var displayed = ""
            val result = AiTransport().complete(settings, JSONArray(), AiTools.schema()) { displayed = it }
            assertEquals("先检查文件", displayed)
            val call = result.getJSONArray("tool_calls").getJSONObject(0)
            assertEquals("call-1", call.getString("id"))
            assertEquals("config/bot.yaml", JSONObject(call.getJSONObject("function").getString("arguments")).getString("path"))
        }
    }
    @Test fun cancellationClosesBlockedNetworkReadPromptly(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch(Dispatchers.IO) { AiTransport().complete(AiSettings(server.url("/v1").toString(), model = "fixture", allowLanHttp = true), JSONArray(), JSONArray()) {} }
            withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
            withTimeout(3000) { job.cancelAndJoin() }
        }
    }
    @Test fun httpRedirectDoesNotForwardKey() = runBlocking {
        MockWebServer().use { source -> MockWebServer().use { destination ->
            source.enqueue(MockResponse().setResponseCode(302).setHeader("Location", destination.url("/steal")))
            val failure = runCatching { AiTransport().models(AiSettings(source.url("/v1").toString(), key = "fixture-secret", allowLanHttp = true)) }
            assertTrue(failure.isFailure)
            assertEquals(0, destination.requestCount)
            assertFalse(failure.exceptionOrNull()!!.message.orEmpty().contains("fixture-secret"))
        } }
    }
    @Test fun historyBudgetDropsWholeTurnsWithoutBreakingToolPairs() {
        val source = JSONArray()
        source.put(JSONObject("""{"role":"user","content":"old"}"""))
        source.put(JSONObject("""{"role":"assistant","tool_calls":[{"id":"old-call"}]}"""))
        source.put(JSONObject("""{"role":"tool","tool_call_id":"old-call","content":"old result"}"""))
        source.put(JSONObject("""{"role":"user","content":"new"}"""))
        source.put(JSONObject("""{"role":"assistant","tool_calls":[{"id":"new-call"}]}"""))
        source.put(JSONObject("""{"role":"tool","tool_call_id":"new-call","content":"new result"}"""))
        val bounded = AiHistory.bounded(source, 10)
        assertEquals(3, bounded.length())
        assertEquals("new", bounded.getJSONObject(0).getString("content"))
        assertEquals("new-call", bounded.getJSONObject(2).getString("tool_call_id"))
    }
    @Test fun knowledgeAndToolRoutesAreComplete() {
        assertEquals(AiKnowledge.nodes.size, AiKnowledge.nodes.map { it.id }.distinct().size)
        assertTrue(AiKnowledge.search("数据库").contains("只读"))
        assertTrue(AiKnowledge.search("终端没有反应").contains("stdin"))
        assertTrue(AiKnowledge.tree().contains("terminal"))
        val readOnly = AiTools.schema(AiPermission.READ_ONLY).objects().map { it.getJSONObject("function").getString("name") }
        assertTrue("read_file" in readOnly && "run_command" !in readOnly && "write_file" !in readOnly)
    }
}
