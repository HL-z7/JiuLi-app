package com.hlz7.jiuli.ai

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.hlz7.jiuli.runtime.RuntimeFiles
import com.hlz7.jiuli.runtime.WorkspaceMirror
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

class AiWorkspaceFiles(private val app: Context) {
    private val runtimeFiles by lazy { RuntimeFiles(app) }
    private fun parts(path: String): List<String> {
        require(!path.startsWith('/') && path.length <= 1000)
        return path.split('/').filter { it.isNotEmpty() }.also { require(it.size <= 32 && it.all(WorkspaceMirror::isSafeName)) { "工作区路径无效" } }
    }
    private fun local(workspace: AiWorkspace, path: String): File {
        require(workspace.id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        val anchor = WorkspaceMirror.safePrivateDirectory(app.filesDir, File(app.filesDir, "ai-workspaces/${workspace.id}"))
        var file = anchor
        for (part in parts(path)) { file = File(file, part); require(!Files.isSymbolicLink(file.toPath())) }
        require(file.canonicalFile.toPath().startsWith(anchor.canonicalFile.toPath()))
        return file
    }
    private fun shared(workspace: AiWorkspace, path: String, create: Boolean = false): Uri {
        val tree = Uri.parse(workspace.tree)
        var current = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val segments = parts(path)
        for ((index, name) in segments.withIndex()) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(current))
            var child: Uri? = null
            app.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                while (it.moveToNext()) if (it.getString(1) == name) {
                    require(child == null) { "目录中有重名文件，请先整理" }
                    child = DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
                }
            }
            if (child == null && create && index == segments.lastIndex)
                child = DocumentsContract.createDocument(app.contentResolver, current, "text/plain", name)
            current = child ?: error("文件不存在：$path")
        }
        return current
    }
    suspend fun list(workspace: AiWorkspace, path: String): String = withContext(Dispatchers.IO) {
        if (workspace.framework) return@withContext JSONArray().apply {
            runtimeFiles.list(parts(path), false).take(300).forEach { put(JSONObject().put("name", it.name).put("directory", it.isDirectory).put("bytes", it.size)) }
        }.toString()
        if (workspace.tree.isBlank()) return@withContext JSONArray().apply {
            local(workspace, path).listFiles().orEmpty().filterNot { Files.isSymbolicLink(it.toPath()) }.take(300).forEach {
                put(JSONObject().put("name", it.name).put("directory", it.isDirectory).put("bytes", it.length()))
            }
        }.toString()
        val parent = shared(workspace, path)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(Uri.parse(workspace.tree), DocumentsContract.getDocumentId(parent))
        val result = JSONArray()
        app.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use {
            while (it.moveToNext() && result.length() < 300) result.put(JSONObject().put("name", it.getString(0))
                .put("directory", it.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR).put("bytes", it.getLong(2)))
        }
        result.toString()
    }
    suspend fun read(workspace: AiWorkspace, path: String): String = withContext(Dispatchers.IO) {
        require(parts(path).isNotEmpty())
        if (workspace.framework) return@withContext runtimeFiles.read(parts(path), false).text.also {
            require(it.toByteArray().size <= 128_000) { "AI 单文件读取上限为 128 KB，请选更小的文件" }
        }
        val bytes = if (workspace.tree.isBlank()) {
            val file = local(workspace, path)
            require(file.isFile && file.length() <= 128_000)
            file.readBytes()
        } else app.contentResolver.openInputStream(shared(workspace, path))!!.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (output.size() <= 128_000) {
                val count = stream.read(buffer, 0, minOf(buffer.size, 128_001 - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        require(bytes.size <= 128_000) { "AI 单文件读取上限为 128 KB" }
        WorkspaceMirror.decodeTextPreview(bytes, 128_000)
    }
    suspend fun write(workspace: AiWorkspace, path: String, text: String, expected: String): String = withContext(Dispatchers.IO) {
        require(parts(path).isNotEmpty() && text.toByteArray().size <= 128_000)
        if (workspace.framework) {
            runtimeFiles.write(parts(path), false, text, expected)
        } else {
            // Only existing text files are editable, so a read/hash and preview always precede writes.
            val previous = read(workspace, path)
            check(RuntimeFiles.hash(previous) == expected) { "文件已变化，请重新读取" }
            val backup = File(app.filesDir, "ai-file-backups/${workspace.id}/${RuntimeFiles.hash(path)}")
            backup.mkdirs(); File(backup, "${System.currentTimeMillis()}.bak").writeText(previous)
            if (workspace.tree.isBlank()) {
                val file = local(workspace, path)
                val atomic = android.util.AtomicFile(file)
                val stream = atomic.startWrite()
                try { stream.write(text.toByteArray()); atomic.finishWrite(stream) } catch (failure: Throwable) { atomic.failWrite(stream); throw failure }
            } else app.contentResolver.openOutputStream(shared(workspace, path), "wt")!!.use { it.write(text.toByteArray()) }
        }
        "已保存；原内容已备份。revision=${RuntimeFiles.hash(text)}"
    }
}
