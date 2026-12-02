package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test

class TerminalControlKeysTest {
    @Test fun lettersSymbolsAndArrowsUseTerminalSequences() {
        assertEquals("\u0003", TerminalControlKeys.character('c'))
        assertEquals("\u0004", TerminalControlKeys.character('D'))
        assertEquals("\u000c", TerminalControlKeys.character('l'))
        assertEquals("\u001a", TerminalControlKeys.character('z'))
        assertEquals("\u001b", TerminalControlKeys.character('['))
        assertEquals("\u0000", TerminalControlKeys.character(' '))
        assertEquals("\u001b[D", TerminalControlKeys.arrow('D', false))
        assertEquals("\u001b[1;5D", TerminalControlKeys.arrow('D', true))
        assertNull(TerminalControlKeys.character('中'))
    }

    @Test fun composingCtrlDoesNotSendTheRestOfTheDraft() {
        assertEquals('l', TerminalControlKeys.insertedKey("abc", "ablc"))
        assertEquals('z', TerminalControlKeys.insertedKey("draft", "draftz"))
        assertNull(TerminalControlKeys.insertedKey("draft", "draftzz"))
        assertNull(TerminalControlKeys.insertedKey("abc", "xayz"))
    }
}
