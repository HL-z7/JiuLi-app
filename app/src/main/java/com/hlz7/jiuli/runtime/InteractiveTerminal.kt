package com.hlz7.jiuli.runtime

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.DataOutputStream

data class TerminalState(val running: Boolean = false, val transcript: String = "", val error: String? = null, val exitCode: Int? = null)

/** A real persistent PTY. Input bytes are delivered to the active shell/program, not run as one-off jobs. */
class InteractiveTerminal private constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(TerminalState())
    val state: StateFlow<TerminalState> = mutable
    @Volatile private var process: Process? = null
    private data class Frame(val type: Int, val data: ByteArray)
    private var input: Channel<Frame>? = null
    private var stopRequested = false

    @Synchronized fun start() {
        if (mutable.value.running) return
        check(!RuntimeManager.get(app).state.value.busy) { "请等待当前安装或文件操作结束" }
        stopRequested = false
        mutable.update { it.copy(running = true, error = null, exitCode = null) }
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        val frames = Channel<Frame>(32)
        input = frames
        scope.launch {
            try {
                val owned = RuntimeManager.get(app).openShell("cd /root/jiuli\nexec /bin/bash --noprofile --norc -i", terminal = true)
                process = owned
                if (stopRequested) owned.destroy()
                val writer = launch {
                    try {
                        DataOutputStream(owned.outputStream).use { output ->
                            for (frame in frames) {
                                var offset = 0
                                while (offset < frame.data.size) {
                                    val count = minOf(8192, frame.data.size - offset)
                                    output.writeByte(frame.type); output.writeInt(count); output.write(frame.data, offset, count)
                                    offset += count
                                }
                                output.flush()
                            }
                        }
                    } catch (_: java.io.IOException) { /* PTY has exited. */ }
                }
                owned.inputStream.reader(Charsets.UTF_8).use { reader ->
                    val chars = CharArray(4096)
                    while (true) {
                        val n = reader.read(chars)
                        if (n < 0) break
                        mutable.update { it.copy(transcript = (it.transcript + String(chars, 0, n)).takeLast(200_000)) }
                    }
                }
                val code = owned.waitFor()
                mutable.update { it.copy(exitCode = code) }
                frames.close(); writer.cancelAndJoin()
            } catch (failure: Exception) {
                if (!stopRequested) mutable.update { it.copy(error = failure.message ?: "交互终端启动失败") }
            } finally {
                frames.close()
                process?.destroy(); process = null
                mutable.update { it.copy(running = false) }
            }
        }
    }
    fun write(text: String) {
        require(text.toByteArray().size <= 32768) { "单次输入过长" }
        check(input?.trySend(Frame(0, text.toByteArray(Charsets.UTF_8)))?.isSuccess == true) { "终端未启动或输入队列繁忙" }
    }
    fun resize(columns: Int, rows: Int) {
        if (columns !in 1..1000 || rows !in 1..1000) return
        input?.trySend(Frame(1, byteArrayOf((columns shr 8).toByte(), columns.toByte(), (rows shr 8).toByte(), rows.toByte())))
    }
    fun clear() { mutable.update { it.copy(transcript = "") } }
    fun stop() { stopRequested = true; process?.destroy() }
    companion object {
        @Volatile private var instance: InteractiveTerminal? = null
        fun get(context: Context): InteractiveTerminal = instance ?: synchronized(this) {
            instance ?: InteractiveTerminal(context).also { instance = it }
        }
    }
}
