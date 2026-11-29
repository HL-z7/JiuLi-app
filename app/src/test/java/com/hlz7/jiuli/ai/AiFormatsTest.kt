package com.hlz7.jiuli.ai

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiFormatsTest {
    @Test fun endpointPathsAndLegacySettingsMigration() {
        AiApi.entries.forEach { api ->
            assertEquals("/v1/${api.path}", AiSettings(endpoint = "https://example.com", api = api).url().encodedPath)
            assertEquals("/gateway/v1/${api.path}", AiSettings(endpoint = "https://example.com/gateway/v1/${api.path}", api = api).url().encodedPath)
            assertEquals("/gateway/v1/models", AiSettings(endpoint = "https://example.com/gateway/v1/${api.path}", api = api).url(true).encodedPath)
        }
        assertEquals(0, AiSettings.read(JSONObject("""{"rounds":8}""")).rounds)
        val settings = AiSettings(permission = AiPermission.FULL, api = AiApi.ANTHROPIC, rounds = 120)
        assertEquals(settings, AiSettings.read(settings.json()))
    }
    @Test fun permissionLevelsHaveDistinctEnforcedCapabilities() {
        val read = AiTools.specs.first { it.name == "read_file" }
        val write = AiTools.specs.first { it.name == "patch_file" }
        val command = AiTools.specs.first { it.name == "run_command" }
        assertTrue(AiPermissions.allowed(AiPermission.READ_ONLY, read))
        assertFalse(AiPermissions.allowed(AiPermission.READ_ONLY, write))
        assertFalse(AiPermissions.allowed(AiPermission.READ_ONLY, command))
        assertFalse(AiPermissions.confirm(AiPermission.WORKSPACE, write))
        assertTrue(AiPermissions.confirm(AiPermission.WORKSPACE, command))
        assertTrue(AiPermissions.confirm(AiPermission.CONFIRM, write))
        assertFalse(AiPermissions.confirm(AiPermission.FULL, command))
    }
    @Test fun responsesToolResultsUseCallIdAndRetainReasoning() {
        val reply = JSONObject("""{"status":"completed","output":[{"type":"reasoning","id":"reason-1","summary":[],"encrypted_content":"opaque"},{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_file","arguments":"{\"path\":\"a\"}"}]}""")
        val normalized = AiWire.response(AiApi.RESPONSES, reply)
        assertEquals("call-1", normalized.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        val history = JSONArray().put(JSONObject("""{"role":"user","content":"inspect"}""")).put(normalized)
            .put(JSONObject("""{"role":"tool","tool_call_id":"call-1","content":"result"}"""))
        val body = AiWire.request(AiSettings(api = AiApi.RESPONSES), history, AiTools.schema())
        val input = body.getJSONArray("input").objects()
        assertTrue(input.any { it.optString("encrypted_content") == "opaque" })
        assertEquals("call-1", input.last().getString("call_id"))
        assertEquals("function_call_output", input.last().getString("type"))
        assertFalse(body.getBoolean("store"))
    }
    @Test fun anthropicToolResultsAndSignedThinkingSurviveContinuation() {
        val reply = JSONObject("""{"content":[{"type":"thinking","thinking":"summary","signature":"signed"},{"type":"tool_use","id":"tool-1","name":"read_file","input":{"path":"a"}}],"stop_reason":"tool_use"}""")
        val normalized = AiWire.response(AiApi.ANTHROPIC, reply)
        val history = JSONArray().put(JSONObject("""{"role":"system","content":"system"}"""))
            .put(JSONObject("""{"role":"user","content":"inspect"}""")).put(normalized)
            .put(JSONObject("""{"role":"tool","tool_call_id":"tool-1","content":"result"}"""))
        val body = AiWire.request(AiSettings(api = AiApi.ANTHROPIC), history, AiTools.schema())
        assertEquals("system", body.getString("system"))
        val messages = body.getJSONArray("messages")
        assertEquals("signed", messages.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("signature"))
        assertEquals("tool-1", messages.getJSONObject(2).getJSONArray("content").getJSONObject(0).getString("tool_use_id"))
        val switched = AiWire.request(AiSettings(api = AiApi.RESPONSES), history, AiTools.schema())
        assertFalse(switched.toString().contains("\"signature\""))
    }
    @Test fun switchingChannelsDoesNotReuseAnotherChannelsThinkingSignature() {
        val first = AiSettings(endpoint = "https://first.example/v1", model = "first-model", api = AiApi.ANTHROPIC)
        val second = first.copy(endpoint = "https://second.example/v1", model = "second-model")
        val response = AiWire.response(AiApi.ANTHROPIC, JSONObject("""{"content":[{"type":"thinking","thinking":"analysis","signature":"private-signature"},{"type":"text","text":"visible"}],"stop_reason":"end_turn"}"""))
            .put("_provider_profile", first.connectionIdentity)
        val same = AiWire.request(first, JSONArray().put(response), AiTools.schema()).toString()
        val other = AiWire.request(second, JSONArray().put(response), AiTools.schema()).toString()
        assertTrue(same.contains("private-signature"))
        assertFalse(other.contains("private-signature"))
        assertTrue(other.contains("visible"))
    }
    @Test fun allThreeProtocolsSendCorrectAuthenticationAndNormalizeReplies() = runBlocking {
        AiApi.entries.forEach { api -> MockWebServer().use { server ->
            val response = when (api) {
                AiApi.CHAT -> """{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""
                AiApi.RESPONSES -> """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}]}"""
                AiApi.ANTHROPIC -> """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""
            }
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(response))
            val settings = AiSettings(server.url("/v1").toString(), "fixture-key", "fixture-model", streaming = false, allowLanHttp = true, api = api)
            assertEquals("ok", AiTransport().complete(settings, JSONArray().put(JSONObject("""{"role":"user","content":"test"}""")), AiTools.schema()) {}.getString("content"))
            val request = server.takeRequest()
            assertEquals("/v1/${api.path}", request.path)
            assertEquals("fixture-key", if (api == AiApi.ANTHROPIC) request.getHeader("x-api-key") else request.getHeader("Authorization")?.removePrefix("Bearer "))
            if (api == AiApi.ANTHROPIC) {
                assertEquals("2023-06-01", request.getHeader("anthropic-version"))
                assertNull(request.getHeader("Authorization"))
            }
        } }
    }
    @Test fun responsesStreamAssemblesArgumentsAndFinalOpaqueItems() {
        val stream = AiStream(AiApi.RESPONSES, {}, {})
        stream.consume("""{"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_file","arguments":""}}""")
        stream.consume("""{"type":"response.function_call_arguments.delta","output_index":0,"delta":"{\"path\":"}""")
        stream.consume("""{"type":"response.function_call_arguments.delta","output_index":0,"delta":"\"a\"}"}""")
        stream.consume("""{"type":"response.completed"}""")
        val call = stream.finish().getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call-1", call.getString("id"))
        assertEquals("a", JSONObject(call.getJSONObject("function").getString("arguments")).getString("path"))
    }
    @Test fun anthropicStreamAssemblesToolJsonAndThinkingSignature() {
        var thought = ""
        val stream = AiStream(AiApi.ANTHROPIC, {}, { thought = it })
        stream.consume("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""")
        stream.consume("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"inspect"}}""")
        stream.consume("""{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"signature"}}""")
        stream.consume("""{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"call","name":"read_file","input":{}}}""")
        stream.consume("""{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"a\"}"}}""")
        stream.consume("""{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""")
        stream.consume("""{"type":"message_stop"}""")
        val result = stream.finish()
        assertEquals("inspect", thought)
        assertEquals("signature", result.getJSONArray("_provider_items").getJSONObject(0).getString("signature"))
        assertEquals("a", JSONObject(result.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments")).getString("path"))
    }
    @Test fun unfinishedOrTruncatedStreamsNeverProduceExecutableCalls() {
        val stream = AiStream(AiApi.RESPONSES, {}, {})
        stream.consume("""{"type":"response.function_call_arguments.delta","output_index":0,"delta":"{\"path\":"}""")
        assertTrue(runCatching { stream.finish() }.isFailure)
        assertTrue(runCatching { stream.consume("""{"type":"response.incomplete"}""") }.isFailure)
    }
    @Test fun nativeStreamingTransportReadsSseRecords(): Unit = runBlocking {
        for (api in listOf(AiApi.RESPONSES, AiApi.ANTHROPIC)) MockWebServer().use { server ->
            val events = if (api == AiApi.RESPONSES) listOf(
                """{"type":"response.output_text.delta","delta":"测试"}""",
                """{"type":"response.completed","response":{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"测试"}]}]}}""")
            else listOf("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"测试"}}""",
                """{"type":"message_stop"}""")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(events.joinToString("") { "data: $it\n\n" }))
            var displayed = ""
            val result = AiTransport().complete(AiSettings(server.url("/v1").toString(), model = "fixture", allowLanHttp = true, api = api), JSONArray(), AiTools.schema()) { displayed = it }
            assertEquals("测试", displayed); assertEquals("测试", result.getString("content"))
        }
    }
    @Test fun customHeadersCannotOverrideCredentials() {
        for (header in listOf("Authorization", "X-Api-Key", "Cookie", "Host", "Content-Length"))
            assertTrue(runCatching { AiSettings(headers = JSONObject().put(header, "bad").toString()).customHeaders() }.isFailure)
        assertEquals("fixture", AiSettings(headers = """{"X-Client":"fixture"}""").customHeaders()["X-Client"])
    }
    @Test fun applyingPresetsNeverCarriesKeysToAnotherService() {
        val original = AiSettings(endpoint = "https://private.example/v1", key = "old-key", model = "old-model", headers = """{"X-Private":"private"}""", permission = AiPermission.READ_ONLY)
        AiProviderPreset.all.forEach { preset ->
            val applied = preset.apply(original)
            assertEquals("", applied.key)
            assertEquals("{}", applied.headers)
            assertEquals("", applied.model)
            assertEquals(AiPermission.READ_ONLY, applied.permission)
        }
    }
    @Test fun automaticModelChoiceSkipsNonChatModels() {
        assertEquals("deepseek-chat", suggestChatModel(listOf("text-embedding", "deepseek-chat", "gpt-image-1")))
        assertEquals("claude-sonnet-compatible", suggestChatModel(listOf("whisper-1", "claude-sonnet-compatible")))
        assertEquals("", suggestChatModel(listOf("text-embedding", "gpt-image-1", "tts-1")))
    }
    @Test fun anthropicCompatibleGatewaysCanUseBearerAndErrorsRedactKeys(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid fixture-secret"}}"""))
            val failure = runCatching { AiTransport().models(AiSettings(server.url("/v1").toString(), "fixture-secret", "fixture",
                allowLanHttp = true, api = AiApi.ANTHROPIC, auth = AiAuth.BEARER)) }
            assertTrue(failure.isFailure)
            assertFalse(failure.exceptionOrNull()!!.message.orEmpty().contains("fixture-secret"))
            val request = server.takeRequest()
            assertEquals("Bearer fixture-secret", request.getHeader("Authorization"))
            assertNull(request.getHeader("x-api-key"))
        }
    }
    @Test fun invalidKeysFailBeforeCreatingHttpHeaders(): Unit = runBlocking {
        MockWebServer().use { server ->
            for (key in listOf("fixture-secret\nbad", "中文fixture-secret")) {
                val result = runCatching { AiTransport().models(AiSettings(server.url("/v1").toString(), key = key, allowLanHttp = true)) }
                assertTrue(result.isFailure)
                assertFalse(result.exceptionOrNull()!!.message.orEmpty().contains("fixture-secret"))
            }
            assertEquals(0, server.requestCount)
        }
    }
    @Test fun malformedProviderPayloadDoesNotExposeAuthenticationInParserErrors(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":"fixture-private-key"}"""))
            val result = runCatching { AiTransport().models(AiSettings(server.url("/v1").toString(), key = "fixture-private-key", allowLanHttp = true)) }
            assertTrue(result.isFailure)
            assertFalse(result.exceptionOrNull()!!.message.orEmpty().contains("fixture-private-key"))
        }
    }
}
