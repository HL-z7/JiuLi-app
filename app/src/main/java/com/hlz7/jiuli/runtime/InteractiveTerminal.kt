package com.hlz7.jiuli.runtime

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.DataOutputStream

data class TerminalState(val running: Boolean = false, val transcript: String = "", val error: String? = null,
    val exitCode: Int? = null, val sessionId: String = "", val startedAt: Long = 0, val notice: String? = null,
    val closing: Boolean = false)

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
    private var sessionJob: Job? = null
    val history = TerminalHistory(app)

    @Synchronized fun start() {
        check(sessionJob?.isActive != true) { "请等待上次会话保存与共享同步结束" }
        check(!RuntimeManager.get(app).state.value.busy) { "请等待当前安装或文件操作结束" }
        stopRequested = false
        mutable.value = TerminalState(running = true, sessionId = java.util.UUID.randomUUID().toString(),
            startedAt = System.currentTimeMillis())
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        val frames = Channel<Frame>(32)
        input = frames
        sessionJob = scope.launch {
            var archive: Job? = null
            var writer: Job? = null
            try {
                val owned = RuntimeManager.get(app).openShell("cd /root/jiuli\nexec /bin/bash --noprofile --norc -i", terminal = true)
                process = owned
                if (stopRequested) owned.destroy()
                writer = launch {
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
                    } catch (failure: java.io.IOException) {
                        if (!stopRequested && owned.isAlive) mutable.update { it.copy(error = "终端输入通道失败：${failure.message}") }
                    }
                }
                archive = launch {
                    while (isActive) { delay(3000); saveHistory(0) }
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
            } catch (failure: Exception) {
                if (!stopRequested) mutable.update { it.copy(error = failure.message ?: "交互终端启动失败") }
            } finally {
                mutable.update { it.copy(closing = true) }
                frames.close()
                process?.destroy(); process = null
                writer?.cancelAndJoin(); archive?.cancelAndJoin()
                saveHistory(System.currentTimeMillis())
                mutable.update { it.copy(running = false) }
                val runtime = RuntimeManager.get(app)
                try {
                    if (!runtime.state.value.running && runtime.state.value.workspaceName != null) {
                        runtime.syncWorkspace()
                        mutable.update { it.copy(notice = runtime.state.value.workspaceError?.let { message -> "共享同步失败：$message" }
                            ?: runtime.state.value.workspaceStatus) }
                    } else mutable.update { it.copy(notice = "命令已在 /root/jiuli 执行；共享目录需在停止框架后同步。") }
                } finally { mutable.update { it.copy(closing = false) } }
            }
        }
    }
    fun write(text: String) {
        check(mutable.value.running) { "终端未启动" }
        require(text.toByteArray().size <= 32768) { "单次输入过长" }
        check(input?.trySend(Frame(0, text.toByteArray(Charsets.UTF_8)))?.isSuccess == true) { "终端未启动或输入队列繁忙" }
    }
    fun resize(columns: Int, rows: Int) {
        if (columns !in 1..1000 || rows !in 1..1000) return
        input?.trySend(Frame(1, byteArrayOf((columns shr 8).toByte(), columns.toByte(), (rows shr 8).toByte(), rows.toByte())))
    }
    fun clear() { mutable.update { it.copy(transcript = "") } }
    fun stop() { stopRequested = true; process?.destroy() }
    private fun saveHistory(ended: Long) {
        val current = mutable.value
        if (current.sessionId.isEmpty()) return
        try { history.save(TerminalRecord(current.sessionId, current.startedAt, ended, current.transcript, current.exitCode)) }
        catch (failure: Exception) { mutable.update { it.copy(error = "会话存档失败：${failure.message}") } }
    }
    companion object {
        @Volatile private var instance: InteractiveTerminal? = null
        fun get(context: Context): InteractiveTerminal = instance ?: synchronized(this) {
            instance ?: InteractiveTerminal(context).also { instance = it }
        }
    }
}
