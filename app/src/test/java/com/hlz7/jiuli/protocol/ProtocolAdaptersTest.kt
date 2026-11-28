package com.hlz7.jiuli.protocol

import kotlinx.coroutines.runBlocking
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProtocolAdaptersTest {
    @Test fun icqqHistoryPreviewUsesStructuredMediaInsteadOfRawFileHashes() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path == "/hl-icqq-web-ws") MockResponse().withWebSocketUpgrade(object : WebSocketListener() {})
                    else MockResponse().setBody("""{"messages":[{"message_id":"1","user_id":"789","nickname":"Tester","time":1700000000,"raw_message":"{image:private-file-hash}","message":[{"type":"image","file":"private-file-hash"}]}]}""")
            }
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(),
                allowLanHttp = true, selfId = "123")) {}
            assertEquals("[图片]", adapter.getHistory("group:456", true).getOrThrow().single().text)
            adapter.disconnect()
        }
    }
    @Test fun oneBotSendsTextAsStandardArrayWithoutCqInjection() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{\"status\":\"ok\",\"retcode\":0,\"data\":{\"message_id\":123}}"))
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ONEBOT_V11, server.url("/").toString(), allowLanHttp = true, selfId = "123456")) {}
            val sendResult = adapter.sendMessage("private:456", false, "你好[CQ:at,qq=all]")
            assertTrue("${sendResult.exceptionOrNull()?.javaClass?.name}: ${sendResult.exceptionOrNull()?.stackTraceToString()}", sendResult.isSuccess)
            val request = server.takeRequest()
            assertEquals("/send_private_msg", request.path)
            val body = JSONObject(request.body.readUtf8())
            assertEquals(456L, body.getLong("user_id"))
            assertTrue(body.get("user_id") is Number)
            assertEquals("你好[CQ:at,qq=all]", body.getJSONArray("message").getJSONObject(0).getJSONObject("data").getString("text"))
            adapter.disconnect()
        }
    }
    @Test fun oneBotApiFailureIsNotAnEmptySessionList() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{\"status\":\"failed\",\"retcode\":100}"))
            server.enqueue(MockResponse().setBody("{\"status\":\"ok\",\"retcode\":0,\"data\":[]}"))
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString(), allowLanHttp = true, selfId = "123456")) {}
            assertTrue(adapter.getSessions().isFailure)
            repeat(2) {
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertTrue(request.path == "/get_group_list" || request.path == "/get_friend_list")
                assertEquals("{}", request.body.readUtf8())
            }
            adapter.disconnect()
        }
    }
    @Test fun oneBotReceivesAndDeduplicatesWebSocketEvents() = runBlocking {
        MockWebServer().use { server ->
            val latch = CountDownLatch(1)
            var received: MessageEnvelope? = null
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("{\"post_type\":\"message\",\"message_type\":\"group\",\"self_id\":999,\"group_id\":111,\"user_id\":222,\"message_id\":2,\"time\":1700000000,\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"wrong account\"}}]}")
                    webSocket.send("{\"post_type\":\"message\",\"message_type\":\"group\",\"self_id\":123456,\"group_id\":456,\"user_id\":789,\"message_id\":1,\"time\":1700000000,\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"你好\"}}]}")
                }
            }))
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString(), server.url("/events").toString().replace("http:", "ws:"), allowLanHttp = true, selfId = "123456")) {
                received = it; latch.countDown()
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals("group:456", received?.sessionId)
            assertEquals("你好", received?.text)
            assertEquals(1700000000000L, received?.timestamp)
            adapter.disconnect()
        }
    }
    @Test fun oneBotOutgoingPrivateEventUsesTargetForConversation() = runBlocking {
        MockWebServer().use { server ->
            val latch = CountDownLatch(1)
            var received: MessageEnvelope? = null
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("{\"post_type\":\"message_sent\",\"message_type\":\"private\",\"self_id\":123456,\"target_id\":9876,\"user_id\":123456,\"message_id\":88,\"time\":1700000000,\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"sent\"}}]}")
                }
            }))
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ONEBOT_V11, server.url("/").toString(),
                eventWebSocketUrl = server.url("/events").toString().replace("http:", "ws:"),
                allowLanHttp = true, selfId = "123456")) { received = it; latch.countDown() }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals("private:9876", received?.sessionId)
            assertEquals("123456", received?.senderId)
            assertTrue(received?.isOutgoing == true)
            adapter.disconnect()
        }
    }

    @Test fun icqqReceivesFlatMessageSegmentsForConfiguredAccount() = runBlocking {
        MockWebServer().use { server ->
            val latch = CountDownLatch(1)
            var received: MessageEnvelope? = null
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("{\"type\":\"new_message\",\"selfId\":\"123456\",\"groupId\":\"678\",\"message\":{\"message_id\":\"90\",\"user_id\":\"789\",\"nickname\":\"sender\",\"message\":[{\"type\":\"text\",\"text\":\"flat text\"}]}}")
                }
            }))
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(),
                selfId = "123456", allowLanHttp = true)) { received = it; latch.countDown() }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals("group:678", received?.sessionId)
            assertEquals("flat text", received?.text)
            adapter.disconnect()
        }
    }

    @Test fun icqqSendsFlatSegmentsAndHonorsFailure() = runBlocking {
        MockWebServer().use { server ->
            val api = CountDownLatch(1)
            var sent: RecordedRequest? = null
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/hl-icqq-web-ws") return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {})
                    sent = request; api.countDown()
                    return MockResponse().setBody("{\"success\":false,\"error\":\"offline\"}")
                }
            }
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(), accessToken = "secret", allowLanHttp = true, selfId = "123456")) {}
            assertTrue(adapter.sendMessage("group:789", true, "你好").isFailure)
            assertTrue(api.await(5, TimeUnit.SECONDS))
            assertEquals("/hl-icqq-web/api/bot/123456/group/789/send", sent?.path)
            assertEquals("Bearer secret", sent?.getHeader("Authorization"))
            assertEquals("你好", JSONObject(sent!!.body.readUtf8()).getJSONArray("segments").getJSONObject(0).optString("text"))
            adapter.disconnect()
        }
    }
}
