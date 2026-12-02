package com.hlz7.jiuli.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import java.util.zip.ZipFile

data class RecycledFile(val id: String, val path: List<String>, val shared: Boolean, val removedAt: Long, val tree: String,
    val storedName: String = id)

class RuntimeFileManager(context: Context) {
    private val app = context.applicationContext
    private val runtime = RuntimeManager.get(app)
    private val files = RuntimeFiles(app)
    private val mirror = WorkspaceMirror(app)
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("file-manager", Context.MODE_PRIVATE)
    private val bin get() = WorkspaceMirror.safePrivateDirectory(app.filesDir, File(app.filesDir, "file-trash"))
    private fun scope(shared: Boolean) = if (shared) mirror.selectedTree().toString() else "runtime"
    fun pinned(path: List<String>, shared: Boolean) = "$path:${scope(shared)}" in prefs.getStringSet("pins", emptySet()).orEmpty()
    fun pin(path: List<String>, shared: Boolean) {
        val key = "$path:${scope(shared)}"
        val values = prefs.getStringSet("pins", emptySet()).orEmpty().toMutableSet()
        if (!values.add(key)) values.remove(key)
        check(prefs.edit().putStringSet("pins", values).commit())
    }
    private fun mutablePath(path: List<String>, shared: Boolean = false) {
        require(path.isNotEmpty() && path.size <= 64 && path.all(WorkspaceMirror::isSafeName)) { "文件路径无效" }
        require(!(path.size == 1 && path.first() in setOf("config", "data", "plugins"))) { "config、data、plugins 是固定工作区目录，请管理它们的内容" }
        if (shared) require(path.first() in setOf("config", "data", "plugins")) { "请进入 config、data 或 plugins 后操作，共享工作区根目录保持固定" }
    }
    private fun removals(path: List<String>, removed: Boolean) {
        val settings = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val values = settings.getStringSet("fileManagerRemoved", emptySet()).orEmpty().toMutableSet()
        val relative = path.joinToString("/")
        if (removed) values.add(relative) else values.removeAll { it == relative || it.startsWith("$relative/") }
        val pending = settings.getStringSet("pendingLocalFiles", emptySet()).orEmpty().filterNot { removed && (it == relative || it.startsWith("$relative/")) }.toSet()
        check(settings.edit().putStringSet("fileManagerRemoved", values).putStringSet("pendingLocalFiles", pending).commit())
    }
    private fun markLocal(path: List<String>, shared: Boolean) {
        if (shared || mirror.selectedTree() == null || path.firstOrNull() !in setOf("config", "data", "plugins")) return
        val settings = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val pending = settings.getStringSet("pendingLocalFiles", emptySet()).orEmpty().toMutableSet()
        fun scan(current: List<String>, depth: Int) {
            require(depth <= 64 && pending.size < 100_000) { "待同步目录过大，请分批处理" }
            val file = files.resolve(current)
            if (file.isDirectory) file.listFiles().orEmpty().filterNot { it.name in setOf(".git", "node_modules") || Files.isSymbolicLink(it.toPath()) }
                .forEach { scan(current + it.name, depth + 1) }
            else if (file.isFile) pending.add(current.joinToString("/"))
        }
        scan(path, 0)
        check(settings.edit().putStringSet("pendingLocalFiles", pending).commit()) { "文件操作已完成，但待同步状态保存失败，请手动核对副本" }
    }
    suspend fun create(parent: List<String>, name: String, shared: Boolean, directory: Boolean) = withContext(Dispatchers.IO) {
        require(WorkspaceMirror.isSafeName(name)) { "名称不可为空，且不能包含斜杠或控制字符" }
        runtime.withStoppedFiles {
            val path = parent + name; mutablePath(path, shared)
            if (shared) {
                val base = document(parent)
                check(child(base, name) == null) { "同名文件或文件夹已存在" }
                val uri = DocumentsContract.createDocument(resolver, base,
                    if (directory) DocumentsContract.Document.MIME_TYPE_DIR else "text/plain", name)
                check(uri != null) { "系统文件提供方不支持创建" }
            } else {
                val target = files.resolve(path)
                check(target.parentFile?.isDirectory == true && !target.exists()) { "父目录不存在或同名条目已存在" }
                check(if (directory) target.mkdir() else target.createNewFile()) { "创建失败" }
            }
            removals(path, false)
            markLocal(path, shared)
        }
    }
    suspend fun rename(path: List<String>, name: String, shared: Boolean) = withContext(Dispatchers.IO) {
        mutablePath(path, shared); require(WorkspaceMirror.isSafeName(name)) { "名称无效" }
        runtime.withStoppedFiles {
            val next = path.dropLast(1) + name; check(next != path) { "名称没有变化" }
            mutablePath(next, shared)
            if (shared) {
                val source = document(path); val parent = document(path.dropLast(1))
                check(child(parent, name) == null) { "目标名称已存在" }
                check(DocumentsContract.renameDocument(resolver, source, name) != null) { "提供方不支持重命名，原文件保留" }
            } else {
                val source = files.resolve(path); val target = files.resolve(next)
                check(source.exists() && !target.exists()) { "源不存在或目标已存在" }
                Files.move(source.toPath(), target.toPath())
            }
            removals(path, true); removals(next, false)
            markLocal(next, shared)
        }
    }
    suspend fun move(path: List<String>, destination: List<String>, shared: Boolean) = withContext(Dispatchers.IO) {
        mutablePath(path, shared)
        require(destination.take(path.size) != path) { "不能移动到自身或子目录" }
        val next = destination + path.last(); mutablePath(next, shared)
        require(next != path) { "目标就是当前目录" }
        runtime.withStoppedFiles {
            if (shared) {
                val source = document(path); val target = document(destination)
                check(child(target, path.last()) == null) { "目标同名条目已存在" }
                check(DocumentsContract.moveDocument(resolver, source, document(path.dropLast(1)), target) != null) { "提供方不支持移动，原条目保留" }
            } else {
                val source = files.resolve(path); val target = files.resolve(next)
                check(source.exists() && target.parentFile?.isDirectory == true && !target.exists()) { "源不存在、目标目录无效或同名条目已存在" }
                Files.move(source.toPath(), target.toPath())
            }
            removals(path, true); removals(next, false)
            markLocal(next, shared)
        }
    }
    suspend fun copy(path: List<String>, destination: List<String>, shared: Boolean) = withContext(Dispatchers.IO) {
        mutablePath(path, shared); require(destination.take(path.size) != path) { "不能复制到自身或子目录" }
        val next = destination + path.last(); mutablePath(next, shared)
        runtime.withStoppedFiles {
            if (shared) {
                val target = document(destination)
                check(child(target, path.last()) == null) { "目标同名条目已存在" }
                val job = currentCoroutineContext()
                val budget = FileTransferBudget { job.ensureActive() }
                suspend fun transfer(source: List<String>, item: WorkspaceFile, parent: Uri) {
                    budget.entry(source)
                    val uri = createShared(parent, item.name, item.mime)
                    try {
                        if (item.isDirectory) files.list(source, true).forEach { transfer(source + it.name, it, uri) }
                        else openArchiveSource(source, item, true).use { input ->
                            (resolver.openOutputStream(uri, "w") ?: error("无法写入共享文件")).use { budget.copy(input, it) }
                        }
                    } catch (failure: Throwable) {
                        discardShared(uri, failure)
                        throw failure
                    }
                }
                val item = files.entry(path, true)
                transfer(path, item, target)
            } else {
                val source = files.resolve(path); val target = files.resolve(next)
                check(source.exists() && target.parentFile?.isDirectory == true && !target.exists()) { "源不存在或目标同名条目已存在" }
                var entries = 0; var bytes = 0L
                val coroutine = currentCoroutineContext()
                try {
                    Files.walkFileTree(source.toPath(), object : SimpleFileVisitor<Path>() {
                        fun target(part: Path): Path = files.resolve(next + source.toPath().relativize(part).map(Path::toString).filter(String::isNotEmpty)).toPath()
                        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                            coroutine.ensureActive(); require(++entries <= 20_000 && dir.nameCount - source.toPath().nameCount < 64) { "目录过大，请分批复制" }
                            Files.createDirectory(target(dir)); return FileVisitResult.CONTINUE
                        }
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            coroutine.ensureActive(); require(!attrs.isSymbolicLink && attrs.isRegularFile) { "复制中发现符号链接或特殊文件，已停止" }
                            bytes += attrs.size(); require(++entries <= 20_000 && bytes <= 512L * 1024 * 1024) { "复制超过512MiB或条目上限" }
                            Files.copy(file, target(file)); return FileVisitResult.CONTINUE
                        }
                    })
                } catch (failure: Throwable) {
                    try { deleteLocal(target) }
                    catch (cleanup: Exception) {
                        throw IllegalStateException("复制失败，部分副本保留在 ${next.joinToString("/")}，请手动核对清理。${failure.message}", cleanup)
                    }
                    throw failure
                }
            }
            removals(next, false)
            markLocal(next, shared)
        }
    }
    suspend fun delete(path: List<String>, shared: Boolean) = withContext(Dispatchers.IO) {
        mutablePath(path, shared)
        runtime.withStoppedFiles {
            if (shared) check(DocumentsContract.deleteDocument(resolver, document(path))) { "提供方未能删除条目" }
            else {
                val local = files.resolve(path)
                check(local.exists()) { "文件已移动或删除" }
                deleteLocal(local)
            }
            removals(path, true)
        }
    }

    suspend fun compress(paths: List<List<String>>, parent: List<String>, name: String, shared: Boolean) = withContext(Dispatchers.IO) {
        require(paths.isNotEmpty()) { "请先选择文件" }
        val target = parent + if (name.endsWith(".zip", true)) name else "$name.zip"
        mutablePath(target, shared)
        require(paths.none { target.take(it.size) == it }) { "不能在待压缩的目录内部创建压缩包" }
        runtime.withStoppedFiles {
            val job = currentCoroutineContext()
            withArchiveStaging { temporary ->
                val zip = File(temporary, "archive.zip")
                writeFileArchive(zip, paths, { files.entry(it, shared) }, { files.list(it, shared) },
                    { item -> resolver.openInputStream(item.uri) ?: error("无法读取 ${item.name}") },
                    { job.ensureActive() })
                job.ensureActive()
                publishArchiveResult(zip, target, shared, "application/zip")
            }
            removals(target, false)
            markLocal(target, shared)
        }
    }

    suspend fun extract(path: List<String>, name: String, shared: Boolean) = withContext(Dispatchers.IO) {
        mutablePath(path, shared)
        require(path.last().endsWith(".zip", true)) { "目前支持 ZIP 格式" }
        val target = path.dropLast(1) + name
        mutablePath(target, shared)
        runtime.withStoppedFiles {
            val job = currentCoroutineContext()
            withArchiveStaging { temporary ->
                val archive = if (!shared) files.resolve(path) else File(temporary, "input.zip").also { input ->
                    openArchiveSource(path, files.entry(path, true), true).use { source ->
                        input.outputStream().use { FileTransferBudget { job.ensureActive() }.copy(source, it) }
                    }
                }
                require(archive.isFile && archive.length() <= FILE_TRANSFER_LIMIT) { "ZIP 不可读或超过 512 MiB" }
                ZipFile(archive).use { require(it.size() <= 20_000) { "ZIP 文件数量超过限制" } }
                val unpacked = File(temporary, "unpacked")
                SafeZip.extract(archive, unpacked, maxEntries = 20_000, maxBytes = FILE_TRANSFER_LIMIT,
                    maxDepth = 64 - target.size) { job.ensureActive() }
                job.ensureActive()
                publishArchiveResult(unpacked, target, shared, DocumentsContract.Document.MIME_TYPE_DIR)
            }
            removals(target, false)
            markLocal(target, shared)
        }
    }

    private fun openArchiveSource(path: List<String>, item: WorkspaceFile, shared: Boolean): InputStream =
        if (shared) resolver.openInputStream(item.uri) ?: error("无法读取 ${item.name}") else files.resolve(path).inputStream()

    private suspend fun withArchiveStaging(block: suspend (File) -> Unit) {
        val parent = if (app.cacheDir.isDirectory) app.cacheDir else error("暂存目录不可用")
        val staging = Files.createTempDirectory(parent.toPath(), "file-archive-").toFile()
        try { block(staging) } finally { staging.deleteRecursively() }
    }

    private suspend fun publishArchiveResult(source: File, path: List<String>, shared: Boolean, mime: String) {
        if (!shared) {
            val target = files.resolve(path)
            check(target.parentFile?.isDirectory == true && !target.exists()) { "父目录不存在或同名条目已存在" }
            Files.move(source.toPath(), target.toPath())
            return
        }
        val job = currentCoroutineContext()
        val budget = FileTransferBudget { job.ensureActive() }
        fun publish(local: File, parent: Uri, name: String, part: List<String>, type: String) {
            budget.entry(part)
            val uri = createShared(parent, name, type)
            try {
                if (local.isDirectory) {
                    val items = local.listFiles() ?: error("无法读取解压内容")
                    for (item in items) {
                        val childMime = if (item.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else fileMime(item.name)
                        publish(item, uri, item.name, part + item.name, childMime)
                    }
                } else local.inputStream().use { input ->
                    (resolver.openOutputStream(uri, "w") ?: error("无法写入共享文件")).use { budget.copy(input, it) }
                }
            } catch (failure: Throwable) {
                discardShared(uri, failure)
                throw failure
            }
        }
        publish(source, document(path.dropLast(1)), path.last(), path, mime)
    }

    private fun createShared(parent: Uri, name: String, mime: String): Uri {
        check(child(parent, name) == null) { "目标已存在：$name" }
        val uri = DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("提供方无法创建：$name")
        try {
            // Some providers silently change the requested name for a particular MIME type.
            val actual = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            check(actual == name) { "提供方无法保留原名称：$name" }
            return uri
        } catch (failure: Throwable) {
            discardShared(uri, failure)
            throw failure
        }
    }

    private fun discardShared(uri: Uri, failure: Throwable) {
        val deleted = runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)
        if (!deleted && failure !is kotlinx.coroutines.CancellationException) {
            error("${failure.message ?: "操作失败"}；提供方未清理不完整的目标，请检查目标目录")
        }
    }

    private fun fileMime(name: String): String = android.webkit.MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    suspend fun recycle(path: List<String>, shared: Boolean) = withContext(Dispatchers.IO) {
        mutablePath(path, shared)
        runtime.withStoppedFiles {
            val id = UUID.randomUUID().toString()
            val metadata = File(bin, "$id.json")
            val json = JSONObject().put("id", id).put("path", JSONArray(path)).put("shared", shared)
                .put("removedAt", System.currentTimeMillis()).put("tree", if (shared) mirror.selectedTree().toString() else "")
                .put("storedName", if (shared) path.last() else id)
            metadata.writeText(json.toString())
            try {
                if (shared) {
                    val recycle = sharedBin()
                    check(child(recycle, path.last()) == null) { "回收站中存在尚未归档的同名项，请先恢复或清理" }
                    val moved = DocumentsContract.moveDocument(resolver, document(path), document(path.dropLast(1)), recycle)
                        ?: error("文件提供方不支持移入回收站，原文件保留")
                    val renamed = DocumentsContract.renameDocument(resolver, moved, id)
                    if (renamed == null) {
                        DocumentsContract.moveDocument(resolver, moved, recycle, document(path.dropLast(1)))
                        error("提供方不支持回收站重命名，已尝试还原")
                    }
                    json.put("storedName", id)
                    metadata.writeText(json.toString())
                } else {
                    val source = files.resolve(path)
                    check(source.exists()) { "文件已移动或删除" }
                    Files.move(source.toPath(), File(bin, id).toPath())
                }
                removals(path, true)
            } catch (failure: Exception) {
                // Keep recoverable metadata whenever a provider moved the entry before reporting failure.
                if (!shared || child(sharedBin(), id) == null && child(sharedBin(), path.last()) == null) metadata.delete()
                throw failure
            }
        }
    }
    suspend fun recycled(): List<RecycledFile> = withContext(Dispatchers.IO) {
        bin.listFiles().orEmpty().filter { it.name.matches(Regex("[a-f0-9-]{36}\\.json")) && !Files.isSymbolicLink(it.toPath()) && it.length() <= 16_000 }
            .mapNotNull { file -> runCatching {
                val item = JSONObject(file.readText()); val path = item.getJSONArray("path").let { (0 until it.length()).map(it::getString) }
                mutablePath(path, item.getBoolean("shared")); val id = item.getString("id"); require(file.name == "$id.json" && id.matches(Regex("[a-f0-9-]{36}")))
                val stored = item.optString("storedName", id)
                require(WorkspaceMirror.isSafeName(stored))
                RecycledFile(id, path, item.getBoolean("shared"), item.getLong("removedAt"), item.optString("tree"), stored)
            }.getOrNull() }.sortedByDescending { it.removedAt }
    }
    suspend fun restore(item: RecycledFile) = withContext(Dispatchers.IO) {
        check(item in recycled()) { "回收站记录已变化" }
        runtime.withStoppedFiles {
            if (item.shared) {
                check(mirror.selectedTree().toString() == item.tree) { "请先授权原来的共享目录" }
                val target = document(item.path.dropLast(1))
                check(child(target, item.path.last()) == null) { "原位置已有同名条目" }
                val source = child(sharedBin(), item.storedName) ?: child(sharedBin(), item.id) ?: error("回收文件不存在")
                val moved = DocumentsContract.moveDocument(resolver, source, sharedBin(), target) ?: error("提供方无法恢复")
                if (DocumentsContract.renameDocument(resolver, moved, item.path.last()) == null) {
                    DocumentsContract.moveDocument(resolver, moved, target, sharedBin())
                    error("恢复名称失败，已尝试退回回收站")
                }
            } else {
                val target = files.resolve(item.path)
                check(target.parentFile?.isDirectory == true && !target.exists()) { "原父目录不存在或同名条目已存在" }
                Files.move(File(bin, item.id).toPath(), target.toPath())
            }
            File(bin, "${item.id}.json").delete(); removals(item.path, false)
            markLocal(item.path, item.shared)
        }
    }
    suspend fun purge(item: RecycledFile) = withContext(Dispatchers.IO) {
        check(item in recycled()) { "回收站记录已变化" }
        runtime.withStoppedFiles {
            if (item.shared) {
                check(mirror.selectedTree().toString() == item.tree) { "请先授权原来的共享目录" }
                val source = child(sharedBin(), item.storedName) ?: child(sharedBin(), item.id) ?: error("回收文件不存在")
                check(DocumentsContract.deleteDocument(resolver, source)) { "永久删除失败" }
            } else deleteLocal(File(bin, item.id))
            check(File(bin, "${item.id}.json").delete()) { "内容已清理，索引删除失败" }
        }
    }
    private fun deleteLocal(file: File) {
        val root = bin.toPath().toAbsolutePath().normalize()
        val target = file.toPath().toAbsolutePath().normalize()
        val frameworkRoot = files.resolve(emptyList()).toPath().toAbsolutePath().normalize()
        require(target != root && target != frameworkRoot && (target.startsWith(root) || target.startsWith(frameworkRoot)))
        if (!Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(target, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, error: java.io.IOException?): FileVisitResult { if (error != null) throw error; Files.delete(dir); return FileVisitResult.CONTINUE }
        })
    }
    private fun document(path: List<String>): Uri {
        require(path.size <= 64 && path.all(WorkspaceMirror::isSafeName) && (path.isEmpty() || path.first() in setOf("config", "data", "plugins")))
        var current = mirror.workspaceUri() ?: error("请先授权共享文件夹")
        path.forEach { name -> current = child(current, name) ?: error("目录已移动或删除：$name") }
        return current
    }
    private fun child(parent: Uri, name: String): Uri? {
        val tree = mirror.selectedTree() ?: error("共享目录未授权")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        return resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { cursor ->
            var count = 0
            while (cursor.moveToNext()) {
                check(++count <= 100_000) { "目录条目过多" }
                if (cursor.getString(0) == name) return@use DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(1))
            }
            null
        }
    }
    private fun sharedBin(): Uri {
        val tree = mirror.selectedTree() ?: error("共享目录未授权")
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return child(parent, ".JiuLi-Recycle") ?: DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, ".JiuLi-Recycle")
            ?: error("共享目录无法创建回收站")
    }
}
