package com.hlz7.jiuli.protocol

import org.json.JSONObject

internal object ChatNotices {
    private val pokes = setOf("poke", "group_poke", "friend_poke", "private_poke", "nudge", "group_nudge", "friend_nudge")
    private val sessionEvents = setOf("group_increase", "group_decrease", "group_ban", "group_admin", "increase", "decrease", "mute")
    private val numericId = Regex("[1-9][0-9]{0,19}")

    fun kind(raw: JSONObject): String {
        val notice = raw.optString("notice_type").lowercase()
        val subtype = raw.optString("sub_type").lowercase()
        val type = raw.optString("type").lowercase()
        return if (notice in pokes || type in pokes || (notice == "notify" && subtype in pokes)) "poke" else notice
    }

    private fun actor(raw: JSONObject) = id(raw, "operator_id", "sender_id", "from_id", "operatorId", "senderId", "user_id")
    private fun target(raw: JSONObject) = id(raw, "target_id", "receiver_id", "to_id", "targetId")

    fun envelope(raw: JSONObject, selfId: String, sessionHint: String? = null): MessageEnvelope? {
        val event = kind(raw)
        if (event != "poke" && event !in sessionEvents) return null
        val self = id(raw, "self_id", "selfId").ifBlank { selfId }
        val actor = actor(raw)
        val subject = id(raw, "user_id", "userId")
        val target = target(raw).ifBlank { if (event != "poke") subject else "" }
        val group = id(raw, "group_id", "groupId")
        val peer = when {
            group.isNotEmpty() -> "group:$group"
            sessionHint != null -> sessionHint
            event != "poke" -> return null
            else -> {
                val explicit = id(raw, "peer_id", "peerId", "privateUserId")
                val other = when {
                    explicit.isNotEmpty() && explicit != self -> explicit
                    actor == self -> target.ifBlank { subject.takeUnless { it == self }.orEmpty() }
                    target == self || target.isEmpty() -> actor
                    else -> ""
                }
                if (other.isBlank()) return null
                "private:$other"
            }
        }
        if (sessionHint != null && peer != sessionHint) return null
        val time = raw.optLong("timestamp", raw.optLong("time"))
        val stableTime = if (time in 1..9_999_999_999L) time * 1000 else time
        val normalized = JSONObject(raw.toString()).put("_app_notice", true)
            .put("notice_type", event).put("self_id", self).put("operator_id", actor).put("target_id", target)
        val text = if (event == "poke") pokeLabel(normalized, self) else {
            val who = name(target.ifBlank { actor }, raw.optString("nickname"), self, "成员")
            val action = when (event) {
                "group_increase", "increase" -> "加入了群聊"
                "group_decrease", "decrease" -> if (raw.optString("sub_type") == "kick") "被移出了群聊" else "退出了群聊"
                "group_ban" -> if (raw.optLong("duration") > 0) "被禁言" else "已解除禁言"
                "group_admin" -> if (raw.optString("sub_type") == "unset") "已解除管理员" else "成为了管理员"
                else -> raw.optString("action").take(40).ifBlank { "群成员状态有变动" }
            }
            if (event == "mute" && raw.optString("raw_message").isNotBlank()) raw.optString("raw_message").take(240)
            else "$who $action"
        }
        val messageId = listOf("message_id", "msg_idx", "event_id").firstNotNullOfOrNull { key ->
            raw.optString(key).takeIf { it.isNotBlank() && it != "null" && it != "0" }?.take(180)
        } ?: "notice:$event:$actor:$target:$stableTime:${text.hashCode()}"
        return MessageEnvelope(messageId, peer, actor, raw.optString("nickname").take(80), text,
            actor.isNotBlank() && actor == self, stableTime.takeIf { it > 0 } ?: System.currentTimeMillis(), normalized.toString())
    }

    fun pokeLabel(raw: JSONObject, self: String): String {
        val from = name(actor(raw), raw.optString("nickname").ifBlank { raw.optString("sender_name") }, self, "有人")
        val to = name(target(raw), raw.optString("target_name"), self, "对方")
        val action = raw.optString("action").takeUnless { it.isBlank() || it == "null" }?.take(32) ?: "戳了戳"
        val suffix = raw.optString("suffix").takeUnless { it == "null" }.orEmpty().take(80)
        return "$from $action $to$suffix"
    }

    fun id(raw: JSONObject, vararg fields: String): String =
        fields.firstNotNullOfOrNull { raw.optString(it).takeIf(numericId::matches) }.orEmpty()

    private fun name(id: String, given: String, self: String, fallback: String): String = when {
        id.isNotBlank() && id == self -> "我"
        given.isNotBlank() && given != "null" -> given.take(80)
        id.isNotBlank() -> id
        else -> fallback
    }
}
