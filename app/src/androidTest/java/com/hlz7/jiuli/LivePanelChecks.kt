package com.hlz7.jiuli

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Connects only to the isolated loopback panel's fake QQ adapter. Never imports a user's account. */
class LivePanelChecks(private val owner: Instrumentation) {
    fun run() {
        try {
            runBlocking {
                val http = OkHttpClient()
                val bootstrap = http.newCall(Request.Builder().url("http://10.0.2.2:18110/_fixture/config").build()).execute().use {
                    check(it.isSuccessful); JSONObject(it.body!!.string())
                }
                val config = ProtocolConfig(ProtocolKind.ICQQ_WEB, bootstrap.getString("baseUrl"), accessToken = bootstrap.getString("token"),
                    allowLanHttp = true, selfId = bootstrap.getString("selfId"))
                check(config.selfId == "900001" && config.baseUrl == "http://10.0.2.2:18110/hl-icqq-web")
                val adapter = IcqqWebAdapter()
                val fixtureText = "本机隔离面板回显验证"
                val echo = kotlinx.coroutines.CompletableDeferred<MessageEnvelope>()
                try {
                    adapter.connect(config) { if (it.text == fixtureText) echo.complete(it) }
                    val sessions = adapter.getSessions().getOrThrow()
                    check(sessions.count { it.isGroup } == 2 && sessions.count { !it.isGroup } == 1)
                    val chat = sessions.single { it.id == "group:900002" }
                    adapter.select(chat)
                    val messages = adapter.getHistory(chat.id, true).getOrThrow()
                    check(messages.size >= 3 && messages.first().rawJson.contains("avatar"))
                    val file = ChatMedia.get(owner.targetContext).load(MessagePart("image", JSONObject().put("url", "http://10.0.2.2:18110/avatar.png")), config, directImage = true)
                    check(file.isFile && file.length() > 100)
                    val controller = ProtocolController.get(owner.targetContext)
                    val index = controller.state.value.configs.indexOfFirst { it.kind == config.kind && it.baseUrl == config.baseUrl && it.selfId == config.selfId }
                    if (index >= 0) check(controller.update(index, config)) else check(controller.save(config))
                    val chosen = controller.state.value.configs.indexOfFirst { it.baseUrl == config.baseUrl && it.selfId == config.selfId }
                    controller.connect(chosen)
                    withTimeout(10_000) { controller.state.first { state -> state.sessions.any { it.id == chat.id } || state.error != null } }
                    controller.select(chat, MessageIdentity.profileKey(config))
                    check(controller.state.value.messages.size >= 3) { controller.state.value.error ?: "历史消息未加载" }
                    check(controller.state.value.messages.first().rawJson.contains("avatar"))
                    withTimeout(10_000) { adapter.connection.first { it == "已连接" } }
                    check(controller.send(fixtureText))
                    check(withTimeout(10_000) { echo.await() }.isOutgoing) { "未收到真实 WebSocket 自发消息回显" }
                    check(adapter.getHistory(chat.id, true).getOrThrow().any { it.text == fixtureText && it.isOutgoing })
                    controller.disconnect()
                    controller.loadOffline(chosen)
                    val cached = controller.state.value.sessions.single { it.id == chat.id }
                    check(cached.avatar.isNotBlank()) { "头像地址未写入离线会话" }
                    controller.select(cached, MessageIdentity.profileKey(config))
                    check(controller.state.value.messages.any { it.text == fixtureText })
                } finally { adapter.disconnect() }
            }
            owner.finish(Activity.RESULT_OK, Bundle().apply {
                putString("stream", "Actual icqq-web auth, groups, private chats, history, avatars, HTTP send/WebSocket echo and encrypted offline avatar cache passed. Fake QQ adapter only.")
            })
        } catch (failure: Throwable) {
            owner.finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", failure.stackTraceToString().take(5000)) })
        }
    }
}
