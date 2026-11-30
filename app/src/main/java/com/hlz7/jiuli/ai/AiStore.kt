package com.hlz7.jiuli.ai

import android.content.Context
import android.util.AtomicFile
import com.hlz7.jiuli.protocol.ProtocolSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AiArchive(val settings: AiSettings = AiSettings(),
    val workspaces: List<AiWorkspace> = listOf(AiWorkspace("framework", "JiuLi 框架", framework = true), AiWorkspace("independent", "独立工作区")),
    val sessions: List<AiSession> = emptyList(), val selected: String = "", val providers: List<AiProvider> = emptyList(),
    val activeProvider: String = "")

/** Separate from runtime/config, so a broken or uninstalled framework never blocks AI.
 * API keys, conversations, and workspace metadata are AES-GCM encrypted with Android Keystore. */
class AiStore(context: Context, name: String = "state.enc") {
    init { require(name.matches(Regex("[a-zA-Z0-9.-]+")) && !name.startsWith('.')) }
    private val file = AtomicFile(File(context.applicationContext.filesDir, "ai-assistant/$name"))
    @Synchronized fun load(): AiArchive {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return AiArchive()
        require(maxOf(file.baseFile.length(), File(file.baseFile.path + ".bak").length()) <= 16 * 1024 * 1024) { "AI 历史文件过大" }
        val root = JSONObject(ProtocolSecurity.decrypt(file.openRead().use { it.readBytes().toString(Charsets.UTF_8) }))
        val workspaces = root.getJSONArray("workspaces")
        val sessions = root.getJSONArray("sessions")
        return AiArchive(AiSettings.read(root.getJSONObject("settings")),
            (0 until workspaces.length()).map { AiWorkspace.read(workspaces.getJSONObject(it)) },
            (0 until sessions.length()).map { AiSession.read(sessions.getJSONObject(it)) }, root.optString("selected"),
            root.optJSONArray("providers")?.let { data -> (0 until data.length()).map { AiProvider.read(data.getJSONObject(it)) } }.orEmpty(),
            root.optString("activeProvider"))
    }
    @Synchronized fun save(archive: AiArchive) {
        val json = JSONObject().put("settings", archive.settings.json())
            .put("workspaces", JSONArray().apply { archive.workspaces.forEach { put(it.json()) } })
            .put("sessions", JSONArray().apply { archive.sessions.forEach { put(it.json()) } }).put("selected", archive.selected)
            .put("providers", JSONArray().apply { archive.providers.forEach { put(it.json()) } })
            .put("activeProvider", archive.activeProvider)
        val bytes = json.toString().toByteArray()
        require(bytes.size <= 10 * 1024 * 1024) { "AI 历史达到容量上限，请导出后删除旧会话" }
        file.baseFile.parentFile!!.mkdirs()
        val stream = file.startWrite()
        try { stream.write(ProtocolSecurity.encrypt(bytes.toString(Charsets.UTF_8)).toByteArray()); file.finishWrite(stream) }
        catch (failure: Throwable) { file.failWrite(stream); throw failure }
    }
}
