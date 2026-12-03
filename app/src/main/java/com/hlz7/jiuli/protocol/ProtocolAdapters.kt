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
private fun flattenSegments(segments: JSONArray?): String = MessageContent.summary(segments ?: JSONArray())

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

    protected fun rejectSocket(generation: Long, message: String) = synchronized(lifecycleLock) {
        if (!isCurrentLocked(generation)) return@synchronized
        connectionGeneration++
        reconnectRequest = null
        socket?.cancel(); socket = null
        mutableConnection.value = message
    }

    protected fun remember(message: MessageEnvelope, expectedGeneration: Long? = null) {
        synchronized(lifecycleLock) {
            if (config == null || (expectedGeneration != null && connectionGeneration != expectedGeneration)) return
            if (ChatReactions.change(message) != null) {
                messageCallback?.invoke(message)
                return
            }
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
                if (!response.isSuccessful) {
                    val reason = response.body?.source()?.let { source ->
                        source.request(8192); source.buffer.clone().readUtf8().take(8192)
                    }.orEmpty()
                    val detail = runCatching { JSONObject(reason).optString("error").ifBlank { JSONObject(reason).optString("message") } }.getOrDefault("")
                    val safe = if (token.isBlank()) detail else detail.replace(token, "[已隐藏]")
                    error("HTTP ${response.code}${safe.take(250).takeIf(String::isNotBlank)?.let { " · $it" } ?: "，请检查协议地址与权限"}")
                }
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

    protected fun parseEvent(packet: JSONObject): MessageEnvelope? {
        val payload = packet.optJSONObject("data")?.takeIf {
            !packet.has("post_type") && (it.has("post_type") || it.has("notice_type"))
        }
        val obj = if (payload == null) packet else JSONObject(payload.toString()).apply {
            for (key in listOf("self_id", "selfId", "time")) {
                if (!has(key) && packet.has(key)) put(key, packet.opt(key))
            }
        }
        val postType = obj.optString("post_type")
        val expectedSelf = config?.selfId.orEmpty()
        val eventSelf = ChatNotices.id(obj, "self_id", "selfId")
        if (expectedSelf.isNotBlank() && eventSelf.isNotBlank() && eventSelf != expectedSelf) return null
        val self = eventSelf.ifBlank { expectedSelf }
        if (postType == "notice" || postType.isBlank()) {
            ChatNotices.envelope(obj, self)?.let { return it }
            val kind = obj.optString("notice_type")
            if (kind !in setOf("group_recall", "friend_recall")) return null
            val group = ChatNotices.id(obj, "group_id")
            val actor = ChatNotices.id(obj, "operator_id", "user_id")
            val peer = group.ifEmpty {
                ChatNotices.id(obj, "user_id").takeUnless { it == self }
                    ?: ChatNotices.id(obj, "target_id")
            }
            val messageId = obj.optString("message_id")
            if (peer.isBlank() || messageId.isBlank()) return null
            val notice = JSONObject(obj.toString()).put("_app_notice", true).put("_app_recall", messageId)
            return MessageEnvelope("notice:recall:$messageId", "${if (group.isNotEmpty()) "group" else "private"}:$peer",
                actor, actor, "一条消息已被撤回", actor == self, normalizedTime(obj.optLong("time")), notice.toString())
        }
        if (postType !in setOf("message", "message_sent")) return null
        if (expectedSelf.isNotBlank() && eventSelf != expectedSelf) return null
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
        val text = MessageContent.summary(segments)
        return MessageEnvelope(obj.optString("message_id"),
            "${if (group) "group" else "private"}:$id", obj.optString("user_id"), sender.optString("card").ifBlank { sender.optString("nickname") },
            text.ifBlank { obj.optString("raw_message").ifBlank { (obj.opt("message") as? String).orEmpty() } },
            outgoing || obj.optString("self_id") == obj.optString("user_id"), normalizedTime(obj.optLong("time")),
            JSONObject(obj.toString()).apply {
                if (obj.optJSONArray("message") != null) put("message", MessageContent.wire(obj.getJSONArray("message")))
            }.toString())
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
        return sendSegments(ChatSession(sessionId, sessionId, isGroup),
            JSONArray().put(MessageContent.segment("text", "text", message)))
    }

    override suspend fun sendSegments(session: ChatSession, segments: JSONArray): Result<MessageEnvelope> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val target = session.id.substringAfter(':').toLongOrNull()?.takeIf { it > 0 }
            ?: return Result.failure(IllegalArgumentException("会话 ID 必须是正整数"))
        val forwarded = MessageContent.parse(segments).any { it.type == "node" }
        val payload = JSONObject().put(if (session.isGroup) "group_id" else "user_id", target)
            .put(if (forwarded) "messages" else "message", MessageContent.wire(segments))
        val action = if (forwarded) { if (session.isGroup) "send_group_forward_msg" else "send_private_forward_msg" }
            else if (session.isGroup) "send_group_msg" else "send_private_msg"
        return httpJson("${cfg.baseUrl.trimEnd('/')}/$action", cfg.accessToken, payload)
            .mapCatching { response ->
                check(response.optString("status", "ok") !in setOf("failed", "error") && response.optInt("retcode", 0) == 0) { response.optString("message", "OneBot API 返回失败") }
                MessageEnvelope(response.optJSONObject("data")?.optString("message_id").orEmpty(), session.id, cfg.selfId, "我", MessageContent.summary(segments), true,
                    System.currentTimeMillis(), JSONObject().put("message", MessageContent.historySegments(segments)).toString())
            }
    }

    override suspend fun action(action: String, session: ChatSession?, params: JSONObject): Result<JSONObject> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        if (action == "uploadFile") {
            if (session == null) return Result.failure(IllegalStateException("请先选择会话"))
            val method = if (session.isGroup) "upload_group_file" else "upload_private_file"
            val body = JSONObject(params.toString()).put(if (session.isGroup) "group_id" else "user_id", session.id.substringAfter(':').toLong())
            return httpJson("${cfg.baseUrl.trimEnd('/')}/$method", cfg.accessToken, body).mapCatching {
                check(it.optInt("retcode") == 0 && it.optString("status") !in setOf("failed", "error")) {
                    it.optString("message").ifBlank { "协议端不支持本机文件上传扩展" }
                }
                it.optJSONObject("data") ?: JSONObject().put("ok", true)
            }
        }
        val names = mapOf("forward" to "get_forward_msg", "longMessage" to "get_forward_msg", "recall" to "delete_msg", "poke" to "send_poke",
            "members" to "get_group_member_list", "groupInfo" to "get_group_info", "account" to "get_login_info",
            "status" to "get_status", "version" to "get_version_info", "message" to "get_msg",
            "image" to "get_image", "record" to "get_record", "groupFile" to "get_group_file_url",
            "profile" to "get_stranger_info", "muteMember" to "set_group_ban", "muteAll" to "set_group_whole_ban",
            "setCard" to "set_group_card", "setAdmin" to "set_group_admin", "kick" to "set_group_kick",
            "quit" to "set_group_leave", "groupFiles" to "get_group_root_files",
            "folderFiles" to "get_group_files_by_folder", "memberInfo" to "get_group_member_info",
            "groupRequest" to "set_group_add_request")
        val endpoint = names[action] ?: return Result.failure(UnsupportedOperationException("协议操作未支持：$action"))
        val body = JSONObject(params.toString())
        if (action == "record" && !body.has("out_format")) body.put("out_format", "mp3")
        if (session?.isGroup == true && action in setOf("members", "groupInfo", "poke", "groupFile",
                "muteMember", "muteAll", "setCard", "setAdmin", "kick", "quit", "groupFiles", "folderFiles", "memberInfo"))
            body.put("group_id", session.id.substringAfter(':').toLong())
        if (action == "poke") {
            val recipient = if (session?.isGroup == true) params.optString("user_id") else session?.id?.substringAfter(':').orEmpty()
            val userId = recipient.toLongOrNull()?.takeIf { it > 0 }
                ?: return Result.failure(IllegalArgumentException("请选择要戳一戳的成员"))
            body.put("user_id", userId)
            val base = cfg.baseUrl.trimEnd('/')
            val primary = httpJson("$base/$endpoint", cfg.accessToken, body)
            val unavailable = primary.getOrNull()?.optInt("retcode") in setOf(404, 1404) ||
                primary.exceptionOrNull()?.message?.let { it.startsWith("HTTP 404") || it.startsWith("HTTP 405") } == true
            val result = if (unavailable) {
                val alternate = if (session?.isGroup == true) "group_poke" else "friend_poke"
                httpJson("$base/$alternate", cfg.accessToken, body)
            } else primary
            return result.mapCatching { response ->
                check(response.optInt("retcode", -1) == 0 && response.optString("status") !in setOf("failed", "error")) {
                    response.optString("message").ifBlank { response.optString("wording") }
                        .ifBlank { "协议端未确认戳一戳成功，请检查扩展接口支持" }
                }
                response.optJSONObject("data") ?: JSONObject().put("ok", true)
            }
        }
        if (action in setOf("forward", "longMessage") && !body.has("message_id")) body.put("message_id", body.optString("id"))
        return httpJson("${cfg.baseUrl.trimEnd('/')}/$endpoint", cfg.accessToken, body).mapCatching { response ->
            check(response.optString("status", "ok") !in setOf("failed", "error") && response.optInt("retcode") == 0) {
                response.optString("message").ifBlank { "协议端不支持此能力或权限不足（${response.optInt("retcode")}）" }
            }
            response.optJSONObject("data") ?: JSONObject().put("items", response.optJSONArray("data") ?: JSONArray())
        }
    }

    override suspend fun getHistory(sessionId: String, isGroup: Boolean, limit: Int): Result<List<MessageEnvelope>> {
        val cfg = config ?: return super.getHistory(sessionId, isGroup, limit)
        if (cfg.kind != ProtocolKind.NAPCAT) return super.getHistory(sessionId, isGroup, limit)
        val endpoint = if (isGroup) "get_group_msg_history" else "get_friend_msg_history"
        return httpJson("${cfg.baseUrl.trimEnd('/')}/$endpoint", cfg.accessToken,
            JSONObject().put(if (isGroup) "group_id" else "user_id", sessionId.substringAfter(':').toLong())
                .put("count", limit.coerceIn(1, 100))).mapCatching { response ->
            check(response.optInt("retcode") == 0) { response.optString("message", "历史消息接口不可用") }
            val items = response.optJSONObject("data")?.optJSONArray("messages") ?: JSONArray()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                ChatNotices.envelope(item, cfg.selfId, sessionId)?.let { return@mapNotNull it }
                item.put("self_id", cfg.selfId).put("post_type", "message").put("message_type", if (isGroup) "group" else "private")
                if (isGroup) item.put("group_id", sessionId.substringAfter(':'))
                else if (item.optString("user_id") == cfg.selfId) item.put("post_type", "message_sent").put("target_id", sessionId.substringAfter(':'))
                parseEvent(item)
            }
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
                if (id.isNotBlank()) values += ChatSession("group:$id", x.optString("group_name").ifBlank { id }, true, avatar = x.optString("avatar"))
            }
            for (i in 0 until friendArray.length()) {
                val x = friendArray.optJSONObject(i) ?: continue
                val id = x.optString("user_id")
                if (id.isNotBlank()) values += ChatSession("private:$id", x.optString("remark").ifBlank { x.optString("nickname").ifBlank { id } }, false, avatar = x.optString("avatar"))
            }
            values
        }
    }
}

class IcqqWebAdapter : BaseProtocolAdapter() {
    override val name = "icqq-web"
    private var selfId = ""
    @Volatile private var selfAvatar = ""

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
        selfAvatar = ""
        val generation = activate(config, onMessage)
        selectedSession = null
        val wsUrl = config.eventWebSocketUrl.ifBlank { config.baseUrl.trimEnd('/') + "-ws" }
        val request = headers(Request.Builder().url(wsUrl), config.accessToken).build()
        openSocket(request, generation, onOpen = { webSocket -> watch(webSocket, selectedSession) }) { text ->
            runCatching { JSONObject(text) }.getOrNull()?.let { obj ->
                if (obj.optString("type") == "auth_error") {
                    rejectSocket(generation, "鉴权失败：${obj.optString("error", "令牌无效或权限不足")}")
                    return@let
                }
                val eventSelfId = ChatNotices.id(obj, "selfId", "self_id")
                val type = obj.optString("type")
                if ((eventSelfId.isBlank() || eventSelfId == selfId) && type == "message_recalled") {
                    val group = obj.optString("groupId").isNotBlank()
                    val peer = obj.optString(if (group) "groupId" else "privateUserId")
                    val raw = JSONObject(obj.toString()).put("_app_notice", true)
                        .put("_app_recall", obj.optString("message_id").ifBlank { obj.optString("msg_idx") })
                    if (peer.isNotBlank()) remember(MessageEnvelope("notice:recall:${obj.optString("message_id")}:${obj.optLong("recall_time")}",
                        "${if (group) "group" else "private"}:$peer", "", "", "一条消息已被撤回", false,
                        normalizedTime(obj.optLong("recall_time")), raw.toString()), generation)
                    return@let
                }
                if (eventSelfId.isNotBlank() && eventSelfId != selfId) return@let
                if (type == "message_reaction") {
                    ChatReactions.socketEvent(obj)?.let { remember(it, generation) }
                    return@let
                }
                val msg = obj.optJSONObject("message") ?: obj.optJSONObject("data")?.optJSONObject("message")
                    ?: obj.optJSONObject("data") ?: obj
                val mentionedSelf = ChatNotices.id(msg, "self_id", "selfId")
                if (mentionedSelf.isNotBlank() && mentionedSelf != selfId) return@let
                val groupId = ChatNotices.id(obj, "groupId", "group_id").ifBlank { ChatNotices.id(msg, "group_id", "groupId") }
                val privateId = ChatNotices.id(obj, "privateUserId", "peer_id")
                val senderId = ChatNotices.id(msg, "user_id", "sender_id")
                val me = msg.optBoolean("me") || msg.optBoolean("is_bot") || senderId == selfId
                val sessionHint = when {
                    groupId.isNotBlank() -> "group:$groupId"
                    privateId.isNotBlank() -> "private:$privateId"
                    type == "new_private_message" && !me && senderId.isNotBlank() -> "private:$senderId"
                    type == "new_private_message" && me -> ChatNotices.id(msg, "target_id").takeIf(String::isNotBlank)?.let { "private:$it" }
                    else -> null
                }
                val notice = ChatNotices.envelope(msg, selfId, sessionHint)
                if (notice != null) remember(notice, generation)
                else if (sessionHint != null && type in setOf("new_message", "new_private_message")) {
                    remember(panelMessage(msg, sessionHint), generation)
                }
            }
        }
    }

    override suspend fun sendMessage(sessionId: String, isGroup: Boolean, message: String): Result<MessageEnvelope> {
        return sendSegments(ChatSession(sessionId, sessionId, isGroup), JSONArray().put(MessageContent.segment("text", "text", message)))
    }

    override suspend fun sendSegments(session: ChatSession, segments: JSONArray): Result<MessageEnvelope> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val target = session.id.substringAfter(':')
        val path = if (session.isGroup) "group" else "private"
        val parts = MessageContent.parse(segments)
        val forward = parts.any { it.type == "node" }
        val body = if (forward) JSONObject().put("chatType", path).put("targetId", target).put("send", true)
            .put("nodes", JSONArray().apply {
                parts.filter { it.type == "node" }.forEach { part ->
                    val content = part.data.optJSONArray("content") ?: JSONArray()
                    put(JSONObject().put("user_id", part.value("uin").ifBlank { part.value("user_id") }.ifBlank { selfId })
                        .put("nickname", part.value("name").ifBlank { part.value("nickname") }).put("message", MessageContent.icqq(MessageContent.wire(content))))
                }
            })
        else JSONObject().put("segments", MessageContent.icqq(MessageContent.wire(segments)))
        val endpoint = if (forward) "/api/bot/$selfId/fake-forward" else "/api/bot/$selfId/$path/$target/send"
        return httpJson("${cfg.baseUrl.trimEnd('/')}$endpoint", cfg.accessToken, body)
            .mapCatching { result ->
                check(result.optBoolean("success", result.optBoolean("ok"))) { result.optString("error").ifBlank { "icqq-web 消息发送失败" } }
                MessageEnvelope(result.optString("message_id"), session.id, selfId, "我", MessageContent.summary(segments), true,
                    System.currentTimeMillis(), JSONObject().put("message", MessageContent.historySegments(segments)).put("avatar", selfAvatar).toString())
            }
    }

    override suspend fun action(action: String, session: ChatSession?, params: JSONObject): Result<JSONObject> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val target = session?.id?.substringAfter(':').orEmpty()
        val chat = if (session?.isGroup == true) "group" else "private"
        if (action in setOf("reaction", "reactions")) {
            if (session?.isGroup != true || target.toLongOrNull()?.let { it > 0 } != true)
                return Result.failure(IllegalArgumentException("表情回应只适用于群消息"))
            val base = cfg.baseUrl.trimEnd('/')
            if (action == "reactions") return httpJson("$base/api/group/reactions?groupId=$target", cfg.accessToken)
            val seq = ChatReactions.sequence(params.optString("seq"))
            val face = params.optInt("face_id").takeIf { it in 1..9999 }
            if (seq.isBlank() || face == null) return Result.failure(IllegalArgumentException("缺少有效的群消息序号或表情编号"))
            return httpJson("$base/api/group/reaction", cfg.accessToken,
                JSONObject().put("selfId", selfId).put("groupId", target).put("seq", seq).put("faceId", face).put("faceType", 1))
                .mapCatching {
                    check(it.optBoolean("ok")) { it.optString("error").ifBlank { "协议端未确认表情回应成功" } }
                    it
                }
        }
        val id = URLEncoder.encode(params.optString("id"), "UTF-8")
        val management = mapOf("muteMember" to "mute-member", "muteAll" to "mute-all", "setCard" to "set-card",
            "setAdmin" to "set-admin", "kick" to "kick", "quit" to "quit", "groupRequest" to "join-request")
        val groupAction = management[action]
        if (groupAction != null) {
            val body = JSONObject().put("selfId", selfId).put("groupId", target)
            if (params.has("user_id")) body.put("userId", params.get("user_id"))
            when (action) {
                "muteMember" -> body.put("seconds", params.optInt("duration"))
                "muteAll" -> body.put("mute", params.optBoolean("enable"))
                "setCard" -> body.put("card", params.optString("card"))
                "setAdmin" -> body.put("enable", params.optBoolean("enable"))
                "kick" -> body.put("block", params.optBoolean("reject_add_request"))
                "groupRequest" -> body.put("seq", params.optString("seq")).put("approve", params.optBoolean("approve"))
            }
            return httpJson(cfg.baseUrl.trimEnd('/') + "/api/group/$groupAction", cfg.accessToken, body).mapCatching {
                check(!it.has("error") && it.optBoolean("ok", it.optBoolean("success", true))) { it.optString("error", "操作被拒绝") }; it
            }
        }
        val endpoint = when (action) {
            "forward" -> "/api/bot/$selfId/forward/$id" + params.optString("fileName").takeIf(String::isNotBlank)
                ?.let { "?fileName=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            "longMessage" -> "/api/bot/$selfId/long-msg/$id"
            "recall" -> "/api/bot/$selfId/$chat/$target/recall"
            "poke" -> "/api/bot/$selfId/$chat/$target/poke"
            "members" -> "/api/bot/$selfId/group/$target/members"
            "groupInfo" -> "/api/bot/$selfId/group/$target/info"
            "account" -> "/api/bots"
            "status" -> "/api/system-info"
            "profile" -> "/api/bot/$selfId/profile?userId=${URLEncoder.encode(params.optString("user_id"), "UTF-8")}"
            "groupRequests" -> "/api/group/join-requests?selfId=$selfId"
            "muteList" -> "/api/group/mute-list?selfId=$selfId&groupId=$target"
            "groupFiles", "folderFiles" -> "/api/group/files?selfId=$selfId&groupId=$target&folderId=${URLEncoder.encode(params.optString("folder_id"), "UTF-8")}"
            "groupFile" -> "/api/group/file-url?selfId=$selfId&groupId=$target&folderId=${URLEncoder.encode(params.optString("folder_id"), "UTF-8")}&fileId=${URLEncoder.encode(params.optString("file_id"), "UTF-8")}"
            "record", "video", "file" -> {
                val query = okhttp3.HttpUrl.Builder().scheme("https").host("query.invalid")
                listOf("file", "fid", "md5", "seq", "seconds", "url").forEach { key ->
                    params.optString(key).takeIf(String::isNotBlank)?.let { query.addQueryParameter(key, it) }
                }
                query.addQueryParameter("chatType", chat).addQueryParameter("targetId", target)
                "/api/bot/$selfId/${if (action == "file") "file" else action}-url?${query.build().encodedQuery}"
            }
            else -> return Result.failure(UnsupportedOperationException("icqq-web 未提供此操作"))
        }
        return httpJson(cfg.baseUrl.trimEnd('/') + endpoint, cfg.accessToken,
            if (action in setOf("recall", "poke")) params else null).mapCatching { result ->
            check(!result.has("error") && result.optBoolean("success", result.optBoolean("ok", true))) {
                result.optString("error", "协议操作失败")
            }
            result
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
                    ChatNotices.envelope(msg, selfId, sessionId) ?: panelMessage(msg, sessionId)
                }
            }
    }

    private fun panelMessage(msg: JSONObject, session: String): MessageEnvelope {
        val sender = msg.optJSONObject("sender")
        val senderId = ChatNotices.id(msg, "user_id", "sender_id").ifBlank {
            sender?.let { ChatNotices.id(it, "user_id") }.orEmpty()
        }
        val mine = msg.optBoolean("me") || msg.optBoolean("is_bot") || senderId == selfId
        val raw = JSONObject(msg.toString()).apply {
            val segments = msg.optJSONArray("message") ?: msg.optJSONArray("segments")
            if (segments != null) put("message", MessageContent.wire(segments))
        }
        return MessageEnvelope(msg.optString("message_id").ifBlank { msg.optString("msg_idx") }, session,
            if (mine && senderId.isBlank()) selfId else senderId,
            msg.optString("nickname").ifBlank { msg.optString("sender_name").ifBlank { sender?.optString("nickname").orEmpty() } },
            MessageContent.preview(msg), mine, normalizedTime(msg.optLong("timestamp", msg.optLong("time"))), raw.toString())
    }

    override suspend fun getSessions(): Result<List<ChatSession>> {
        val cfg = config ?: return Result.failure(IllegalStateException("尚未连接协议端"))
        val base = cfg.baseUrl.trimEnd('/')
        val bots = httpJson("$base/api/bots", cfg.accessToken).mapCatching { it.optJSONArray("bots") ?: JSONArray() }
        return bots.mapCatching { array ->
            val values = mutableListOf<ChatSession>()
            var found = false
            for (i in 0 until array.length()) {
                val id = array.optJSONObject(i)?.optString("self_id")?.ifBlank { array.optJSONObject(i)?.optString("uin") }.orEmpty()
                if (id != selfId) continue
                found = true
                if (this.config === cfg) selfAvatar = array.optJSONObject(i)?.optString("avatar").orEmpty()
                val groups = httpJson("$base/api/bot/$selfId/groups", cfg.accessToken).getOrThrow().optJSONArray("groups") ?: JSONArray()
                val chats = httpJson("$base/api/bot/$selfId/private-chats", cfg.accessToken).getOrThrow().optJSONArray("chats") ?: JSONArray()
                for (j in 0 until groups.length()) groups.optJSONObject(j)?.let { g ->
                    val gid = g.optString("group_id")
                    if (gid.isNotBlank()) values += ChatSession("group:$gid", g.optString("group_name").ifBlank { gid }, true,
                        g.optJSONObject("lastMessage")?.optString("text").orEmpty(), normalizedTime(g.optLong("lastTime")), g.optString("avatar"))
                }
                for (j in 0 until chats.length()) chats.optJSONObject(j)?.let { c ->
                    val uid = c.optString("user_id")
                    if (uid.isNotBlank()) values += ChatSession("private:$uid", c.optString("nickname").ifBlank { uid }, false,
                        c.optJSONObject("lastMessage")?.optString("text").orEmpty(), normalizedTime(c.optLong("lastTime")), c.optString("avatar"))
                }
            }
            check(found) { "协议端没有找到机器人 $selfId，请核对账号或在账号管理中查看实际在线账号" }
            values
        }
    }
}
