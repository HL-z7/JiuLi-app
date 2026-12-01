package com.hlz7.jiuli.protocol

import com.hlz7.jiuli.runtime.PluginCatalog
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class RichMessagesTest {
    @Test fun nestedLongMessageKeepsResourceAndActualImageCandidates() {
        val part = MessageContent.parse(JSONArray("""[{"type":"long_msg","resid":"cq-res","data":{"text":"preview"}}]""")).single()
        assertEquals("cq-res", part.resourceId)
        val response = JSONObject("""{"messages":[{"data":{"message":[{"type":"image","data":{"url":"https://qq.invalid/expired","file":{"url":"https://qq.invalid/live","file":"file:///tmp/p.png"}}}]}}]}""")
        val node = MessageContent.expandedNodes(response).getJSONObject(0)
        val image = MessageContent.parse(MessageContent.nodeParts(node)).single()
        assertEquals(listOf("https://qq.invalid/expired", "https://qq.invalid/live", "file:///tmp/p.png"), ChatMedia.imageCandidates(image))
        assertEquals("AAA=", ChatMedia.inlineImage("data:image/png;base64,AAA="))
        assertNull(ChatMedia.inlineImage("data:text/html;base64,AAA="))
    }
    @Test fun longMessageUsesDedicatedIcqqRouteAndOneBotForwardLookup() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    if (request.path?.endsWith("-ws") == true) MockResponse().withWebSocketUpgrade(object : okhttp3.WebSocketListener() {})
                    else MockResponse().setBody("""{"status":"ok","retcode":0,"messages":[],"data":{"messages":[]}}""")
            }
            val panel = IcqqWebAdapter()
            panel.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(), selfId = "123", allowLanHttp = true)) {}
            assertEquals("/hl-icqq-web-ws", server.takeRequest(5, TimeUnit.SECONDS)?.path)
            assertTrue(panel.action("longMessage", null, JSONObject().put("id", "archive")).isSuccess)
            assertEquals("/hl-icqq-web/api/bot/123/long-msg/archive", server.takeRequest(5, TimeUnit.SECONDS)?.path)
            panel.disconnect()
            val oneBot = OneBotV11Adapter()
            oneBot.connect(ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString(), selfId = "123", allowLanHttp = true)) {}
            assertTrue(oneBot.action("longMessage", null, JSONObject().put("id", "archive")).isSuccess)
            assertEquals("/get_forward_msg", server.takeRequest(5, TimeUnit.SECONDS)?.path)
            oneBot.disconnect()
        }
    }
    @Test fun cqEscapesAndFlatIcqqSegmentsNormalize() {
        val parts = MessageContent.cq("你好[CQ:at,qq=123][CQ:image,file=https://x.invalid/a&#44;b]&amp;&#91;ok&#93;")
        assertEquals(listOf("text", "at", "image", "text"), parts.map { it.type })
        assertEquals("https://x.invalid/a,b", parts[2].value("file"))
        assertEquals("&[ok]", parts[3].value("text"))
        val flat = MessageContent.icqq(JSONArray().put(MessageContent.segment("image", "file", "base64://AAA=")))
        assertEquals("base64://AAA=", flat.getJSONObject(0).getString("file"))
    }
    @Test fun outgoingMetadataAndMediaAreNotLeakedAcrossBoundaries() {
        val message = JSONArray("""[{"type":"node","data":{"_app_preview":{"text":"private"},"content":[{"type":"image","data":{"file":"base64://AAA=","_app_local":"hash.png"}}]}}]""")
        val wire = MessageContent.wire(message).toString()
        assertFalse(wire, wire.contains("_app_"))
        assertTrue(wire, wire.contains("base64://AAA="))
        val history = MessageContent.historySegments(message).toString()
        assertFalse(history, history.contains("base64://"))
        assertTrue(history, history.contains("_app_local"))
    }
    @Test fun standardSegmentsAndForwardNodesUseSeparateOneBotEndpoints() = runBlocking {
        MockWebServer().use { server ->
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString(), selfId = "123", allowLanHttp = true)) {}
            server.enqueue(MockResponse().setBody("""{"status":"ok","retcode":0,"data":{"message_id":"1"}}"""))
            val image = JSONArray().put(MessageContent.segment("image", "file", "base64://AAA=").apply { getJSONObject("data").put("_app_local", "private.png") })
            assertTrue(adapter.sendSegments(ChatSession("group:456", "test", true), image).isSuccess)
            val first = server.takeRequest()
            assertEquals("/send_group_msg", first.path)
            assertFalse(first.body.readUtf8().contains("_app_local"))
            server.enqueue(MockResponse().setBody("""{"status":"ok","retcode":0,"data":{"message_id":"2"}}"""))
            val nodes = JSONArray().put(JSONObject("""{"type":"node","data":{"user_id":"123","nickname":"me","content":[{"type":"text","data":{"text":"forward"}}]}}"""))
            assertTrue(adapter.sendSegments(ChatSession("private:456", "test", false), nodes).isSuccess)
            assertEquals("/send_private_forward_msg", server.takeRequest().path)
            adapter.disconnect()
        }
    }
    @Test fun mediaAuthStaysUnderExactPanelOriginAndPath() {
        val config = ProtocolConfig(ProtocolKind.ICQQ_WEB, "https://panel.invalid/hl-icqq-web", selfId = "123")
        assertTrue(ChatMedia.mayAuthenticate("https://panel.invalid/hl-icqq-web/api/image", config))
        listOf("https://cdn.invalid/image", "https://panel.invalid/hl-icqq-web-other/image",
            "https://panel.invalid:444/hl-icqq-web/api/image", "http://panel.invalid/hl-icqq-web/api/image").forEach {
            assertFalse(it, ChatMedia.mayAuthenticate(it, config))
        }
    }
    @Test fun icqqForwardsActuallyRequestSendingAndFlattenNestedSegments() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    if (request.path?.endsWith("-ws") == true)
                        MockResponse().withWebSocketUpgrade(object : okhttp3.WebSocketListener() {})
                    else MockResponse().setBody("""{"ok":true,"message_id":"forward-1"}""")
            }
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(),
                selfId = "123", allowLanHttp = true)) {}
            val nodes = JSONArray().put(JSONObject("""{"type":"node","data":{"user_id":"123","nickname":"me","content":[{"type":"text","data":{"text":"forward","_app_private":"hidden"}}]}}"""))
            assertTrue(adapter.sendSegments(ChatSession("group:456", "test", true), nodes).isSuccess)
            var request = server.takeRequest()
            if (request.path?.endsWith("-ws") == true) request = server.takeRequest()
            assertEquals("/hl-icqq-web/api/bot/123/fake-forward", request.path)
            val body = JSONObject(request.body.readUtf8())
            assertTrue(body.getBoolean("send"))
            assertEquals("forward", body.getJSONArray("nodes").getJSONObject(0).getJSONArray("message").getJSONObject(0).getString("text"))
            assertFalse(body.toString().contains("_app_private"))
            adapter.disconnect()
        }
    }
    @Test fun pluginIndexParsesOnlyRepositoryLinks() {
        val input = "| [示例](https://github.com/user/plugin) | [作者](https://github.com/user) | 消息插件 |\n" +
            "| [错误](https://github.com/user/plugin/blob/main/README.md) | author | bad |"
        val result = PluginCatalog.parse(input)
        assertEquals(1, result.size)
        assertEquals("示例", result.first().name)
    }
    @Test fun icqqServerLocalImageAndQqHotlinkUseAuthenticatedPanelProxy() {
        val config = ProtocolConfig(ProtocolKind.ICQQ_WEB, "https://panel.invalid/hl-icqq-web", selfId = "123")
        val local = ChatMedia.mediaUrl("/root/jiuli/data/tmp/image.png", config, true)
        assertTrue(local.startsWith("https://panel.invalid/hl-icqq-web/api/bot/123/image-proxy?"))
        assertTrue(local.contains("url=%2Froot%2Fjiuli"))
        val alreadyProxied = "https://panel.invalid/hl-icqq-web/api/bot/123/image-proxy?url=abc"
        assertEquals(alreadyProxied, ChatMedia.mediaUrl(alreadyProxied, config, true))
    }
}
