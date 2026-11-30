package com.hlz7.jiuli.protocol

import org.json.JSONArray
import org.json.JSONObject

data class ChatButton(val label: String, val type: Int, val value: String)

object ChatButtons {
    fun parse(data: JSONObject): List<ChatButton> {
        val result = mutableListOf<ChatButton>()
        fun visit(value: Any?, depth: Int) {
            if (depth > 8 || result.size >= 32) return
            when (value) {
                is JSONArray -> for (index in 0 until minOf(value.length(), 64)) visit(value.opt(index), depth + 1)
                is JSONObject -> {
                    val action = value.optJSONObject("action")
                    val render = value.optJSONObject("render_data")
                    if (action != null && render != null) {
                        val label = render.optString("label").ifBlank { render.optString("visited_label") }.take(80)
                        if (label.isNotBlank()) result.add(ChatButton(label, action.optInt("type", -1), action.optString("data").take(4000)))
                    } else listOf("rows", "buttons", "keyboard", "data", "content").forEach { key -> visit(value.opt(key), depth + 1) }
                }
            }
        }
        visit(data, 0)
        return result
    }
}
