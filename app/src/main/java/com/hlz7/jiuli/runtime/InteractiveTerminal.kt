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
    val closing: Boolean = false, val opening: Boolean = false,
    val outputOffset: Long = 0, val clearGeneration: Long = 0)

/** A real persistent PTY. Input bytes are delivered to the active shell/program, not run as one-off jobs. */
class InteractiveTerminal private constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(TerminalState())
    val state: StateFlow<TerminalState> = mutable
    @Volatile private var process: Process? = null
    private data class Frame(val type: Int, val data: ByteArray)
    private var input: Channel<Frame>? = null
    @Volatile private var stopRequested = false
    private var sessionJob: Job? = null
    @Volatile private var dimensions = 100 to 28
    private val outputLock = Any()
    private val pendingOutput = StringBuilder()
    private var pendingDropped = 0L
    val history = TerminalHistory(app)

    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    @Synchronized fun start() {
        check(sessionJob?.isActive != true) { "请等待上次会话保存与共享同步结束" }
        stopRequested = false
        mutable.value = TerminalState(running = true, opening = true, sessionId = java.util.UUID.randomUUID().toString(),
            startedAt = System.currentTimeMillis())
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        val frames = Channel<Frame>(32)
        input = frames
        sessionJob = scope.launch(start = CoroutineStart.ATOMIC) {
            var archive: Job? = null
            var writer: Job? = null
            var publisher: Job? = null
            var opened = false
            try {
                val size = dimensions
                val owned = RuntimeManager.get(app).openTerminal("""
                    cd /root/jiuli
                    export COLORTERM=truecolor CLICOLOR=1 FORCE_COLOR=1
                    export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=color.ui GIT_CONFIG_VALUE_0=auto
                    rc=${'$'}(mktemp /tmp/jiuli-shell.XXXXXX)
                    cat > "${'$'}rc" <<'JIULI_RC'
                    alias ls='ls --color=auto'
                    alias grep='grep --color=auto'
                    PS1='\[\e[38;5;111m\]\w\[\e[0m\] \[\e[38;5;213m\]❯\[\e[0m\] '
                    rm -f -- "${'$'}{BASH_SOURCE[0]}"
                    JIULI_RC
                    exec /bin/bash --noprofile --rcfile "${'$'}rc" -i
                """.trimIndent(), size.first, size.second)
                opened = true
                process = owned
                resize(dimensions.first, dimensions.second)
                mutable.update { it.copy(opening = false, error = null) }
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
                    var saved: String? = null
                    while (isActive) {
                        delay(3000)
                        val transcript = state.value.transcript
                        if (saved != transcript) { saveHistory(0); saved = transcript }
                    }
                }
                publisher = launch {
                    while (isActive) {
                        delay(60)
                        publishOutput()
                    }
                }
                owned.inputStream.reader(Charsets.UTF_8).use { reader ->
                    val chars = CharArray(4096)
                    while (true) {
                        val n = reader.read(chars)
                        if (n < 0) break
                        synchronized(outputLock) {
                            pendingOutput.append(chars, 0, n)
                            if (pendingOutput.length > MAX_TRANSCRIPT + 32_768) {
                                val removed = cutPrefix(pendingOutput)
                                pendingOutput.delete(0, removed)
                                pendingDropped += removed
                            }
                        }
                    }
                }
                val code = owned.waitFor()
                mutable.update { it.copy(exitCode = code) }
            } catch (failure: Exception) {
                if (!stopRequested) mutable.update { it.copy(error = failure.message ?: "交互终端启动失败") }
            } finally { withContext(NonCancellable) {
                mutable.update { it.copy(closing = true) }
                frames.close()
                process?.destroy(); process = null
                writer?.cancelAndJoin(); archive?.cancelAndJoin()
                publisher?.cancelAndJoin()
                publishOutput()
                if (opened) saveHistory(System.currentTimeMillis())
                mutable.update { it.copy(running = false, opening = false) }
                val runtime = RuntimeManager.get(app)
                try {
                    if (opened && !runtime.state.value.running && runtime.state.value.workspaceName != null) {
                        runtime.syncWorkspace()
                        mutable.update { it.copy(notice = runtime.state.value.workspaceError?.let { message -> "共享同步失败：$message" }
                            ?: runtime.state.value.workspaceStatus) }
                    } else mutable.update { it.copy(notice = "命令已在 /root/jiuli 执行；共享目录需在停止框架后同步。") }
                } finally { mutable.update { it.copy(closing = false) } }
            } }
        }
    }
    fun write(text: String) {
        check(mutable.value.running && !mutable.value.opening) { "终端正在准备，请等待提示符出现" }
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 32768) { "单次输入过长" }
        check(input?.trySend(Frame(0, bytes))?.isSuccess == true) { "终端未启动或输入队列繁忙" }
    }
    fun resize(columns: Int, rows: Int) {
        if (columns !in 1..1000 || rows !in 1..1000) return
        dimensions = columns to rows
        input?.trySend(Frame(1, byteArrayOf((columns shr 8).toByte(), columns.toByte(), (rows shr 8).toByte(), rows.toByte())))
    }
    private fun cutPrefix(text: CharSequence): Int {
        val cut = (text.length - MAX_TRANSCRIPT).coerceAtLeast(0)
        return if (cut > 0 && Character.isHighSurrogate(text[cut - 1]) && Character.isLowSurrogate(text[cut])) cut + 1 else cut
    }
    private fun publishOutput() = synchronized(outputLock) {
        if (pendingOutput.isEmpty()) return@synchronized
        val suffix = pendingOutput.toString()
        mutable.update { previous ->
            val discarded = if (pendingDropped > 0) previous.transcript.length.toLong() + pendingDropped else 0
            val joined = if (pendingDropped > 0) suffix else previous.transcript + suffix
            val cut = cutPrefix(joined)
            previous.copy(transcript = if (cut > 0) joined.substring(cut) else joined,
                outputOffset = previous.outputOffset + discarded + cut)
        }
        pendingOutput.setLength(0)
        pendingDropped = 0
    }
    fun clear() = synchronized(outputLock) {
        mutable.update {
            it.copy(transcript = "", outputOffset = it.outputOffset + it.transcript.length + pendingDropped + pendingOutput.length,
                clearGeneration = it.clearGeneration + 1)
        }
        pendingOutput.setLength(0)
        pendingDropped = 0
    }
    @Synchronized fun stop() {
        stopRequested = true
        val owned = process
        if (owned == null) sessionJob?.cancel()
        else scope.launch {
            owned.destroy()
            if (!owned.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) owned.destroyForcibly()
        }
    }
    private fun saveHistory(ended: Long) {
        val current = mutable.value
        if (current.sessionId.isEmpty()) return
        try { history.save(TerminalRecord(current.sessionId, current.startedAt, ended, current.transcript, current.exitCode)) }
        catch (failure: Exception) { mutable.update { it.copy(error = "会话存档失败：${failure.message}") } }
    }
    companion object {
        private const val MAX_TRANSCRIPT = 200_000
        @Volatile private var instance: InteractiveTerminal? = null
        fun get(context: Context): InteractiveTerminal = instance ?: synchronized(this) {
            instance ?: InteractiveTerminal(context).also { instance = it }
        }
    }
}
