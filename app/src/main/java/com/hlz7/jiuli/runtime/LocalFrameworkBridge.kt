package com.hlz7.jiuli.runtime

import android.content.Context
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LocalFrameworkBridge(context: Context) {
    private val app = context.applicationContext
    suspend fun call(path: String, body: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        check(RuntimeManager.get(app).state.value.running) { "请先启动本机框架；锅巴配置、沙盒与Redis需要框架进程。无需安装icqq-web。" }
        val directory = directory(app)
        val id = UUID.randomUUID().toString()
        val pending = File(directory, "$id.request")
        val staging = File(directory, "$id.tmp")
        val result = File(directory, "$id.response")
        try {
            staging.writeText(JSONObject().put("path", path).put("created", System.currentTimeMillis()).apply { if (body != null) put("body", body) }.toString())
            check(staging.renameTo(pending))
            withTimeout(30_000) { while (!result.exists()) { delay(100); check(RuntimeManager.get(app).state.value.running) { "框架已停止" } } }
            require(result.length() <= 4 * 1024 * 1024) { "桥接结果过大" }
            JSONObject(result.readText()).also { check(!it.has("error")) { it.optString("error") } }
        } catch (_: TimeoutCancellationException) { error("本机框架桥接未就绪或操作仍在执行。升级App后请重启框架；不要重复提交未确认的写操作。") }
        finally { staging.delete(); pending.delete(); result.delete() }
    }
    companion object {
        fun directory(context: Context): File = WorkspaceMirror.safePrivateDirectory(context.filesDir, File(context.filesDir, "framework-bridge"))
        fun prepare(context: Context) {
            val target = File(directory(context), "app-bridge.mjs")
            context.assets.open("runtime/app-bridge.mjs").use { input -> target.outputStream().use { input.copyTo(it) } }
        }
    }
}
