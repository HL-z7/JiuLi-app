package com.hlz7.jiuli.runtime

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class EditableDocument(val text: String, val revision: String)

class RuntimeFiles(context: Context) {
    private val app = context.applicationContext
    private val runtime = RuntimeManager.get(app)
    private val mirror = WorkspaceMirror(app)
    private val root get() = runtime.frameworkDirectory().canonicalFile

    fun resolve(path: List<String>): File {
        require(path.size <= 64 && path.all(WorkspaceMirror::isSafeName)) { "文件路径无效" }
        var current = root.toPath()
        for (part in path) {
            current = current.resolve(part)
            require(!Files.isSymbolicLink(current)) { "不通过符号链接访问文件" }
        }
        val result = current.toFile().canonicalFile
        require(result.toPath().startsWith(root.toPath())) { "文件路径越界" }
        return result
    }

    suspend fun list(path: List<String>, shared: Boolean): List<WorkspaceFile> = withContext(Dispatchers.IO) {
        if (shared) return@withContext mirror.listFiles(path)
        val directory = resolve(path)
        if (!directory.exists() && path.isEmpty()) return@withContext emptyList()
        require(directory.isDirectory) { "目录不存在" }
        directory.listFiles().orEmpty().filterNot { Files.isSymbolicLink(it.toPath()) }.take(20_000).map {
            WorkspaceFile(it.name, it.isDirectory, if (it.isDirectory) -1 else it.length(), it.lastModified(),
                if (it.isDirectory) android.net.Uri.EMPTY else FileProvider.getUriForFile(app, "${app.packageName}.files", it), "application/octet-stream")
        }.sortedWith(compareByDescending<WorkspaceFile> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun entry(path: List<String>, shared: Boolean): WorkspaceFile {
        require(path.isNotEmpty()) { "请选择文件或子目录" }
        return list(path.dropLast(1), shared).firstOrNull { it.name == path.last() } ?: error("文件已移动或删除")
    }

    fun displayPath(path: List<String>, shared: Boolean): String {
        val tree = if (shared) mirror.selectedTree() else null
        val base = if (!shared) "/root/jiuli"
            else if (tree?.authority == "com.android.externalstorage.documents" &&
                DocumentsContract.getTreeDocumentId(tree).startsWith("primary:")) {
                val directory = DocumentsContract.getTreeDocumentId(tree).substringAfter(':').trim('/')
                listOf("/storage/emulated/0", directory, "JiuLi").filter { it.isNotBlank() }.joinToString("/")
            } else mirror.location() ?: "共享目录"
        return (listOf(base) + path).joinToString("/")
    }

    suspend fun read(path: List<String>, shared: Boolean): EditableDocument = withContext(Dispatchers.IO) {
        val text = if (shared) mirror.previewText(path, MAX_EDITOR_BYTES) else {
            val file = resolve(path)
            require(file.isFile && file.length() <= MAX_EDITOR_BYTES) { "文件不可读或超过 2 MiB" }
            WorkspaceMirror.decodeTextPreview(file.readBytes(), MAX_EDITOR_BYTES)
        }
        EditableDocument(text, hash(text))
    }

    suspend fun write(path: List<String>, shared: Boolean, value: String, expected: String): EditableDocument = withContext(Dispatchers.IO) {
        runtime.withStoppedFiles {
        require(value.toByteArray().size <= MAX_EDITOR_BYTES) { "文件超过 2 MiB" }
        if (shared) mirror.writeText(path, value, expected) else {
            val file = resolve(path)
            val previous = read(path, false)
            check(previous.revision == expected) { "文件已被修改，请重新打开后编辑" }
            val backups = File(app.filesDir, "file-backups/${hash(path.joinToString("/"))}").apply { mkdirs() }
            file.copyTo(File(backups, "${System.currentTimeMillis()}.bak"))
            val staging = File.createTempFile(".jiuli-editor-", ".tmp", file.parentFile)
            try {
                staging.writeText(value)
                Files.move(staging.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally { staging.delete() }
            backups.listFiles().orEmpty().sortedByDescending { it.name }.drop(5).forEach { it.delete() }
            queueLocalEdit(path)
        }
        EditableDocument(value, hash(value))
        }
    }

    internal fun queueLocalEdit(path: List<String>) {
        if (path.firstOrNull() !in setOf("config", "data", "plugins") || mirror.selectedTree() == null) return
        val prefs = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val pending = prefs.getStringSet("pendingLocalFiles", emptySet()).orEmpty().toMutableSet()
        pending.add(path.joinToString("/"))
        check(prefs.edit().putStringSet("pendingLocalFiles", pending).commit()) { "待同步标记保存失败" }
    }

    internal fun backupExternalEdit(path: List<String>, source: File, size: Long) {
        if (size > 8L * 1024 * 1024) return
        val backups = WorkspaceMirror.safePrivateDirectory(app.filesDir,
            File(app.filesDir, "file-backups/${hash(path.joinToString("/"))}"))
        val name = "${System.currentTimeMillis()}-${java.util.UUID.randomUUID()}.bak"
        File(backups, name).outputStream().use { out -> source.inputStream().use { src -> src.copyTo(out) } }
        backups.listFiles().orEmpty().sortedByDescending { it.name }.drop(5).forEach { it.delete() }
    }

    companion object {
        const val MAX_EDITOR_BYTES = 2 * 1024 * 1024
        fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
