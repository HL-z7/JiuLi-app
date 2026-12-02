package com.hlz7.jiuli.runtime

internal object TerminalControlKeys {
    fun character(key: Char): String? = when (key) {
        in 'a'..'z', in 'A'..'Z' -> (key.code and 31).toChar().toString()
        ' ', '@', '2' -> "\u0000"
        '[', '3' -> "\u001b"
        '\\', '4' -> "\u001c"
        ']', '5' -> "\u001d"
        '^', '6' -> "\u001e"
        '_', '/', '7' -> "\u001f"
        '?', '8' -> "\u007f"
        else -> null
    }

    fun arrow(direction: Char, ctrl: Boolean): String =
        if (ctrl) "\u001b[1;5$direction" else "\u001b[$direction"

    // The IME may insert in the middle of a draft. Identify the inserted key without sending the draft.
    fun insertedKey(before: String, after: String): Char? {
        if (after.length != before.length + 1) return null
        var index = 0
        while (index < before.length && before[index] == after[index]) index++
        return if (before.regionMatches(index, after, index + 1, before.length - index)) after[index] else null
    }
}
