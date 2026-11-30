package com.hlz7.jiuli

import android.app.Instrumentation
import android.system.Os
import com.hlz7.jiuli.ai.*
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.RuntimeFiles
import com.hlz7.jiuli.runtime.RuntimeManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Local HTTP fixture only. No external model, QQ endpoint, or user API key. */
class AiChecks(private val owner: Instrumentation) {
    private val app get() = owner.targetContext
    fun run(useFramework: Boolean = true): Unit = runBlocking {
        val nonce = UUID.randomUUID().toString()
        val workspace = AiWorkspace("test-$nonce", "独立 AI 测试")
        val directory = File(app.filesDir, "ai-workspaces/${workspace.id}").apply { mkdirs() }
        val document = File(directory, "fixture.txt").apply { writeText("original") }
        val stateName = "test-$nonce.enc"
        val stateFile = File(app.filesDir, "ai-assistant/$stateName")
        val outside = File(app.cacheDir, "ai-outside-$nonce").apply { writeText("outside") }
        val link = File(directory, "outside.txt")
        val agent = AiAgent(app, ProtocolController.get(app), stateName)
        val files = AiWorkspaceFiles(app)
        try {
            val tools = AiTools(app, ProtocolController.get(app))
            val commandArgs = JSONObject().put("command", "printf 'ai-command-ok\\n'; pwd").put("directory", "plugins")
            check(runCatching { tools.execute(workspace, "run_command", commandArgs) }.isFailure)
            val commandWorkspace = if (useFramework) AiWorkspace("framework", "JiuLi", framework = true) else workspace
            if (!useFramework) commandArgs.put("directory", "")
            val commandOutput = JSONObject(tools.execute(commandWorkspace, "run_command", commandArgs))
            check(commandOutput.getInt("exit") == 0 && commandOutput.getString("output").contains("ai-command-ok"))
            val command = launch(Dispatchers.IO) { tools.execute(commandWorkspace, "run_command", JSONObject().put("command", "sleep 30")) }
            delay(400)
            withTimeout(5000) { command.cancelAndJoin() }
            check(!RuntimeManager.get(app).state.value.busy) { "AI 命令取消后运行锁未释放" }
            withTimeout(5000) { agent.state.first { !it.loading } }
            check(files.read(workspace, "fixture.txt") == "original")
            check(runCatching { files.read(workspace, "../${outside.name}") }.isFailure)
            Os.symlink(outside.path, link.path)
            check(runCatching { files.read(workspace, "outside.txt") }.isFailure)
            java.nio.file.Files.delete(link.toPath())
            check(runCatching { files.write(workspace, "fixture.txt", "bad", "stale") }.isFailure)
            files.create(workspace, "created", directory = true)
            files.create(workspace, "created/example.txt", "one\nneedle\nthree")
            check(runCatching { files.create(workspace, "created/example.txt", "overwrite") }.isFailure)
            val revision = RuntimeFiles.hash(files.read(workspace, "created/example.txt"))
            tools.execute(workspace, "patch_file", JSONObject().put("path", "created/example.txt").put("revision", revision).put("find", "needle").put("replace", "replacement"))
            check(files.read(workspace, "created/example.txt").contains("replacement"))
            val search = JSONObject(tools.execute(workspace, "search_files", JSONObject().put("query", "replacement")))
            check(search.getJSONArray("matches").objects().any { it.optString("path") == "created/example.txt" }) { "搜索结果无目标文件：$search" }
            val background = JSONObject(tools.execute(workspace, "run_command", JSONObject().put("command", "sleep 15").put("background", true)))
            tools.execute(workspace, "cancel_command", JSONObject().put("id", background.getString("id")))
            val cancelled = JSONObject(tools.execute(workspace, "command_result", JSONObject().put("id", background.getString("id")).put("wait_seconds", 5)))
            check(cancelled.getString("state") == "cancelled") { "后台取消未结束：$cancelled" }
            val requests = AtomicInteger()
            FixtureServer { request ->
                val history = request.getJSONArray("messages")
                val last = history.getJSONObject(history.length() - 1)
                val users = (0 until history.length()).map { history.getJSONObject(it) }.filter { it.optString("role") == "user" }
                val prompt = users.last().getString("content")
                requests.incrementAndGet()
                if (last.getString("role") == "tool") {
                    if (last.getString("tool_call_id") == "read-1") {
                        val revision = JSONObject(last.getString("content")).getString("revision")
                        tool("write-1", "write_file", JSONObject().put("path", "fixture.txt").put("revision", revision).put("content", "repaired"))
                    } else answer("处理完成")
                } else if (prompt.contains("first")) tool("read-1", "read_file", JSONObject().put("path", "fixture.txt"))
                else tool("write-${requests.get()}", "write_file", JSONObject().put("path", "fixture.txt")
                    .put("revision", RuntimeFiles.hash("repaired")).put("content", "must not be written"))
            }.use { server ->
                agent.configure(AiSettings("http://127.0.0.1:${server.port}/v1", "fixture-only-key", "fixture-model",
                    streaming = false, allowLanHttp = true))
                agent.workspace(workspace); agent.newSession(workspace.id)
                agent.send("first repair")
                val approval = withTimeout(10_000) { agent.state.first { it.approval != null }.approval!! }
                check(document.readText() == "original") { "写入在用户确认前发生" }
                check(approval.detail.contains("original") && approval.detail.contains("repaired"))
                approval.response.complete(true)
                withTimeout(10_000) { agent.state.first { !it.busy } }
                check(agent.state.value.error == null) { agent.state.value.error.orEmpty() }
                check(document.readText() == "repaired")
                val backups = File(app.filesDir, "ai-file-backups/${workspace.id}/${RuntimeFiles.hash("fixture.txt")}")
                check(backups.listFiles().orEmpty().any { it.readText() == "original" }) { "修改未创建备份" }
                agent.send("reject second repair")
                withTimeout(10_000) { agent.state.first { it.approval != null }.approval!!.response.complete(false) }
                withTimeout(10_000) { agent.state.first { !it.busy } }
                check(document.readText() == "repaired") { "拒绝后仍修改文件" }
                agent.send("cancel while waiting")
                withTimeout(10_000) { agent.state.first { it.approval != null } }
                agent.cancel()
                withTimeout(10_000) { agent.state.first { !it.busy } }
                check(document.readText() == "repaired")
                val session = agent.state.value.archive.sessions.single()
                val history = JSONArray(session.messages)
                val callIds = mutableListOf<String>()
                val resultIds = mutableListOf<String>()
                for (i in 0 until history.length()) {
                    val row = history.getJSONObject(i)
                    if (row.optString("role") == "tool") resultIds.add(row.getString("tool_call_id"))
                    val calls = row.optJSONArray("tool_calls") ?: continue
                    for (j in 0 until calls.length()) callIds.add(calls.getJSONObject(j).getString("id"))
                }
                check(callIds == resultIds) { "取消或拒绝后工具历史不成对" }
                val plain = stateFile.readText()
                check(!plain.contains("fixture-only-key") && !plain.contains("original") && !plain.contains("first repair"))
                val loaded = AiStore(app, stateName).load()
                check(loaded.settings.key == "fixture-only-key" && loaded.sessions.single().messages == session.messages)
                check(stateFile.renameTo(File(stateFile.path + ".bak")))
                check(AiStore(app, stateName).load().sessions.single().messages == session.messages) { "原子保存中断后未恢复备份" }
                val modified = plain.toCharArray().apply { this[lastIndex - 3] = if (this[lastIndex - 3] == 'A') 'B' else 'A' }
                stateFile.writeText(String(modified))
                check(runCatching { AiStore(app, stateName).load() }.isFailure) { "加密状态被篡改后未拒绝" }
            }
        } finally {
            agent.close()
            if (java.nio.file.Files.isSymbolicLink(link.toPath())) java.nio.file.Files.delete(link.toPath())
            directory.deleteRecursively()
            File(app.filesDir, "ai-file-backups/${workspace.id}").deleteRecursively()
            stateFile.delete(); File(stateFile.path + ".bak").delete(); File(stateFile.path + ".new").delete()
            outside.delete()
        }
    }
    private fun answer(text: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", text))))
    private fun tool(id: String, name: String, args: JSONObject) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
        JSONObject().put("role", "assistant").put("content", "").put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function")
            .put("function", JSONObject().put("name", name).put("arguments", args.toString())))))))

    internal class FixtureServer(private val handler: (JSONObject) -> JSONObject) : AutoCloseable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        private val thread = Thread {
            while (!server.isClosed) try {
                server.accept().use { socket ->
                    socket.soTimeout = 10_000
                    val input = socket.getInputStream().buffered()
                    fun line(): String {
                        val result = StringBuilder()
                        while (true) {
                            val next = input.read()
                            if (next < 0 || next == 10) break
                            if (next != 13) result.append(next.toChar())
                            require(result.length < 16_000)
                        }
                        return result.toString()
                    }
                    line()
                    var length = 0
                    while (true) { val header = line(); if (header.isBlank()) break
                        if (header.startsWith("Content-Length:", true)) length = header.substringAfter(':').trim().toInt() }
                    require(length in 1..1_000_000)
                    val data = ByteArray(length)
                    var position = 0
                    while (position < length) { val count = input.read(data, position, length - position); check(count > 0); position += count }
                    val reply = handler(JSONObject(data.toString(Charsets.UTF_8))).toString().toByteArray()
                    socket.getOutputStream().use {
                        it.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${reply.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        it.write(reply); it.flush()
                    }
                }
            } catch (failure: Exception) { if (!server.isClosed) throw failure }
        }.apply { isDaemon = true; start() }
        override fun close() { server.close(); thread.join(2000) }
    }
}
