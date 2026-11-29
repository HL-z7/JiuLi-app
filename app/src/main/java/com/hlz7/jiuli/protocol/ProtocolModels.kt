package com.hlz7.jiuli.protocol

import kotlinx.coroutines.flow.StateFlow

data class ChatSession(val id: String, val title: String, val isGroup: Boolean, val lastMessage: String = "",
    val updatedAt: Long = 0, val avatar: String = "")
data class MessageEnvelope(val id: String, val sessionId: String, val senderId: String, val senderName: String,
    val text: String, val isOutgoing: Boolean, val timestamp: Long, val rawJson: String = "")
enum class ProtocolKind(val label: String) { ONEBOT_V11("OneBot 11"), NAPCAT("NapCatQQ"), ICQQ_WEB("icqq-web") }
data class ProtocolConfig(val kind: ProtocolKind, val baseUrl: String, val eventWebSocketUrl: String = "",
    val accessToken: String = "", val allowLanHttp: Boolean = false, val selfId: String = "",
    val allowPublicHttp: Boolean = false)

interface ProtocolAdapter {
    val name: String
    val connection: StateFlow<String>
    suspend fun connect(config: ProtocolConfig, onMessage: (MessageEnvelope) -> Unit)
    suspend fun disconnect()
    suspend fun select(session: ChatSession) {}
    suspend fun sendMessage(sessionId: String, isGroup: Boolean, message: String): Result<MessageEnvelope>
    suspend fun getSessions(): Result<List<ChatSession>>
    suspend fun getHistory(sessionId: String, isGroup: Boolean, limit: Int = 30): Result<List<MessageEnvelope>>
    suspend fun clearHistory(sessionId: String? = null) {}
    suspend fun sendSegments(session: ChatSession, segments: org.json.JSONArray): Result<MessageEnvelope> {
        val parts = MessageContent.parse(segments)
        return if (parts.all { it.type == "text" }) sendMessage(session.id, session.isGroup, parts.joinToString("") { it.value("text") })
            else Result.failure(UnsupportedOperationException("当前适配器不支持消息段"))
    }
    suspend fun action(action: String, session: ChatSession?, params: org.json.JSONObject): Result<org.json.JSONObject> =
        Result.failure(UnsupportedOperationException("当前适配器不支持此操作"))
}
