package com.hlz7.jiuli.runtime

data class TerminalOutputDelta(val reset: Boolean, val data: String)

/** Absolute character offsets survive eviction of the native transcript's prefix.
 * Only a new session or an explicit clear may reset xterm's scrollback. */
class TerminalOutputCursor {
    private var session: String? = null
    private var clear = -1L
    private var position = 0L

    @Synchronized fun read(state: TerminalState): TerminalOutputDelta {
        val reset = session != state.sessionId || clear != state.clearGeneration
        if (reset) {
            session = state.sessionId; clear = state.clearGeneration
            position = state.outputOffset
        }
        val missed = (state.outputOffset - position).coerceAtLeast(0)
        val from = (position - state.outputOffset).coerceIn(0L, state.transcript.length.toLong()).toInt()
        val data = state.transcript.substring(from)
        position = state.outputOffset + state.transcript.length
        return TerminalOutputDelta(reset, if (missed == 0L) data
            else "\r\n\u001b[33m[输出过快，略过 $missed 个字符，保留当前滚动位置]\u001b[0m\r\n$data")
    }
}
