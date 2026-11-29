package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test

class TerminalOutputCursorTest {
    @Test fun evictedPrefixNeverResetsViewportAndDoesNotDuplicateRetainedText() {
        val cursor = TerminalOutputCursor()
        val first = TerminalState(sessionId = "session", transcript = "0123456789")
        assertEquals(TerminalOutputDelta(true, "0123456789"), cursor.read(first))
        assertEquals(TerminalOutputDelta(false, ""), cursor.read(first))
        assertEquals(TerminalOutputDelta(false, "ABCDE"),
            cursor.read(first.copy(outputOffset = 5, transcript = "56789ABCDE")))
        val gap = cursor.read(first.copy(outputOffset = 100, transcript = "latest"))
        assertFalse(gap.reset)
        assertTrue(gap.data.contains("略过 85 个字符"))
        assertTrue(gap.data.endsWith("latest"))
    }
    @Test fun onlyClearOrSessionChangeResetsTheTerminal() {
        val cursor = TerminalOutputCursor()
        cursor.read(TerminalState(sessionId = "one", transcript = "data"))
        val cleared = TerminalState(sessionId = "one", clearGeneration = 1, outputOffset = 4)
        assertEquals(TerminalOutputDelta(true, ""), cursor.read(cleared))
        assertEquals(TerminalOutputDelta(false, "next"), cursor.read(cleared.copy(transcript = "next")))
        assertEquals(TerminalOutputDelta(true, "new"), cursor.read(TerminalState(sessionId = "two", transcript = "new")))
    }
}
