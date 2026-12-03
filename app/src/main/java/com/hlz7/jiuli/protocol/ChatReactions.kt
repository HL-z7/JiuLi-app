package com.hlz7.jiuli.protocol

import org.json.JSONArray
import org.json.JSONObject

data class ChatReaction(val emojiId: String, val count: Int)

internal object ChatReactions {
    private const val MARKER = "_app_reaction_update"
    private val number = Regex("[1-9][0-9]{0,17}")
    data class Change(val key: String, val reactions: List<ChatReaction>)

    fun key(session: String, seq: String) = "$session/$seq"
    fun sequence(message: MessageEnvelope): String {
        val raw = runCatching { JSONObject(message.rawJson) }.getOrNull() ?: return ""
        return sequence(raw.optString("seq").ifBlank { raw.optString("message_seq") })
    }
    fun sequence(value: String) = value.takeIf(number::matches).orEmpty()

    fun summary(values: JSONArray): List<ChatReaction> {
        val seen = HashSet<Pair<String, String>>()
        val counts = LinkedHashMap<String, Int>()
        for (i in 0 until minOf(values.length(), 1_000)) {
            val row = values.optJSONObject(i) ?: continue
            val face = sequence(row.optString("faceId"))
            val user = ChatNotices.id(row, "userId", "user_id")
            if (face.isNotBlank() && user.isNotBlank() && seen.add(face to user)) counts[face] = (counts[face] ?: 0) + 1
        }
        return counts.entries.take(12).map { ChatReaction(it.key, it.value) }
    }

    fun socketEvent(event: JSONObject): MessageEnvelope? {
        val group = ChatNotices.id(event, "groupId", "group_id")
        val seq = sequence(event.optString("seq"))
        val records = event.optJSONArray("reactions") ?: return null
        if (group.isBlank() || seq.isBlank()) return null
        val session = "group:$group"
        val raw = JSONObject().put(MARKER, seq).put("reactions", records)
        return MessageEnvelope("", session, "", "", "", true, 0, raw.toString())
    }

    fun change(message: MessageEnvelope): Change? {
        if (!message.rawJson.contains("\"$MARKER\"")) return null
        val raw = runCatching { JSONObject(message.rawJson) }.getOrNull() ?: return null
        val seq = sequence(raw.optString(MARKER))
        val records = raw.optJSONArray("reactions") ?: return null
        return if (seq.isBlank()) null else Change(key(message.sessionId, seq), summary(records))
    }
}
