package com.hlz7.jiuli.runtime

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File

internal enum class ImportDecision { IMPORT, KEEP_LOCAL, CONFLICT }

internal object WorkspacePolicy {
    fun decide(baseline: String?, local: String?, shared: String): ImportDecision = when {
        baseline == null -> ImportDecision.IMPORT
        shared == baseline -> ImportDecision.KEEP_LOCAL
        local == null || local == baseline || local == shared -> ImportDecision.IMPORT
        else -> ImportDecision.CONFLICT
    }
}

/** Last agreed content hashes prevent an old shared copy from undoing a local update. */
internal class WorkspaceIndex(context: Context, tree: Uri) {
    private val file = AtomicFile(File(File(context.filesDir, "workspace-index").apply { mkdirs() }, RuntimeFiles.hash(tree.toString()) + ".json"))
    private val values: JSONObject = try {
        file.openRead().use {
            require(file.baseFile.length() <= 32L * 1024 * 1024) { "共享同步索引过大" }
            JSONObject(it.bufferedReader().readText())
        }
    } catch (_: java.io.FileNotFoundException) { JSONObject() }
    operator fun get(path: String): String? = values.optString(path).takeIf(String::isNotBlank)
    operator fun set(path: String, hash: String) { values.put(path, hash) }
    fun save() {
        val bytes = values.toString().toByteArray()
        require(bytes.size <= 32 * 1024 * 1024) { "共享同步索引超过限制" }
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) }
        catch (failure: Exception) { file.failWrite(stream); throw failure }
    }
}
