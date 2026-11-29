package com.hlz7.jiuli.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class LogLevelTest {
    @Test fun levelTokensWinOverWordsInMessageBody() {
        assertEquals(LogLevel.INFO, LogLevel.of("04:08:37.519 INFO [Plugin] error-handler.js 已加载"))
        assertEquals(LogLevel.MARK, LogLevel.of("04:08:37.519 MARK [Online] JiuLi 就绪"))
        assertEquals(LogLevel.WARN, LogLevel.of("[WARN] 缺少 ffmpeg"))
        assertEquals(LogLevel.ERROR, LogLevel.of("ERROR: failed"))
        assertEquals(LogLevel.DEBUG, LogLevel.of("DEBUG [Request] response"))
        assertEquals(LogLevel.TRACE, LogLevel.of("TRACE stack"))
        assertEquals(LogLevel.TEXT, LogLevel.of("https://example.invalid/error/info"))
    }
}
