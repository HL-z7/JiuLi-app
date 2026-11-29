package com.hlz7.jiuli.ai

import com.hlz7.jiuli.protocol.ProtocolDiscovery
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MarkdownParserTest {
    @Test fun inlineRenderingPreservesFilenamesAndRemovesOnlyRealMarkup() {
        val rendered = com.hlz7.jiuli.ui.markdownInline("**状态**：`false`；my_plugin_name；[文档](https://example.com)",
            androidx.compose.ui.graphics.Color.Blue, androidx.compose.ui.graphics.Color.LightGray)
        assertEquals("状态：false；my_plugin_name；文档", rendered.text)
        assertEquals("外层 内层 文本；同时强调", com.hlz7.jiuli.ui.markdownInline("*外层 **内层** 文本*；***同时强调***",
            androidx.compose.ui.graphics.Color.Blue, androidx.compose.ui.graphics.Color.LightGray).text)
    }
    @Test fun tablesPreserveCodeAndEscapedPipes() {
        val rows = MarkdownParser.parse("| 项 | 当前值 |\n|:---|---:|\n| running | `false` |\n| a\\|b | `x|y` |")
        val table = rows.single() as MarkdownBlock.Table
        assertEquals(listOf("项", "当前值"), table.header)
        assertEquals(listOf(-1, 1), table.alignment)
        assertEquals(listOf("running", "`false`"), table.rows.first())
        assertEquals(listOf("a\\|b", "`x|y`"), table.rows.last())
    }
    @Test fun unfinishedFencesRenderIncrementallyWithoutDroppingSource() {
        val code = MarkdownParser.parse("```kotlin\nval answer = 42\nprintln(answer)").single() as MarkdownBlock.Code
        assertEquals("kotlin", code.language)
        assertEquals("val answer = 42\nprintln(answer)", code.text)
        assertEquals(code, MarkdownParser.parse("```kotlin\nval answer = 42\nprintln(answer)\n```").single())
    }
    @Test fun headingsQuotesTasksAndNestedListsRemainSeparateBlocks() {
        val blocks = MarkdownParser.parse("# 标题\n\n> 引用\n> 第二行\n\n- [x] 完成\n  1. 子项\n\n---")
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals("引用\n第二行", (blocks[1] as MarkdownBlock.Quote).text)
        assertEquals(true, (blocks[2] as MarkdownBlock.ListRow).checked)
        assertEquals(1, (blocks[3] as MarkdownBlock.ListRow).depth)
        assertEquals(MarkdownBlock.Rule, blocks[4])
    }
    @Test fun accountDiscoveryRejectsPlaceholderOnlyWhenNotReturnedByServer() {
        val accounts = ProtocolDiscovery.parse(JSONObject("""{"bots":[{"self_id":12345678,"nickname":"robot"},{"uin":"87654321"},{"self_id":"bad"},{"self_id":12345678}]}"""))
        assertEquals(listOf("12345678", "87654321"), accounts.map { it.id })
        assertFalse(accounts.any { it.id == "10000" })
        assertEquals("robot", accounts.first().name)
    }
}
