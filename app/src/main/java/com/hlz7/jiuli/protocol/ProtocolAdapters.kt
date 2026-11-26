package com.hlz7.jiuli.protocol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

private val jsonType = "application/json; charset=utf-8".toMediaType()
private const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024

private fun normalizedTime(value: Long): Long = if (value in 1..9_999_999_999L) value * 1000 else value
private fun flattenSegments(segments: JSONArray?): String = buildString {
    if (segments == null) return@buildString
    for (i in 0 until segments.length()) {
        val segment = segments.optJSONObject(i) ?: continue
        when (segment.optString("type")) {
            "text" -> append(segment.optString("text").ifBlank { segment.optJSONObject("data")?.optString("text").orEmpty() })
            "image" -> append("[图片]")
            "at" -> append("@${segment.optString("qq")}")
            else -> append("[${segment.optString("type")}] ")
        }
    }
}

abstract class BaseProtocolAdapter : ProtocolAdapter {
    protected val mutableConnection = MutableStateFlow("未连接")
    override val connection: StateFlow<String> = mutableConnection
    protected var selectedSession: ChatSession? = null
    protected val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS).pingInterval(25, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    @Volatile protected var config: ProtocolConfig? = null
    @Volatile protected var socket: WebSocket? = null
    @Volatile private var messageCallback: ((MessageEnvelope) -> Unit)? = null
    protected val history = ConcurrentHashMap<String, MutableList<MessageEnvelope>>()
    private val lifecycleLock = Any()
    private val historyLock = Any()
    private var connectionGeneration = 0L
    private var reconnectExecutor: java.util.concurrent.ScheduledExecutorService? = null
    private var reconnectRequest: Request? = null
    @Volatile private var reconnectDelay = 1L

    override suspend fun disconnect() {
        synchronized(lifecycleLock) {
            connectionGeneration++
            config = null
            reconnectRequest = null
            messageCallback = null
            socket?.cancel()
            socket = null
            synchronized(historyLock) { history.clear() }
            selectedSession = null
            reconnectExecutor?.shutdownNow()
            reconnectExecutor = null
            mutableConnection.value = "未连接"
        }
    }

    override suspend fun select(session: ChatSession) { selectedSession = session }

    protected fun activate(config: ProtocolConfig, onMessage: (MessageEnvelope) -> Unit): Long = synchronized(lifecycleLock) {
        connectionGeneration++
        socket?.cancel()
        socket = null
        reconnectRequest = null
        reconnectExecutor?.shutdownNow()
        reconnectExecutor = Executors.newSingleThreadScheduledExecutor()
        reconnectDelay = 1L
        synchronized(historyLock) { history.clear() }
        selectedSession = null
        this.config = config
        messageCallback = onMessage
        mutableConnection.value = "正在连接"
        connectionGeneration
    }

    protected fun activeConnection(): Pair<ProtocolConfig, Long>? = synchronized(lifecycleLock) {
        config?.let { it to connectionGeneration }
    }

    private fun isCurrentLocked(generation: Long, webSocket: WebSocket? = null): Boolean =
        config != null && connectionGeneration == generation && (webSocket == null || socket === webSocket)

    protected fun socketListener(generation: Long, onOpen: (WebSocket) -> Unit = {}, onText: (String) -> Unit): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lifecycleLock) {
                if (!isCurrentLocked(generation, webSocket)) return@synchronized
                reconnectDelay = 1L
                mutableConnection.value = "已连接"
                onOpen(webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            synchronized(lifecycleLock) {
                if (isCurrentLocked(generation, webSocket)) onText(text)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(lifecycleLock) {
                if (!isCurrentLocked(generation, webSocket)) return@synchronized
                mutableConnection.value = "连接中断，准备重连"
                scheduleReconnect(generation, webSocket, onOpen, onText)
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(lifecycleLock) {
                if (!isCurrentLocked(generation, webSocket)) return@synchronized
                mutableConnection.value = "连接已关闭，准备重连"
                scheduleReconnect(generation, webSocket, onOpen, onText)
            }
        }
    }

    private fun scheduleReconnect(generation: Long, failedSocket: WebSocket, open: (WebSocket) -> Unit, receive: (String) -> Unit) {
        val request = reconnectRequest ?: return
        val executor = reconnectExecutor ?: return
        val wait = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(30L)
        try {
            executor.schedule({
                synchronized(lifecycleLock) {
                    if (!isCurrentLocked(generation, failedSocket) || reconnectRequest !== request) return@synchronized
                    socket = client.newWebSocket(request, socketListener(generation, open, receive))
                }
            }, wait, TimeUnit.SECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Disconnect may shut down the executor between a failure callback and scheduling.
        }
    }

    protected fun openSocket(request: Request, generation: Long, onOpen: (WebSocket) -> Unit = {}, onText: (String) -> Unit) {
        synchronized(lifecycleLock) {
            if (!isCurrentLocked(generation)) return
            reconnectRequest = request
            socket = client.newWebSocket(request, socketListener(generation, onOpen, onText))
        }
    }

    protected fun remember(message: MessageEnvelope, expectedGeneration: Long? = null) {
        synchronized(lifecycleLock) {
            if (config == null || (expectedGeneration != null && connectionGeneration != expectedGeneration)) return
            val key = MessageIdentity.messageKey(message)
            synchronized(historyLock) {
                val list = history.getOrPut(message.sessionId) { mutableListOf() }
                if (list.any { MessageIdentity.messageKey(it) == key }) return
                list.add(message)
                if (list.size > 500) list.removeAt(0)
            }
            messageCallback?.invoke(message)
        }
    }

    override suspend fun getHistory(sessionId: String, isGroup: Boolean, limit: Int): Result<List<MessageEnvelope>> =
        Result.success(synchronized(historyLock) {
            history[sessionId]?.takeLast(limit.coerceIn(1, 200))?.toList().orEmpty()
        })

    override suspend fun clearHistory(sessionId: String?) {
        synchronized(historyLock) {
            if (sessionId == null) history.clear() else history.remove(sessionId)
        }
    }

    protected fun headers(builder: Request.Builder, accessToken: String): Request.Builder = builder.apply {
        if (accessToken.isNotBlank()) header("Authorization", "Bearer $accessToken").header("X-Access-Token", accessToken)
    }

    protected suspend fun httpJson(url: String, token: String, payload: JSONObject? = null): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val builder = headers(Request.Builder().url(url), token)
            val request = if (payload == null) builder.get().build() else builder.post(payload.toString().toRequestBody(jsonType)).build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}，请检查协议地址与访问权限" }
        val body = response.body ?: error("协议响应为空")
                val source = body.source()
                check(!source.request(MAX_RESPONSE_BYTES + 1)) { "协议响应超过大小限制" }
                Result.success(JSONObject(source.readByteArray().toString(Charsets.UTF_8)))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    protected fun parseEvent(obj: JSONObject): MessageEnvelope? {
        val postType = obj.optString("post_type")
        if (postType !in setOf("message", "message_sent")) return null
        val expectedSelfId = config?.selfId.orEmpty()
        if (expectedSelfId.isNotBlank() && obj.optString("self_id") != expectedSelfId) return null
        val type = obj.optString("message_type")
        if (type !in setOf("group", "private")) return null
        val group = type == "group"
        val outgoing = postType == "message_sent"
        val sender = obj.optJSONObject("sender") ?: JSONObject()
        val id = when {
            group -> obj.optString("group_id")
            outgoing -> obj.optString("target_id")
            else -> obj.optString("user_id")
        }
        if (id.isBlank()) return null
        val segments = obj.optJSONArray("message") ?: JSONArray()
        val text = buildString {
            for (i in 0 until segments.length()) {
                val segment = segments.optJSONObject(i) ?: continue
                val data = segment.optJSONObject("data") ?: JSONObject()
                when (segment.optString("type")) {
                    "text" -> append(data.optString("text"))
                    "at" -> append("@${data.optString("qq")}")
                    "image" -> append("[图片]")
                    "record", "voice" -> append("[语音]")
                    "video" -> append("[视频]")
                    "face" -> append("[表情]")
                    else -> append("[${segment.optString("type")}]")
                }
            }
        }
        return MessageEnvelope(obj.optString("message_id"),
            "${if (group) "group" else "private"}:$id", obj.optString("user_id"), sender.optString("card").ifBlank { sender.optString("nickname") },
            text.ifBlank { obj.optString("raw_message").ifBlank { (obj.opt("message") as? String).orEmpty() } },
            outgoing || obj.optString("self_id") == obj.optString("user_id"), normalizedTime(obj.optLong("time")), obj.toString())
    }
}

class OneBotV11Adapter : BaseProtocolAdapter() {
    override val name = "OneBot 11"

    override suspend fun connect(config: ProtocolConfig, onMessage: (MessageEnvelope) -> Unit) {
        ProtocolSecurity.validate(config)
        val generation = activate(config, onMessage)
        if (config.eventWebSocketUrl.isBlank()) {
            mutableConnection.value = "HTTP 已配置；未配置事件 WebSocket，不能接收实时消息"
            return
        }
        val request = headers(Request.Builder().url(config.eventWebSocketUrl), config.accessToken).build()
        openSocket(request, generation) { text -> runCatching { parseEvent(JSONObject(text)) }.getOrNull()?.let { remember(it, generation) } }
    }

    override suspend fun sendMessage(sessionId: String, isGroup: Boolean, message: String): Result<MessageEnvelope> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val target = sessionId.substringAfter(':').toLongOrNull()?.takeIf { it > 0 }
            ?: return Result.failure(IllegalArgumentException("会话 ID 必须是正整数"))
        val payload = JSONObject().put(if (isGroup) "group_id" else "user_id", target)
            .put("message", JSONArray().put(JSONObject().put("type", "text").put("data", JSONObject().put("text", message))))
        return httpJson("${cfg.baseUrl.trimEnd('/')}/${if (isGroup) "send_group_msg" else "send_private_msg"}", cfg.accessToken, payload)
            .mapCatching { response ->
                check(response.optString("status", "ok") !in setOf("failed", "error") && response.optInt("retcode", 0) == 0) { response.optString("message", "OneBot API 返回失败") }
                MessageEnvelope(response.optJSONObject("data")?.optString("message_id").orEmpty(), sessionId, "self", "我", message, true,
                    System.currentTimeMillis(), response.toString())
            }
    }

    private fun requireOneBotData(response: JSONObject): JSONArray {
        check(response.optString("status", "ok") !in setOf("failed", "error") && response.optInt("retcode", 0) == 0) {
            response.optString("message").ifBlank { "OneBot API 返回失败" }
        }
        return response.optJSONArray("data") ?: JSONArray()
    }

    override suspend fun getSessions(): Result<List<ChatSession>> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val base = cfg.baseUrl.trimEnd('/')
        val groups = httpJson("$base/get_group_list", cfg.accessToken, JSONObject()).mapCatching(::requireOneBotData)
        val friends = httpJson("$base/get_friend_list", cfg.accessToken, JSONObject()).mapCatching(::requireOneBotData)
        return runCatching {
            val groupArray = groups.getOrThrow()
            val friendArray = friends.getOrThrow()
            val values = mutableListOf<ChatSession>()
            for (i in 0 until groupArray.length()) {
                val x = groupArray.optJSONObject(i) ?: continue
                val id = x.optString("group_id")
                if (id.isNotBlank()) values += ChatSession("group:$id", x.optString("group_name").ifBlank { id }, true)
            }
            for (i in 0 until friendArray.length()) {
                val x = friendArray.optJSONObject(i) ?: continue
                val id = x.optString("user_id")
                if (id.isNotBlank()) values += ChatSession("private:$id", x.optString("remark").ifBlank { x.optString("nickname").ifBlank { id } }, false)
            }
            values
        }
    }
}

class IcqqWebAdapter : BaseProtocolAdapter() {
    override val name = "icqq-web"
    private var selfId = ""

    private fun watch(webSocket: WebSocket, session: ChatSession?) {
        webSocket.send(JSONObject().put("type", "watch").put("selfId", selfId).toString())
        if (session != null) {
            val key = if (session.isGroup) "groupId" else "privateUserId"
            webSocket.send(JSONObject().put("type", "watch").put("selfId", selfId)
                .put(key, session.id.substringAfter(':')).toString())
        }
    }

    override suspend fun connect(config: ProtocolConfig, onMessage: (MessageEnvelope) -> Unit) {
        ProtocolSecurity.validate(config)
        selfId = config.selfId
        val generation = activate(config, onMessage)
        selectedSession = null
        val wsUrl = config.eventWebSocketUrl.ifBlank { config.baseUrl.trimEnd('/') + "-ws" }
        val request = headers(Request.Builder().url(wsUrl), config.accessToken).build()
        openSocket(request, generation, onOpen = { webSocket -> watch(webSocket, selectedSession) }) { text ->
            runCatching { JSONObject(text) }.getOrNull()?.let { obj ->
                val eventSelfId = obj.optString("selfId")
                val type = obj.optString("type")
                if ((eventSelfId.isBlank() || eventSelfId == selfId) && (type == "new_message" || type == "new_private_message")) {
                    val group = type == "new_message"
                    val msg = obj.optJSONObject("message") ?: obj.optJSONObject("data")?.optJSONObject("message")
                        ?: obj.optJSONObject("data") ?: obj
                    val groupId = obj.optString("groupId").ifBlank { msg.optString("group_id") }
                    val userId = obj.optString("privateUserId").ifBlank { msg.optString("user_id") }
                    val target = if (group) groupId else userId
                    if (target.isNotBlank()) remember(MessageEnvelope(msg.optString("message_id", msg.optString("msg_idx")),
                        "${if (group) "group" else "private"}:$target", userId,
                        msg.optString("nickname").ifBlank { msg.optString("sender_name") },
                        msg.optString("raw_message").ifBlank { flattenSegments(msg.optJSONArray("message")) },
                        msg.optBoolean("me") || msg.optBoolean("is_bot") || userId == selfId,
                        normalizedTime(msg.optLong("timestamp", msg.optLong("time"))), msg.toString()), generation)
                }
            }
        }
    }

    override suspend fun sendMessage(sessionId: String, isGroup: Boolean, message: String): Result<MessageEnvelope> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val target = sessionId.substringAfter(':')
        val path = if (isGroup) "group" else "private"
        val body = JSONObject().put("segments", JSONArray().put(JSONObject().put("type", "text").put("text", message)))
        return httpJson("${cfg.baseUrl.trimEnd('/')}/api/bot/$selfId/$path/$target/send", cfg.accessToken, body)
            .mapCatching { result ->
                check(result.optBoolean("success", false)) { result.optString("error").ifBlank { "icqq-web 消息发送失败" } }
                MessageEnvelope(result.optString("message_id"), sessionId, selfId, "我", message, true, System.currentTimeMillis(), result.toString())
            }
    }

    override suspend fun select(session: ChatSession) {
        selectedSession = session
        socket?.let { watch(it, session) }
    }

    override suspend fun getHistory(sessionId: String, isGroup: Boolean, limit: Int): Result<List<MessageEnvelope>> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val target = URLEncoder.encode(sessionId.substringAfter(':'), "UTF-8")
        val kind = if (isGroup) "group" else "private"
        return httpJson("${cfg.baseUrl.trimEnd('/')}/api/bot/$selfId/$kind/$target/messages?limit=${limit.coerceIn(1, 200)}", cfg.accessToken)
            .mapCatching { response ->
                val messages = response.optJSONArray("messages") ?: JSONArray()
                (0 until messages.length()).mapNotNull { index ->
                    val msg = messages.optJSONObject(index) ?: return@mapNotNull null
                    MessageEnvelope(msg.optString("message_id", msg.optString("msg_idx")), sessionId,
                        msg.optString("user_id"), msg.optString("nickname"), msg.optString("raw_message").ifBlank { flattenSegments(msg.optJSONArray("message")) },
                        msg.optBoolean("me") || msg.optBoolean("is_bot"), normalizedTime(msg.optLong("timestamp", msg.optLong("time"))), msg.toString())
                }
            }
    }

    override suspend fun getSessions(): Result<List<ChatSession>> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val base = cfg.baseUrl.trimEnd('/')
        val bots = httpJson("$base/api/bots", cfg.accessToken).mapCatching { it.optJSONArray("bots") ?: JSONArray() }
        return bots.mapCatching { array ->
            val values = mutableListOf<ChatSession>()
            for (i in 0 until array.length()) {
                val id = array.optJSONObject(i)?.optString("self_id")?.ifBlank { array.optJSONObject(i)?.optString("uin") }.orEmpty()
                if (id != selfId) continue
                val groups = httpJson("$base/api/bot/$selfId/groups", cfg.accessToken).getOrThrow().optJSONArray("groups") ?: JSONArray()
                val chats = httpJson("$base/api/bot/$selfId/private-chats", cfg.accessToken).getOrThrow().optJSONArray("chats") ?: JSONArray()
                for (j in 0 until groups.length()) groups.optJSONObject(j)?.let { g -> val gid = g.optString("group_id"); if (gid.isNotBlank()) values += ChatSession("group:$gid", g.optString("group_name").ifBlank { gid }, true) }
                for (j in 0 until chats.length()) chats.optJSONObject(j)?.let { c -> val uid = c.optString("user_id"); if (uid.isNotBlank()) values += ChatSession("private:$uid", c.optString("nickname").ifBlank { uid }, false) }
            }
            values
        }
    }
}
