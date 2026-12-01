package com.hlz7.jiuli

import android.app.Instrumentation
import com.hlz7.jiuli.ai.*
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.RuntimeFiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class AiPowerChecks(private val owner: Instrumentation) {
    fun run(): Unit = runBlocking {
        val app = owner.targetContext
        val id = UUID.randomUUID().toString()
        val workspace = AiWorkspace("power-$id", "权限测试")
        val directory = File(app.filesDir, "ai-workspaces/${workspace.id}").apply { mkdirs() }
        val file = File(directory, "power.txt").apply { writeText("initial") }
        val stateName = "power-$id.enc"
        val agent = AiAgent(app, ProtocolController.get(app), stateName)
        val steps = AtomicInteger()
        var denied = false
        var answered = false
        val resumeRequests = AtomicInteger()
        var preservedResult = false
        AiChecks.FixtureServer { request ->
            val history = request.getJSONArray("messages").objects()
            val prompt = history.last { it.getString("role") == "user" }.getString("content")
            val last = history.last()
            if (prompt == "resume-fixture") {
                when (resumeRequests.incrementAndGet()) {
                    1 -> tool("read-before-failure", "read_file", JSONObject().put("path", "power.txt"))
                    2 -> JSONObject() // A malformed model response interrupts the turn after the tool completed.
                    else -> {
                        preservedResult = history.count { it.getString("role") == "user" && it.getString("content") == prompt } == 1 &&
                            last.optString("tool_call_id") == "read-before-failure" && last.getString("content").contains("workspace-edit")
                        answer("从检查点恢复")
                    }
                }
            } else if (prompt == "question") {
                if (last.getString("role") == "user") tool("question-1", "ask_user", JSONObject().put("question", "如何继续？").put("options", JSONArray().put("只诊断").put("修复")))
                else { answered = last.getString("content") == "只诊断"; answer("已收到回答") }
            } else if (prompt == "unlimited") {
                val step = steps.incrementAndGet()
                if (step <= 20) tool("step-$step", "read_file", JSONObject().put("path", "power.txt"))
                else answer("二十轮完成")
            } else if (last.getString("role") == "user") {
                tool("write-${steps.incrementAndGet()}", "write_file", JSONObject().put("path", "power.txt")
                    .put("revision", RuntimeFiles.hash(file.readText())).put("content", prompt))
            } else {
                if (prompt == "read-only") denied = last.getString("content").contains("只读")
                answer("权限验证完成")
            }
        }.use { server ->
            try {
                withTimeout(10_000) { agent.state.first { !it.loading } }
                val settings = AiSettings("http://127.0.0.1:${server.port}/v1", "fixture-key", "fixture",
                    streaming = false, allowLanHttp = true, permission = AiPermission.FULL, rounds = 0)
                agent.configure(settings); agent.workspace(workspace); agent.newSession(workspace.id)
                agent.send("unlimited")
                withTimeout(45_000) { agent.state.first { !it.busy } }
                check(agent.state.value.error == null) { agent.state.value.error.orEmpty() }
                check(steps.get() == 21) { "正常工具调用仍被轮数上限截断" }
                agent.send("full-control")
                withTimeout(15_000) { agent.state.first { !it.busy || it.approval != null } }
                check(agent.state.value.approval == null) { "完全控制仍要求逐次确认" }
                check(file.readText() == "full-control")
                agent.configure(settings.copy(permission = AiPermission.READ_ONLY))
                agent.send("read-only")
                withTimeout(15_000) { agent.state.first { !it.busy } }
                check(denied && file.readText() == "full-control") { "只读模式未阻止模型直接返回的写入调用" }
                agent.configure(settings.copy(permission = AiPermission.WORKSPACE))
                agent.send("workspace-edit")
                withTimeout(15_000) { agent.state.first { !it.busy || it.approval != null } }
                check(agent.state.value.approval == null && file.readText() == "workspace-edit")
                agent.send("question")
                val question = withTimeout(10_000) { agent.state.first { it.question != null }.question!! }
                question.response.complete("只诊断")
                withTimeout(10_000) { agent.state.first { !it.busy } }
                check(answered) { "用户回答未回传到工具链" }
                agent.send("resume-fixture")
                withTimeout(15_000) { agent.state.first { !it.busy } }
                check(agent.state.value.error != null && agent.state.value.archive.sessions.first().interrupted)
                agent.retry()
                withTimeout(15_000) { agent.state.first { !it.busy } }
                check(preservedResult && resumeRequests.get() == 3 && agent.state.value.error == null &&
                    !agent.state.value.archive.sessions.first().interrupted) { "重试没有沿用已完成工具的结果" }
                agent.saveProvider("saved", settings.copy(permission = AiPermission.FULL))
                val provider = agent.state.value.archive.providers.single()
                agent.configure(settings.copy(permission = AiPermission.READ_ONLY))
                agent.useProvider(provider.id)
                check(agent.state.value.archive.settings.permission == AiPermission.READ_ONLY) { "切换渠道意外提升权限" }
            } finally {
                agent.close()
                directory.deleteRecursively()
                File(app.filesDir, "ai-file-backups/${workspace.id}").deleteRecursively()
                File(app.filesDir, "ai-assistant/$stateName").delete()
            }
        }
    }
    private fun answer(text: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", text))))
    private fun tool(id: String, name: String, args: JSONObject) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
        JSONObject().put("role", "assistant").put("content", "").put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function")
            .put("function", JSONObject().put("name", name).put("arguments", args.toString())))))))
}
