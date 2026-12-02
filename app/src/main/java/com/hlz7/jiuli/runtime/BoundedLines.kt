package com.hlz7.jiuli.runtime

import java.io.Reader

/** Process output can be arbitrarily long before a newline. Drain it without accumulating the whole line. */
internal fun Reader.forEachBoundedLine(limit: Int = 8192, consume: (String) -> Unit) {
    require(limit > 0)
    val input = CharArray(4096)
    val line = StringBuilder(minOf(limit, 2048))
    var truncated = false
    var afterCarriageReturn = false
    fun emit() {
        consume(if (truncated) "$line …[本行过长，已截断]" else line.toString())
        line.setLength(0)
        truncated = false
    }
    while (true) {
        val count = read(input)
        if (count < 0) break
        for (index in 0 until count) {
            val char = input[index]
            if (char == '\n' && afterCarriageReturn) { afterCarriageReturn = false; continue }
            afterCarriageReturn = char == '\r'
            if (char == '\n' || char == '\r') emit()
            else if (line.length < limit) line.append(char)
            else truncated = true
        }
    }
    if (line.isNotEmpty() || truncated) emit()
}
