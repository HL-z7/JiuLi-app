package com.hlz7.jiuli.ai

import android.content.Context
import android.util.AtomicFile
import com.hlz7.jiuli.protocol.ProtocolSecurity
import com.hlz7.jiuli.runtime.LocalManagement
import com.hlz7.jiuli.runtime.LogRedactor
import com.hlz7.jiuli.runtime.RuntimeManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class AiCommandRecord(val id: String, val workspace: String, val command: String, val directory: String,
    val state: String = "queued", val output: String = "", val exit: Int? = null, val started: Long = System.currentTimeMillis()) {
    fun json() = JSONObject().put("id", id).put("workspace", workspace).put("command", command).put("directory", directory)
        .put("state", state).put("output", output).put("exit", exit).put("started", started)
}

class AiCommandJobs private constructor(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workers = ConcurrentHashMap<String, Job>()
    private val mutable = MutableStateFlow<List<AiCommandRecord>>(emptyList())
    val state: StateFlow<List<AiCommandRecord>> = mutable
    private val file = AtomicFile(File(app.filesDir, "ai-assistant/commands.enc"))
    private val persistence = Any()
    init { scope.launch {
        synchronized(persistence) {
            runCatching {
                if ((file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) && file.baseFile.length() < 4_000_000) {
                    val data = JSONArray(ProtocolSecurity.decrypt(file.openRead().use { it.readBytes().toString(Charsets.UTF_8) }))
                    val restored = data.objects().map { row -> AiCommandRecord(row.getString("id"), row.getString("workspace"), row.getString("command"),
                        row.optString("directory"), row.optString("state").let { if (it in setOf("running", "queued")) "interrupted" else it },
                        row.optString("output"), if (row.isNull("exit")) null else row.getInt("exit"), row.optLong("started")) }
                    mutable.update { current -> (current + restored.filterNot { old -> current.any { it.id == old.id } }).take(30) }
                }
            }
        }
    } }
    fun start(workspace: AiWorkspace, command: String, directory: String, seconds: Int): String {
        require(command.isNotBlank() && command.length <= 16_000 && seconds in 1..3600)
        val files = AiWorkspaceFiles(app)
        val workingDirectory = files.commandDirectory(workspace, directory)
        val id = UUID.randomUUID().toString()
        mutable.update {
            val combined = listOf(AiCommandRecord(id, workspace.id, LogRedactor.clean(command), directory)) + it
            combined.filter { record -> record.state in setOf("queued", "running") } +
                combined.filter { record -> record.state !in setOf("queued", "running") }.take(30)
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                withTimeout(seconds * 1000L) {
                    val previous = mutable.getAndUpdate { rows -> rows.map { row ->
                        if (row.id == id && row.state == "queued") row.copy(state = "running") else row
                    } }
                    if (previous.none { it.id == id && it.state == "queued" }) return@withTimeout
                    suspend fun execute() {
                        currentCoroutineContext().ensureActive()
                        val process = if (workspace.framework) RuntimeManager.get(app).openShell(
                            "cd ${LocalManagement.quote("/root/jiuli" + directory.takeIf { it.isNotBlank() }?.let { "/$it" }.orEmpty())}\n$command")
                        else RuntimeManager.get(app).openIndependentShell(command, workingDirectory)
                        val owner = currentCoroutineContext()
                        val watcher = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { process.destroy() } }
                        try {
                            process.outputStream.close()
                            val tail = java.util.ArrayDeque<String>()
                            var characters = 0
                            var lastPublished = 0L
                            fun publish() { update(id) { it.copy(output = tail.joinToString("")) } }
                            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line ->
                                owner.ensureActive()
                                val cleaned = LogRedactor.clean(line).takeLast(63_999) + "\n"
                                tail.addLast(cleaned); characters += cleaned.length
                                while (characters > 64_000 && tail.size > 1) characters -= tail.removeFirst().length
                                val now = System.nanoTime()
                                if (now - lastPublished > 100_000_000L) { publish(); lastPublished = now }
                            } }
                            publish()
                            owner.ensureActive()
                            val exit = process.waitFor()
                            update(id) { it.copy(state = if (exit == 0) "completed" else "failed", exit = exit) }
                        } catch (failure: java.io.IOException) { owner.ensureActive(); throw failure }
                        finally {
                            watcher.cancel(); process.destroy()
                            withContext(NonCancellable + Dispatchers.IO) {
                                if (!process.waitFor(6, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
                            }
                        }
                    }
                    if (workspace.framework) RuntimeManager.get(app).withStoppedFiles { execute() } else execute()
                }
            } catch (_: TimeoutCancellationException) { update(id) { it.copy(state = "timed_out") } }
            catch (_: CancellationException) { update(id) { it.copy(state = "cancelled") } }
            catch (failure: Exception) { update(id) { it.copy(state = "failed", output = it.output + LogRedactor.clean(failure.message.orEmpty())) } }
            finally { save(); workers.remove(id) }
        }
        workers[id] = job
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) update(id) { if (it.state in setOf("queued", "running")) it.copy(state = "cancelled") else it }
            workers.remove(id)
            scope.launch { save() }
        }
        scope.launch { save() }
        job.start()
        return id
    }
    fun cancel(id: String, workspace: String) {
        require(record(id, workspace) != null)
        update(id) { if (it.state == "queued") it.copy(state = "cancelled") else it }
        workers[id]?.cancel()
        scope.launch { save() }
    }
    fun record(id: String, workspace: String) = mutable.value.firstOrNull { it.id == id && it.workspace == workspace }
    suspend fun await(id: String, workspace: String, seconds: Int): AiCommandRecord {
        require(record(id, workspace) != null && seconds in 0..3605)
        if (seconds > 0) withTimeoutOrNull(seconds * 1000L) { workers[id]?.join() }
        return record(id, workspace) ?: error("任务不存在")
    }
    private fun update(id: String, transform: (AiCommandRecord) -> AiCommandRecord) { mutable.update { rows -> rows.map { if (it.id == id) transform(it) else it } } }
    private fun save() = synchronized(persistence) {
        runCatching {
            file.baseFile.parentFile!!.mkdirs()
            val stream = file.startWrite()
            try {
                stream.write(ProtocolSecurity.encrypt(JSONArray(mutable.value.map { it.json() }).toString()).toByteArray())
                file.finishWrite(stream)
            } catch (failure: Exception) { file.failWrite(stream); throw failure }
        }
        Unit
    }
    companion object {
        @Volatile private var instance: AiCommandJobs? = null
        fun get(context: Context) = instance ?: synchronized(this) { instance ?: AiCommandJobs(context.applicationContext).also { instance = it } }
    }
}
