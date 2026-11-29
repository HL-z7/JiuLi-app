package com.hlz7.jiuli.protocol

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

interface MessageHistoryRepository {
    fun append(profile: String, messages: List<MessageEnvelope>)
    fun saveSessions(profile: String, sessions: List<ChatSession>)
    fun sessions(profile: String): List<ChatSession>
    fun session(profile: String, sessionId: String): ChatSession?
    fun searchSessions(profile: String, query: String): List<ChatSession>
    fun messages(profile: String, sessionId: String, limit: Int = 500): List<MessageEnvelope>
    fun clearSession(profile: String, sessionId: String)
    fun clearAll()
    fun redact(profile: String, sessionId: String, messageId: String) {}
}

object MessageIdentity {
    fun profileKey(config: ProtocolConfig): String {
        require(config.selfId.matches(Regex("[1-9][0-9]{0,19}"))) { "本地消息隔离需要机器人 QQ 号，请补全连接配置" }
        val eventUrl = config.eventWebSocketUrl.ifBlank {
            if (config.kind == ProtocolKind.ICQQ_WEB) config.baseUrl.trimEnd('/')
                .replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "-ws" else ""
        }
        return digest(listOf(config.kind.name, endpoint(config.baseUrl), endpoint(eventUrl), config.selfId))
    }

    fun messageKey(message: MessageEnvelope): String {
        val id = message.id.trim().takeUnless { it.isEmpty() || it == "null" }
        // HTTP acknowledgements and WebSocket echoes may disagree on sender and time, but share the protocol ID.
        return if (id != null) digest(listOf("id", message.sessionId, id)) else digest(listOf(
            "content", message.sessionId, message.timestamp.toString(), message.senderId,
            message.isOutgoing.toString(), message.text
        ))
    }

    fun sessionKey(sessionId: String): String = digest(listOf("session", sessionId))

    private fun endpoint(value: String): String {
        if (value.isBlank()) return ""
        val uri = URI(value)
        val scheme = uri.scheme.lowercase(Locale.ROOT)
        val port = uri.port.takeUnless { it == -1 } ?: if (scheme == "https" || scheme == "wss") 443 else 80
        return "$scheme://${uri.host.lowercase(Locale.ROOT)}:$port${uri.rawPath.orEmpty().trimEnd('/')}"
    }

    private fun digest(parts: List<String>): String {
        val bytes = parts.joinToString("") { "${it.toByteArray(Charsets.UTF_8).size}:$it" }.toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

internal fun mergeMessages(first: List<MessageEnvelope>, second: List<MessageEnvelope>): List<MessageEnvelope> =
    (first + second).distinctBy(MessageIdentity::messageKey).sortedBy { it.timestamp }.takeLast(500)

internal fun sessionOf(message: MessageEnvelope) = ChatSession(
    message.sessionId, message.sessionId.substringAfter(':'), message.sessionId.startsWith("group:"), message.text, message.timestamp
)

internal fun mergeSessions(first: List<ChatSession>, second: List<ChatSession>): List<ChatSession> {
    val sessions = LinkedHashMap<String, ChatSession>()
    (first + second).forEach { session ->
        val previous = sessions[session.id]
        val title = session.title.takeUnless { it.isBlank() || it == session.id.substringAfter(':') }
            ?: previous?.title ?: session.title
        val newest = if (previous == null || session.updatedAt >= previous.updatedAt) session else previous
        sessions[session.id] = newest.copy(title = title, avatar = session.avatar.ifBlank { previous?.avatar.orEmpty() })
    }
    return sessions.values.sortedWith(compareByDescending<ChatSession> { it.updatedAt }.thenBy { it.id })
}
