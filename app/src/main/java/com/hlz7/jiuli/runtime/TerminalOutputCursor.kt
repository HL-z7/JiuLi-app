package com.hlz7.jiuli.runtime

data class TerminalOutputDelta(val reset: Boolean, val data: String, val more: Boolean = false)

/** Absolute character offsets survive eviction of the native transcript's prefix.
 * Only a new session or an explicit clear may reset xterm's scrollback. */
class TerminalOutputCursor {
    private var session: String? = null
    private var clear = -1L
    private var position = 0L

    @Synchronized fun read(state: TerminalState, chunkSize: Int = 16_384): TerminalOutputDelta {
        require(chunkSize > 0)
        val reset = session != state.sessionId || clear != state.clearGeneration
        if (reset) {
            session = state.sessionId; clear = state.clearGeneration
            position = state.outputOffset
        }
        val missed = (state.outputOffset - position).coerceAtLeast(0)
        val from = (position - state.outputOffset).coerceIn(0L, state.transcript.length.toLong()).toInt()
        var until = (from + chunkSize.toLong()).coerceAtMost(state.transcript.length.toLong()).toInt()
        if (until in 1 until state.transcript.length && Character.isHighSurrogate(state.transcript[until - 1]) &&
            Character.isLowSurrogate(state.transcript[until])) until++
        val data = state.transcript.substring(from, until)
        position = state.outputOffset + until
        return TerminalOutputDelta(reset, if (missed == 0L) data
            else "\r\n\u001b[33m[输出过快，略过 $missed 个字符，保留当前滚动位置]\u001b[0m\r\n$data",
            more = until < state.transcript.length)
    }
}
