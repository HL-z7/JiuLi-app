package com.hlz7.jiuli.protocol

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatButtonsTest {
    @Test fun nativeKeyboardRowsPreserveActionKindsAndLabels() {
        val value = JSONObject("""{"keyboard":{"rows":[{"buttons":[{"render_data":{"label":"签到"},"action":{"type":2,"data":"#签到"}},{"render_data":{"label":"文档"},"action":{"type":1,"data":"https://example.com"}}]}]}}""")
        val buttons = ChatButtons.parse(value)
        assertEquals(2, buttons.size)
        assertEquals(ChatButton("签到", 2, "#签到"), buttons.first())
        assertEquals(1, buttons.last().type)
    }
    @Test fun callbackButtonsRemainCallbacksAndUnknownJsonIsNotExecutable() {
        assertEquals(0, ChatButtons.parse(JSONObject("""{"rows":[{"buttons":[{"render_data":{"label":"回调"},"action":{"type":0,"data":"opaque"}}]}]}""")).single().type)
        assertTrue(ChatButtons.parse(JSONObject("""{"action":"execute","command":"bad"}""")).isEmpty())
    }
}
