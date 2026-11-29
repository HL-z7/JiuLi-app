package com.hlz7.jiuli.protocol

import kotlinx.coroutines.runBlocking
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class GroupActionsTest {
    @Test fun oneBotGroupActionsUseStandardNamesAndNumericTargets() = runBlocking {
        MockWebServer().use { server ->
            val adapter = OneBotV11Adapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ONEBOT_V11, server.url("/").toString(), selfId = "123", allowLanHttp = true)) {}
            try {
                val session = ChatSession("group:456", "fixture", true)
                listOf("muteMember" to "set_group_ban", "muteAll" to "set_group_whole_ban",
                    "setCard" to "set_group_card", "setAdmin" to "set_group_admin", "kick" to "set_group_kick",
                    "quit" to "set_group_leave").forEach { (action, endpoint) ->
                    server.enqueue(MockResponse().setBody("""{"status":"ok","retcode":0,"data":{}}"""))
                    adapter.action(action, session, JSONObject().put("user_id", 789).put("duration", 60).put("enable", true)).getOrThrow()
                    val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                    assertEquals("/$endpoint", request.path)
                    val body = JSONObject(request.body.readUtf8())
                    assertEquals(456L, body.getLong("group_id"))
                    assertTrue(body.get("group_id") is Number)
                }
                server.enqueue(MockResponse().setBody("""{"status":"failed","retcode":100,"message":"permission denied"}"""))
                assertTrue(adapter.action("kick", session, JSONObject().put("user_id", 789)).isFailure)
            } finally { adapter.disconnect() }
        }
    }

    @Test fun icqqGroupActionsTranslateFieldsAndPreserveErrors() = runBlocking {
        MockWebServer().use { server ->
            val posts = LinkedBlockingQueue<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.getHeader("Upgrade")?.equals("websocket", true) == true)
                        return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {})
                    if (request.method == "POST") posts.offer(request)
                    return MockResponse().setBody(if (request.path?.endsWith("/kick") == true)
                        """{"ok":false,"error":"没有群管理权限"}""" else """{"ok":true}""")
                }
            }
            val adapter = IcqqWebAdapter()
            adapter.connect(ProtocolConfig(ProtocolKind.ICQQ_WEB, server.url("/hl-icqq-web").toString(),
                selfId = "123", allowLanHttp = true)) {}
            try {
                val session = ChatSession("group:456", "fixture", true)
                adapter.action("muteMember", session, JSONObject().put("user_id", 789).put("duration", 60)).getOrThrow()
                val request = posts.poll(5, TimeUnit.SECONDS)!!
                assertEquals("/hl-icqq-web/api/group/mute-member", request.path)
                val body = JSONObject(request.body.readUtf8())
                assertEquals("123", body.getString("selfId"))
                assertEquals("456", body.getString("groupId"))
                assertEquals(789, body.getInt("userId"))
                assertEquals(60, body.getInt("seconds"))
                assertTrue(adapter.action("kick", session, JSONObject().put("user_id", 789)).isFailure)
            } finally { adapter.disconnect() }
        }
    }
}
