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
    private fun shared(workspace: AiWorkspace, path: String, create: Boolean = false, directory: Boolean = false): Uri {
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
            if (create && index == segments.lastIndex) {
                require(child == null) { "目标已存在，不会覆盖" }
                child = DocumentsContract.createDocument(app.contentResolver, current,
                    if (directory) DocumentsContract.Document.MIME_TYPE_DIR else "text/plain", name)
            }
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
            backup.listFiles().orEmpty().sortedByDescending { it.name }.drop(10).forEach { it.delete() }
            if (workspace.tree.isBlank()) {
                val file = local(workspace, path)
                val atomic = android.util.AtomicFile(file)
                val stream = atomic.startWrite()
                try { stream.write(text.toByteArray()); atomic.finishWrite(stream) } catch (failure: Throwable) { atomic.failWrite(stream); throw failure }
            } else app.contentResolver.openOutputStream(shared(workspace, path), "wt")!!.use { it.write(text.toByteArray()) }
        }
        "已保存；原内容已备份。revision=${RuntimeFiles.hash(text)}"
    }
    internal fun commandDirectory(workspace: AiWorkspace, path: String): File {
        require(workspace.tree.isBlank()) { "SAF 文件夹不能直接作为系统 Shell 目录；可用文件工具或切换到本机工作区" }
        return (if (workspace.framework) runtimeFiles.resolve(parts(path)) else local(workspace, path)).also { require(it.isDirectory) { "命令目录不存在" } }
    }
    suspend fun create(workspace: AiWorkspace, path: String, text: String = "", directory: Boolean = false): String = withContext(Dispatchers.IO) {
        require(parts(path).isNotEmpty() && text.toByteArray().size <= 128_000)
        suspend fun createEntry() {
            if (workspace.tree.isNotBlank()) {
                val document = shared(workspace, path, create = true, directory = directory)
                if (!directory) app.contentResolver.openOutputStream(document, "wt")!!.use { it.write(text.toByteArray()) }
            } else {
                val file = if (workspace.framework) runtimeFiles.resolve(parts(path)) else local(workspace, path)
                require(!file.exists() && file.parentFile!!.isDirectory) { "目标已存在或父目录不存在" }
                if (directory) check(file.mkdir()) { "创建目录失败" }
                else {
                    check(file.createNewFile()) { "目标已存在" }
                    try { file.writeText(text) } catch (failure: Exception) { file.delete(); throw failure }
                }
            }
        }
        if (workspace.framework) com.hlz7.jiuli.runtime.RuntimeManager.get(app).withStoppedFiles {
            createEntry()
            if (!directory && parts(path).firstOrNull() in setOf("config", "data", "plugins")) {
                val prefs = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
                val pending = prefs.getStringSet("pendingLocalFiles", emptySet()).orEmpty() + path
                check(prefs.edit().putStringSet("pendingLocalFiles", pending).commit()) { "文件已创建，但待同步状态保存失败" }
            }
        } else createEntry()
        "已创建 $path"
    }
    suspend fun scan(workspace: AiWorkspace, path: String): List<String> {
        val result = mutableListOf<String>()
        suspend fun walk(current: String, depth: Int) {
            if (depth > 8 || result.size >= 1500) return
            val entries = JSONArray(list(workspace, current))
            for (index in 0 until entries.length()) {
                val row = entries.getJSONObject(index)
                val name = row.getString("name")
                if (name in setOf(".git", "node_modules", ".cache", "build")) continue
                val next = listOf(current, name).filter { it.isNotBlank() }.joinToString("/")
                if (row.getBoolean("directory")) walk(next, depth + 1) else result.add(next)
                if (result.size >= 1500) break
            }
        }
        walk(path, 0)
        return result
    }
}
