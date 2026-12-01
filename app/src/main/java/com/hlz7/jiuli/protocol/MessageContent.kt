package com.hlz7.jiuli.protocol

import org.json.JSONArray
import org.json.JSONObject

data class MessagePart(val type: String, val data: JSONObject) {
    fun value(key: String) = data.optString(key).takeUnless { it == "null" }.orEmpty()
    val resourceId get() = value("resid").ifBlank { value("id") }.ifBlank { value("message_id") }
}

object MessageContent {
    internal fun isPokeNotice(raw: JSONObject): Boolean {
        val kind = raw.optString("notice_type")
        return kind in setOf("poke", "group_poke", "friend_poke") ||
            (kind == "notify" && raw.optString("sub_type") == "poke")
    }

    internal fun pokeLabel(raw: JSONObject, selfId: String): String {
        val actor = raw.optString("operator_id").ifBlank { raw.optString("user_id") }
        val target = raw.optString("target_id")
        fun name(id: String, given: String, missing: String) = when {
            id.isNotBlank() && id == selfId -> "我"
            given.isNotBlank() -> given.take(80)
            id.isNotBlank() -> id
            else -> missing
        }
        val from = name(actor, raw.optString("nickname"), "有人")
        val to = name(target, raw.optString("target_name"), "对方")
        return "$from ${raw.optString("action").ifBlank { "戳了戳" }.take(32)} $to${raw.optString("suffix").take(80)}"
    }

    fun preview(raw: JSONObject): String {
        if (isPokeNotice(raw)) return pokeLabel(raw, raw.optString("self_id"))
        val segments = raw.optJSONArray("message") ?: raw.optJSONArray("segments") ?: raw.optJSONArray("raw_segments")
        return if (segments != null && segments.length() > 0) summary(segments)
        else raw.optString("raw_message").ifBlank { raw.optString("text") }
    }
    fun parts(message: MessageEnvelope): List<MessagePart> {
        val raw = runCatching { JSONObject(message.rawJson) }.getOrNull()
        val source = raw?.optJSONArray("message") ?: raw?.optJSONArray("segments")
            ?: raw?.optJSONArray("raw_segments") ?: raw?.optJSONArray("content")
        if (source != null) return parse(source)
        return cq(raw?.optString("raw_message")?.ifBlank { message.text } ?: message.text)
    }

    fun parse(array: JSONArray): List<MessagePart> = (0 until array.length()).mapNotNull { index ->
        val item = array.optJSONObject(index) ?: return@mapNotNull (array.opt(index) as? String)?.let { MessagePart("text", JSONObject().put("text", it)) }
        val type = when (val name = item.optString("type", "unknown")) {
            "multimsg" -> "forward"
            "long_message" -> "long_msg"
            else -> name
        }
        val nested = item.optJSONObject("data")
        val data = if (nested != null && type in setOf("long_msg", "forward", "image", "flash", "bface", "markdown")) {
            JSONObject(item.toString()).apply {
                remove("data")
                nested.keys().forEach { key -> put(key, nested.get(key)) }
            }
        } else nested ?: item
        MessagePart(type, data)
    }

    fun containerNodes(part: MessagePart): JSONArray? =
        (part.data.optJSONArray("data") ?: part.data.optJSONArray("messages") ?: part.data.optJSONArray("nodes"))?.takeIf { it.length() > 0 }

    fun expandedNodes(response: JSONObject): JSONArray =
        response.optJSONArray("messages") ?: response.optJSONArray("items") ?: response.optJSONArray("nodes")
        ?: response.optJSONObject("data")?.let(::expandedNodes)
        ?: response.optJSONArray("message")?.let { JSONArray().put(JSONObject().put("message", it)) }
        ?: JSONArray()

    fun nodeParts(node: JSONObject): JSONArray {
        val row = node.optJSONObject("_app_preview") ?: node
        val nested = row.optJSONObject("data")
        row.optJSONArray("message")?.let { return it }
        row.optJSONArray("content")?.let { return it }
        nested?.optJSONArray("message")?.let { return it }
        nested?.optJSONArray("content")?.let { return it }
        val content = (row.opt("content") as? String) ?: (row.opt("message") as? String)
        return if (!content.isNullOrBlank()) JSONArray().apply {
            cq(content).forEach { put(JSONObject().put("type", it.type).put("data", it.data)) }
        } else JSONArray()
    }

    fun cq(text: String): List<MessagePart> {
        val result = mutableListOf<MessagePart>()
        var end = 0
        Regex("\\[CQ:([a-zA-Z_]+)((?:,[^\\]]*)?)\\]").findAll(text).take(1000).forEach { match ->
            if (match.range.first > end) result += MessagePart("text", JSONObject().put("text", unescape(text.substring(end, match.range.first))))
            val data = JSONObject()
            match.groupValues[2].removePrefix(",").split(',').filter { '=' in it }.forEach {
                data.put(it.substringBefore('='), unescape(it.substringAfter('=')))
            }
            result += MessagePart(match.groupValues[1], data)
            end = match.range.last + 1
        }
        if (end < text.length) result += MessagePart("text", JSONObject().put("text", unescape(text.substring(end))))
        return result
    }

    private fun unescape(value: String) = value.replace("&#91;", "[").replace("&#93;", "]").replace("&#44;", ",").replace("&amp;", "&")
    fun segment(type: String, key: String, value: String): JSONObject = JSONObject().put("type", type).put("data", JSONObject().put(key, value))
    fun summary(array: JSONArray): String = if (parse(array).any { it.type == "node" }) "[合并转发 · ${array.length()} 条]" else parse(array).joinToString("") { part ->
        when (part.type) {
            "text" -> part.value("text")
            "at" -> "@${part.value("qq")}"
            "reply" -> "[引用]"
            "image", "flash", "bface" -> "[图片]"
            "record", "voice" -> "[语音]"
            "forward", "node" -> "[合并转发]"
            "long_msg" -> "[长消息]"
            "video" -> "[视频]"
            "poke" -> "[戳一戳]"
            "face" -> "[表情 ${part.value("id")}]"
            "file" -> "[文件 ${part.value("name")}]"
            "json", "ark", "xml" -> "[卡片]"
            "share" -> "[分享]"
            "contact" -> "[名片]"
            "music" -> "[音乐]"
            "location" -> "[位置]"
            else -> "[${part.type}]"
        }
    }

    fun icqq(array: JSONArray): JSONArray = JSONArray().apply {
        parse(array).forEach { part -> put(JSONObject(part.data.toString()).put("type", part.type)) }
    }

    fun wire(array: JSONArray): JSONArray = JSONArray(array.toString()).apply {
        fun clean(value: Any?) {
            when (value) {
                is JSONObject -> value.keys().asSequence().toList().forEach { key ->
                    if (key.startsWith("_app_")) value.remove(key) else clean(value.opt(key))
                }
                is JSONArray -> for (index in 0 until value.length()) clean(value.opt(index))
            }
        }
        clean(this)
    }

    /** Do not persist outgoing inline media payloads in the encrypted message database. */
    fun historySegments(array: JSONArray): JSONArray = JSONArray(array.toString()).apply {
        fun trim(value: Any?) {
            when (value) {
                is JSONObject -> value.keys().asSequence().toList().forEach { key ->
                    if (value.optString(key).startsWith("base64://")) value.remove(key) else trim(value.opt(key))
                }
                is JSONArray -> for (i in 0 until value.length()) trim(value.opt(i))
            }
        }
        trim(this)
    }
}
