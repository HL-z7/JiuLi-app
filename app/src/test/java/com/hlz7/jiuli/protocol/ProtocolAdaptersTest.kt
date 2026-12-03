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
    @Test fun pokeFallsBackOnlyWhenServerDoesNotImplementUnifiedAction() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody("""{"status":"ok","retcode":0}"""))
            server.enqueue(MockResponse().setBody("""{"status":"failed","retcode":100,"message":"rate limit"}"""))
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString(), allowLanHttp = true, selfId = "123456")) {}
            try {
                val room = ChatSession("group:456", "测试群", true)
                assertTrue(adapter.action("poke", room, JSONObject().put("user_id", "789")).isSuccess)
                assertEquals("/send_poke", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                val alternate = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/group_poke", alternate.path)
                val body = JSONObject(alternate.body.readUtf8())
                assertEquals(456L, body.getLong("group_id"))
                assertEquals(789L, body.getLong("user_id"))
                assertTrue(adapter.action("poke", ChatSession("private:789", "测试好友", false), JSONObject()).isFailure)
                assertEquals(3, server.requestCount)
            } finally { adapter.disconnect() }
        }
    }

    @Test fun pokeNoticesUseCorrectPeerAndShowBothParticipants() = runBlocking {
        MockWebServer().use { server ->
            val received = java.util.concurrent.LinkedBlockingQueue<MessageEnvelope>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"post_type":"notice","notice_type":"friend_poke","self_id":123,"user_id":789,"operator_id":123,"target_id":789,"target_name":"小璃","time":1700000000}""")
                    webSocket.send("""{"post_type":"notice","notice_type":"notify","sub_type":"poke","self_id":123,"group_id":456,"user_id":789,"target_id":123,"time":1700000001}""")
                }
            }))
            val adapter = OneBotV11Adapter()
            val config = ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString(),
                eventWebSocketUrl = server.url("/events").toString().replace("http:", "ws:"), selfId = "123", allowLanHttp = true)
            adapter.connect(config) { received.add(it) }
            try {
                val outgoing = requireNotNull(received.poll(5, TimeUnit.SECONDS))
                val incoming = requireNotNull(received.poll(5, TimeUnit.SECONDS))
                assertEquals("private:789", outgoing.sessionId)
                assertTrue(outgoing.isOutgoing)
                assertEquals("我 戳了戳 小璃", outgoing.text)
                assertEquals("group:456", incoming.sessionId)
                assertFalse(incoming.isOutgoing)
                assertEquals("789 戳了戳 我", incoming.text)
            } finally { adapter.disconnect() }
        }
    }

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

    @Test fun icqqPrivatePokeKeepsConversationSeparateFromActorAndReusesHistoryId() = runBlocking {
        MockWebServer().use { server ->
            val received = java.util.concurrent.LinkedBlockingQueue<MessageEnvelope>()
            val poke = """{"is_notice":true,"notice_type":"poke","message_id":"notice_poke_31","user_id":"123","nickname":"my bot","target_id":"789","target_name":"小璃","timestamp":1700000000}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path == "/hl-icqq-web-ws") MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"type":"new_private_message","self_id":"999","privateUserId":"111","message":$poke}""")
                            webSocket.send("""{"type":"new_private_message","selfId":"123","privateUserId":"789","message":$poke}""")
                        }
                    }) else MockResponse().setBody("""{"messages":[$poke]}""")
            }
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(),
                allowLanHttp = true, selfId = "123")) { received.add(it) }
            try {
                val live = requireNotNull(received.poll(5, TimeUnit.SECONDS))
                assertEquals("private:789", live.sessionId)
                assertEquals("123", live.senderId)
                assertTrue(live.isOutgoing)
                assertEquals("我 戳了戳 小璃", live.text)
                assertEquals(live, adapter.getHistory("private:789", false).getOrThrow().single())
            } finally { adapter.disconnect() }
        }
    }

    @Test fun standaloneOneBotNudgeAndMemberNoticesAreNormalized() {
        val nudge = JSONObject("""{"type":"nudge","sender_id":"67","receiver_id":"123","time":1700000000}""")
        val event = requireNotNull(ChatNotices.envelope(nudge, "123"))
        assertEquals("private:67", event.sessionId)
        assertEquals("67 戳了戳 我", event.text)
        assertNull(ChatNotices.envelope(JSONObject("""{"type":"nudge","sender_id":"67","receiver_id":"999"}"""), "123"))
        val member = requireNotNull(ChatNotices.envelope(JSONObject("""{"notice_type":"group_increase","user_id":67,"group_id":456}"""), "123"))
        assertEquals("group:456", member.sessionId)
        assertEquals("67 加入了群聊", member.text)
    }

    @Test fun icqqReactionUpdateIsSeparateFromMessagesAndCountsEachMemberOnce() = runBlocking {
        MockWebServer().use { server ->
            val records = """[{"faceId":76,"userId":"123"},{"faceId":76,"userId":"789"},{"faceId":76,"userId":"789"}]"""
            val received = java.util.concurrent.LinkedBlockingQueue<MessageEnvelope>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/hl-icqq-web-ws" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"type":"message_reaction","groupId":"456","seq":"89","reactions":$records}""")
                        }
                    })
                    "/hl-icqq-web/api/group/reaction" -> {
                        val body = JSONObject(request.body.readUtf8())
                        if (body.optString("seq") == "89" && body.optInt("faceId") == 76 && body.optString("groupId") == "456")
                            MockResponse().setBody("""{"ok":true,"reactions":$records}""")
                        else MockResponse().setResponseCode(400)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(),
                allowLanHttp = true, selfId = "123")) { received.add(it) }
            try {
                val change = requireNotNull(ChatReactions.change(requireNotNull(received.poll(5, TimeUnit.SECONDS))))
                assertEquals("group:456/89", change.key)
                assertEquals(listOf(ChatReaction("76", 2)), change.reactions)
                val result = adapter.action("reaction", ChatSession("group:456", "测试群", true),
                    JSONObject().put("seq", "89").put("face_id", 76))
                assertTrue(result.isSuccess)
            } finally { adapter.disconnect() }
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
