package com.hlz7.jiuli.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class WorkspaceFile(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedAt: Long,
    val uri: Uri,
    val mime: String,
)

class WorkspaceMirror(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    fun selectedTree(): Uri? = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_TREE, null)?.let(Uri::parse)

    fun selectTree(uri: Uri?) {
        require(uri?.authority != RuntimeDocumentsAccess.authority(app)) {
            "JiuLi 系统入口已经指向运行目录，请另选手机存储里的可写文件夹作为共享位置"
        }
        var name: String? = null
        if (uri != null) {
            require(DocumentsContract.isTreeUri(uri)) { "请选择一个文件夹" }
            val hasPersistedGrant = resolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
            require(hasPersistedGrant) { "系统文件夹授权未能持久保存，请重新选择" }
            val rootId = DocumentsContract.getTreeDocumentId(uri)
            val root = DocumentsContract.buildDocumentUriUsingTree(uri, rootId)
            val info = resolver.query(root, arrayOf(
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) to cursor.getString(1) else null
            }
            val folderInfo = info ?: error("无法读取所选文件夹信息")
            require(folderInfo.first == DocumentsContract.Document.MIME_TYPE_DIR) { "所选位置不是可写文件夹" }
            name = folderInfo.second?.takeIf(String::isNotBlank)
                ?: rootId.substringAfter(':', rootId).substringAfterLast('/').ifBlank { "所选文件夹" }
            val workspaceId = ensureDirectory(uri, rootId, WORKSPACE_NAME)
            WORKSPACE_DIRS.forEach { ensureDirectory(uri, workspaceId, it) }
        }
        val previous = selectedTree()
        val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TREE, uri?.toString()).putString(KEY_TREE_NAME, name).commit()
        check(saved) { "共享文件夹设置写入失败" }
        if (previous != null && previous != uri) {
            runCatching {
                resolver.releasePersistableUriPermission(previous,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
    }

    fun displayName(): String? = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE_NAME, null)

    fun location(): String? = selectedTree()?.let { tree ->
        val id = DocumentsContract.getTreeDocumentId(tree)
        if (tree.authority == "com.android.externalstorage.documents" && id.startsWith("primary:")) {
            listOf("内部存储", id.substringAfter(':').trim('/'), WORKSPACE_NAME)
                .filter(String::isNotBlank).joinToString("/")
        } else "${displayName() ?: "所选文件夹"}/$WORKSPACE_NAME"
    }

    fun workspaceUri(): Uri? = selectedTree()?.let { tree ->
        val id = ensureDirectory(tree, DocumentsContract.getTreeDocumentId(tree), WORKSPACE_NAME)
        documentUri(tree, id)
    }

    /** Resolve each segment through the provider, never concatenate untrusted document IDs. */
    private fun resolve(path: List<String>): Pair<Uri, Entry> {
        val tree = selectedTree() ?: error("请先选择共享文件夹")
        require(path.size <= MAX_DEPTH) { "文件夹层级超过限制" }
        require(path.isEmpty() || path.first() in WORKSPACE_DIRS) { "只能访问 config、data 和 plugins" }
        val id = ensureDirectory(tree, DocumentsContract.getTreeDocumentId(tree), WORKSPACE_NAME)
        var current = Entry(id, WORKSPACE_NAME, DocumentsContract.Document.MIME_TYPE_DIR)
        path.forEach { name ->
            validateName(name)
            require(current.mime == DocumentsContract.Document.MIME_TYPE_DIR) { "路径中包含普通文件" }
            current = findChild(tree, current.id, name) ?: error("文件已移动或删除：$name")
        }
        return tree to current
    }

    suspend fun listFiles(path: List<String>): List<WorkspaceFile> {
        currentCoroutineContext().ensureActive()
        val (tree, directory) = resolve(path)
        require(directory.mime == DocumentsContract.Document.MIME_TYPE_DIR) { "所选位置不是文件夹" }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.id)
        return resolver.query(childrenUri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        ), null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2) ?: continue
                    validateName(name)
                    if (path.isEmpty() && name !in WORKSPACE_DIRS) continue
                    require(size < MAX_ENTRIES) { "文件夹条目过多" }
                    add(WorkspaceFile(name, mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        if (cursor.isNull(3)) -1 else cursor.getLong(3),
                        if (cursor.isNull(4)) 0 else cursor.getLong(4), documentUri(tree, id), mime))
                }
            }.sortedWith(compareByDescending<WorkspaceFile> { it.isDirectory }.thenBy { it.name.lowercase() })
        } ?: error("无法读取文件夹，请重新授权")
    }

    suspend fun previewText(path: List<String>, limit: Int = MAX_PREVIEW_BYTES): String {
        require(limit in 1..2 * 1024 * 1024)
        val (tree, entry) = resolve(path)
        require(entry.mime != DocumentsContract.Document.MIME_TYPE_DIR) { "文件夹不能预览为文本" }
        return resolver.openInputStream(documentUri(tree, entry.id))?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                var count = input.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    val single = input.read()
                    if (single < 0) break
                    buffer[0] = single.toByte()
                    count = 1
                }
                require(output.size() + count <= limit) { "文件超过 ${limit / 1024} KiB，请用外部应用打开" }
                output.write(buffer, 0, count)
            }
            decodeTextPreview(output.toByteArray(), limit)
        } ?: error("无法读取所选文件")
    }

    suspend fun writeText(path: List<String>, text: String, expectedHash: String) {
        require(path.isNotEmpty() && text.toByteArray().size <= 2 * 1024 * 1024) { "文件超过编辑大小限制" }
        val original = previewText(path, 2 * 1024 * 1024)
        check(RuntimeFiles.hash(original) == expectedHash) { "文件已被其他程序修改，请重新打开后再编辑" }
        val (tree, entry) = resolve(path)
        val (_, parent) = resolve(path.dropLast(1))
        val stagingDirectory = File(app.cacheDir, "editor-${UUID.randomUUID()}").apply { check(mkdir()) }
        val staging = File(stagingDirectory, entry.name)
        try {
            staging.writeText(text)
            val job = currentCoroutineContext()[Job] ?: error("缺少编辑协程")
            writeSafely(tree, parent.id, staging, entry, CopyStats({}, job))
        } finally { staging.delete(); stagingDirectory.delete() }
    }

    suspend fun exportSelected(jiuliDirectory: File, relativePaths: Set<String>) {
        val tree = selectedTree() ?: return
        val localRoot = validatePrivateRoot(jiuliDirectory)
        val job = currentCoroutineContext()[Job] ?: error("缺少同步协程")
        val stats = CopyStats({}, job, WorkspaceIndex(app, tree))
        val workspace = ensureDirectory(tree, DocumentsContract.getTreeDocumentId(tree), WORKSPACE_NAME)
        try { relativePaths.forEach { relative ->
            val parts = relative.split('/')
            require(parts.size in 2..MAX_DEPTH && parts.first() in WORKSPACE_DIRS && parts.all(::isSafeName)) { "待同步文件路径无效" }
            var source = localRoot
            var parent = workspace
            parts.dropLast(1).forEach { name ->
                source = File(source, name)
                validateLocalDirectory(localRoot, source)
                check(source.isDirectory && !Files.isSymbolicLink(source.toPath())) { "待同步目录无效" }
                parent = ensureDirectory(tree, parent, name)
            }
            source = File(source, parts.last())
            validateLocalDirectory(localRoot, source)
            check(source.isFile && !Files.isSymbolicLink(source.toPath())) { "待同步文件无效" }
            writeSafely(tree, parent, source, findChild(tree, parent, source.name), stats, relative)
        } } finally { stats.index?.save() }
    }

    suspend fun importInto(jiuliDirectory: File, onProgress: (String) -> Unit = {}): Int {
        val tree = selectedTree() ?: return 0
        val job = currentCoroutineContext()[Job] ?: error("共享目录同步缺少协程上下文")
        val localRoot = validatePrivateRoot(jiuliDirectory)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val workspaceId = ensureDirectory(tree, rootId, WORKSPACE_NAME)
        val stats = CopyStats(onProgress, job, WorkspaceIndex(app, tree))
        try { WORKSPACE_DIRS.forEach { name ->
            val external = findChild(tree, workspaceId, name) ?: return@forEach
            require(external.mime == DocumentsContract.Document.MIME_TYPE_DIR) { "共享目录 $name 类型不正确" }
            val target = File(localRoot, name)
            importDirectory(tree, external.id, target, localRoot, stats)
        } } finally { stats.index?.save() }
        onProgress("已从共享文件夹导入 ${stats.entries} 项")
        return stats.entries
    }

    suspend fun exportFrom(jiuliDirectory: File, onProgress: (String) -> Unit = {}): Int {
        val tree = selectedTree() ?: return 0
        val job = currentCoroutineContext()[Job] ?: error("共享目录同步缺少协程上下文")
        val localRoot = validatePrivateRoot(jiuliDirectory)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val workspaceId = ensureDirectory(tree, rootId, WORKSPACE_NAME)
        val base = localRoot
        val stats = CopyStats(onProgress, job, WorkspaceIndex(app, tree))
        try { WORKSPACE_DIRS.forEach { name ->
            val source = File(base, name)
            if (!source.exists()) return@forEach
            validateLocalDirectory(base, source)
            val externalId = ensureDirectory(tree, workspaceId, name)
            exportDirectory(tree, source, externalId, base, stats)
        } } finally { stats.index?.save() }
        onProgress("已导出 ${stats.entries} 项到共享文件夹")
        return stats.entries
    }

    private fun importDirectory(tree: Uri, documentId: String, target: File, localRoot: File, stats: CopyStats, depth: Int = 0) {
        require(depth <= MAX_DEPTH) { "共享目录层级超过限制" }
        require(stats.entries < MAX_ENTRIES) { "共享文件夹条目超过限制" }
        ensureSafeDirectory(localRoot, target)
        stats.entries++
        val children = listChildren(tree, documentId)
        children.forEach { child ->
            stats.ensureActive()
            require(stats.entries < MAX_ENTRIES) { "共享文件夹条目超过限制" }
            validateName(child.name)
            if (child.name in setOf(".git", "node_modules") || child.name.startsWith(RuntimeFileEdit.STAGING_PREFIX)) return@forEach
            if (target == File(localRoot, "plugins") && child.name in app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getStringSet("disabledSharedPlugins", emptySet()).orEmpty()) return@forEach
            val destination = File(target, child.name)
            if (fileManagerRemoved(destination.relativeTo(localRoot).invariantSeparatorsPath)) return@forEach
            if (child.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                importDirectory(tree, child.id, destination, localRoot, stats, depth + 1)
            } else {
                require(child.mime.isNotBlank()) { "共享文件类型无法识别：${child.name}" }
                ensureSafeParents(localRoot, destination.parentFile ?: target)
                require(!destination.isDirectory) { "本地已有同名目录，无法导入文件：${child.name}" }
                val temporary = File(target, ".jiuli-import-${UUID.randomUUID()}.tmp")
                check(temporary.createNewFile()) { "无法创建本地临时文件：${child.name}" }
                try {
                    resolver.openInputStream(documentUri(tree, child.id))?.use { input ->
                        FileOutputStream(temporary).use { output -> copy(input, output, stats, child.name) }
                    } ?: error("无法读取共享文件：${child.name}")
                    require(!Files.isSymbolicLink(destination.toPath())) { "拒绝覆盖本地符号链接" }
                    val relative = destination.relativeTo(localRoot).invariantSeparatorsPath
                    val sharedHash = RuntimeManager.sha256(temporary)
                    val localHash = if (destination.isFile) RuntimeManager.sha256(destination) else null
                    when (WorkspacePolicy.decide(stats.index?.get(relative), localHash, sharedHash)) {
                        ImportDecision.CONFLICT -> error("共享文件与本地均已修改：$relative。请在文件页核对两侧内容后再同步")
                        ImportDecision.KEEP_LOCAL -> Unit
                        ImportDecision.IMPORT -> {
                            if (localHash != sharedHash) replaceLocalFile(localRoot, temporary, destination)
                            stats.index?.set(relative, sharedHash)
                        }
                    }
                    require(stats.entries < MAX_ENTRIES) { "共享文件夹条目超过限制" }
                    stats.entries++
                    stats.progress("导入 ${child.name}")
                } finally { if (temporary.exists()) Files.deleteIfExists(temporary.toPath()) }
            }
        }
    }

    private fun exportDirectory(tree: Uri, source: File, parentDocumentId: String, localRoot: File, stats: CopyStats, depth: Int = 0) {
        require(depth <= MAX_DEPTH) { "本地共享目录层级超过限制" }
        require(stats.entries < MAX_ENTRIES) { "共享文件夹条目超过限制" }
        validateLocalDirectory(localRoot, source)
        stats.entries++
        val files = source.listFiles()?.sortedBy { it.name } ?: error("无法读取目录：${source.name}")
        files.forEach { file ->
            stats.ensureActive()
            require(stats.entries < MAX_ENTRIES) { "共享文件夹条目超过限制" }
            validateName(file.name)
            if (file.name in setOf(".git", "node_modules") || file.name.startsWith(RuntimeFileEdit.STAGING_PREFIX)) return@forEach
            if (fileManagerRemoved(file.relativeTo(localRoot).invariantSeparatorsPath)) return@forEach
            if (Files.isSymbolicLink(file.toPath())) {
                stats.progress("跳过符号链接 ${file.name}")
            } else if (file.isDirectory) {
                val childId = ensureDirectory(tree, parentDocumentId, file.name)
                exportDirectory(tree, file, childId, localRoot, stats, depth + 1)
            } else if (file.isFile) {
                val existing = findChild(tree, parentDocumentId, file.name)
                require(existing == null || existing.mime != DocumentsContract.Document.MIME_TYPE_DIR) { "共享路径类型冲突：${file.name}" }
                writeSafely(tree, parentDocumentId, file, existing, stats, file.relativeTo(localRoot).invariantSeparatorsPath)
                require(stats.entries < MAX_ENTRIES) { "共享文件夹条目超过限制" }
                stats.entries++
                stats.progress("导出 ${file.name}")
            }
        }
    }

    private fun fileManagerRemoved(path: String): Boolean = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getStringSet("fileManagerRemoved", emptySet()).orEmpty().any { path == it || path.startsWith("$it/") }

    private fun replaceLocalFile(root: File, temporary: File, destination: File) {
        ensureSafeParents(root, destination.parentFile ?: root)
        require(!Files.isSymbolicLink(destination.toPath())) { "拒绝覆盖本地符号链接" }
        if (!destination.exists()) {
            Files.move(temporary.toPath(), destination.toPath())
            return
        }
        check(destination.isFile) { "本地目标不是普通文件：${destination.name}" }
        val backup = File(destination.parentFile, ".JiuLi_backup_${UUID.randomUUID()}.bak")
        Files.move(destination.toPath(), backup.toPath())
        try {
            Files.move(temporary.toPath(), destination.toPath())
        } catch (failure: Exception) {
            val restored = runCatching { Files.move(backup.toPath(), destination.toPath()) }.isSuccess
            if (!restored) error("导入失败；本地旧文件保留在 ${backup.name}。${failure.message}")
            throw failure
        }
        check(backup.delete()) { "导入成功，但旧版本备份未能清除：${backup.name}" }
    }

    private fun documentName(uri: Uri): String = resolver.query(
        uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
    )?.use { cursor ->
        check(cursor.moveToFirst()) { "无法读取共享文件名" }
        cursor.getString(0) ?: error("共享文件名为空")
    } ?: error("无法读取共享文件名")

    private fun writeSafely(tree: Uri, parentId: String, source: File, existing: Entry?, stats: CopyStats, relative: String? = null) {
        fun record() { if (relative != null) stats.index?.set(relative, RuntimeManager.sha256(source)) }
        val parent = documentUri(tree, parentId)
        if (existing == null) {
            val created = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", source.name)
                ?: error("无法在共享文件夹创建文件：${source.name}")
            try {
                writeContent(source, created, stats)
                record()
            } catch (failure: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, created) }
                throw failure
            }
            return
        }

        val current = documentUri(tree, existing.id)
        if (sameContent(source, current, stats)) { record(); return }
        val baseline = relative?.let { stats.index?.get(it) }
        if (baseline != null) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(current)?.use { input ->
                val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    stats.ensureActive()
                    val n = input.read(bytes)
                    if (n < 0) break
                    stats.inspected += n
                    require(stats.inspected <= MAX_TOTAL_BYTES) { "共享文件比较超过限制" }
                    digest.update(bytes, 0, n)
                }
            } ?: error("无法读取共享副本")
            val remote = digest.digest().joinToString("") { "%02x".format(it) }
            check(remote == baseline) { "共享副本已有修改：$relative。请先同步导入或在文件页核对两侧内容" }
        }
        val flags = resolver.query(current, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L } ?: 0L
        require(flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME.toLong() != 0L) {
            "文件提供方不支持安全替换，已保留原文件：${source.name}"
        }

        val temporaryName = "JiuLi_tmp_${UUID.randomUUID()}.tmp"
        val temporary = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", temporaryName)
            ?: error("无法创建临时文件：${source.name}")
        var staged: Uri? = temporary
        var backup: Uri? = null
        try {
            writeContent(source, temporary, stats)
            val backupName = "JiuLi_backup_${UUID.randomUUID()}.bak"
            val backupUri = DocumentsContract.renameDocument(resolver, current, backupName)
                ?: error("无法安全保留旧文件：${source.name}")
            backup = backupUri
            try {
                check(documentName(backupUri) == backupName) { "文件提供方未按要求重命名旧文件" }
            } catch (failure: Exception) {
                val restored = runCatching { DocumentsContract.renameDocument(resolver, backupUri, source.name) }.getOrNull()
                if (restored != null) backup = null
                if (restored == null) error("更新前校验失败；旧文件仍在共享文件夹中，名称为 ${runCatching { documentName(backupUri) }.getOrDefault(backupName)}")
                throw failure
            }
            try {
                val replacementUri = DocumentsContract.renameDocument(resolver, temporary, source.name)
                    ?: error("新文件写入成功但重命名失败；旧文件保留为 $backupName")
                staged = replacementUri
                check(documentName(replacementUri) == source.name) { "文件提供方未使用目标文件名" }
                staged = null
            } catch (failure: Exception) {
                val restored = runCatching { DocumentsContract.renameDocument(resolver, backup, source.name) }.getOrNull()
                if (restored != null) backup = null
                if (restored == null) error("更新失败；旧文件仍保存在 $backupName。${failure.message}")
                throw failure
            }
            val oldBackup = checkNotNull(backup)
            if (runCatching { DocumentsContract.deleteDocument(resolver, oldBackup) }.getOrDefault(false)) backup = null
            else stats.progress("旧版本备份仍保留：$backupName")
            record()
        } finally {
            staged?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
        }
    }

    private fun writeContent(source: File, target: Uri, stats: CopyStats) {
        check(source.length() <= MAX_FILE_BYTES) { "共享文件超出单文件大小限制：${source.name}" }
        resolver.openOutputStream(target, "wt")?.use { output ->
            FileInputStream(source).use { input -> copy(input, output, stats, source.name) }
        } ?: error("无法写入共享文件：${source.name}")
    }

    private fun sameContent(source: File, target: Uri, stats: CopyStats): Boolean {
        if (source.length() > MAX_FILE_BYTES) error("共享文件超出单文件大小限制：${source.name}")
        val targetSize = resolver.query(target, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L } ?: -1L
        if (targetSize != source.length()) return false
        val remote = resolver.openInputStream(target) ?: return false
        remote.use { input ->
            FileInputStream(source).use { local ->
                val left = ByteArray(DEFAULT_BUFFER_SIZE)
                val right = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    stats.ensureActive()
                    val count = local.read(left)
                    if (count < 0) return input.read() < 0
                    stats.inspected += count
                    require(stats.inspected <= MAX_TOTAL_BYTES) { "共享文件夹比较总量超过限制" }
                    var offset = 0
                    while (offset < count) {
                        val read = input.read(right, offset, count - offset)
                        if (read < 0) return false
                        if (read == 0) {
                            val single = input.read()
                            if (single < 0) return false
                            right[offset++] = single.toByte()
                        } else offset += read
                    }
                    for (index in 0 until count) if (left[index] != right[index]) return false
                }
            }
        }
    }

    private fun copy(input: InputStream, output: OutputStream, stats: CopyStats, label: String) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var fileBytes = 0L
        while (true) {
            stats.ensureActive()
            var count = input.read(buffer)
            if (count == 0) {
                val single = input.read()
                if (single < 0) break
                buffer[0] = single.toByte()
                count = 1
            }
            if (count < 0) break
            fileBytes += count
            stats.bytes += count
            require(fileBytes <= MAX_FILE_BYTES && stats.bytes <= MAX_TOTAL_BYTES) { "共享文件超出同步大小限制：$label" }
            output.write(buffer, 0, count)
        }
        output.flush()
    }

    private fun ensureDirectory(tree: Uri, parentId: String, name: String): String {
        validateName(name)
        val existing = findChild(tree, parentId, name)
        if (existing != null) {
            require(existing.mime == DocumentsContract.Document.MIME_TYPE_DIR) { "共享路径不是文件夹：$name" }
            return existing.id
        }
        val created = DocumentsContract.createDocument(resolver, documentUri(tree, parentId), DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: error("无法创建共享文件夹：$name")
        return DocumentsContract.getDocumentId(created)
    }

    private fun findChild(tree: Uri, parentId: String, name: String): Entry? = listChildren(tree, parentId).firstOrNull { it.name == name }

    private fun listChildren(tree: Uri, parentId: String): List<Entry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        return resolver.query(childrenUri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        ), null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2) ?: continue
                    validateName(name)
                    require(size < MAX_ENTRIES) { "共享目录单层条目超过限制" }
                    add(Entry(id, name, mime))
                }
            }
        } ?: error("系统文件提供方无法列出目录内容")
    }

    private fun documentUri(tree: Uri, documentId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)

    private fun validateName(name: String) {
        require(isSafeName(name)) { "共享文件包含无效名称" }
    }

    private fun validatePrivateRoot(directory: File): File = safePrivateDirectory(app.filesDir, directory)

    private fun validateLocalDirectory(root: File, path: File) {
        require(isWithinRoot(root, path)) { "本地共享路径越界" }
    }

    private fun ensureSafeParents(root: File, parent: File) {
        validateLocalDirectory(root, parent)
        val rootPath = root.canonicalFile.toPath()
        val requested = parent.absoluteFile.toPath().normalize()
        require(requested.startsWith(rootPath)) { "本地共享路径越界" }
        var current = rootPath
        val relative = rootPath.relativize(requested)
        for (part in relative) {
            current = current.resolve(part)
            require(!Files.isSymbolicLink(current)) { "拒绝通过符号链接写入共享目录" }
            if (!Files.exists(current)) check(current.toFile().mkdir()) { "无法创建本地共享目录" }
            check(Files.isDirectory(current) && current.toFile().canonicalFile.toPath() == current) { "本地共享目录路径异常" }
        }
    }

    private fun ensureSafeDirectory(root: File, target: File) {
        ensureSafeParents(root, target)
        if (!target.exists()) check(target.mkdir()) { "无法创建本地共享目录" }
        check(target.isDirectory && !Files.isSymbolicLink(target.toPath())) { "本地共享路径类型不正确" }
    }

    private data class Entry(val id: String, val name: String, val mime: String)
    private class CopyStats(private val onProgress: (String) -> Unit, private val job: Job, val index: WorkspaceIndex? = null) {
        var entries = 0
        var bytes = 0L
        var inspected = 0L
        fun ensureActive() = job.ensureActive()
        fun progress(value: String) { if (entries % 20 == 0) onProgress("$value · $entries 项") }
    }

    companion object {
        internal const val MAX_PREVIEW_BYTES = 256 * 1024

        internal fun decodeTextPreview(bytes: ByteArray, limit: Int = MAX_PREVIEW_BYTES): String {
            require(bytes.size <= limit) { "文件超过 ${limit / 1024} KiB，请用外部应用打开" }
            require(bytes.none { it == 0.toByte() }) { "此文件不是可预览的 UTF-8 文本，请用外部应用打开" }
            return try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            } catch (_: java.nio.charset.CharacterCodingException) {
                error("此文件不是 UTF-8 文本，请用外部应用打开")
            }
        }

        internal fun safePrivateDirectory(anchor: File, directory: File): File {
            val anchorPath = anchor.absoluteFile.toPath().normalize()
            val requested = directory.absoluteFile.toPath().normalize()
            require(requested != anchorPath && requested.startsWith(anchorPath)) { "运行数据目录不在应用私有空间中" }
            var current = anchor.canonicalFile.toPath()
            for (part in anchorPath.relativize(requested)) {
                current = current.resolve(part)
                require(!Files.isSymbolicLink(current)) { "运行数据路径包含符号链接" }
                if (!Files.exists(current)) check(current.toFile().mkdir()) { "无法创建运行数据目录" }
                check(Files.isDirectory(current) && current.toFile().canonicalFile.toPath() == current) { "运行数据路径异常" }
            }
            return current.toFile()
        }

        internal fun isSafeName(name: String): Boolean = name.isNotBlank() && name != "." && name != ".." &&
            name.toByteArray(Charsets.UTF_8).size <= 255 && name.none { it == '/' || it == '\\' || it == '\u0000' }

        internal fun isWithinRoot(root: File, path: File): Boolean {
            val rootPath = root.canonicalFile.toPath()
            val pathPath = path.canonicalFile.toPath()
            return pathPath == rootPath || pathPath.startsWith(rootPath)
        }

        private const val PREFS = "runtime"
        private const val KEY_TREE = "workspaceTreeUri"
        private const val KEY_TREE_NAME = "workspaceTreeName"
        private const val WORKSPACE_NAME = "JiuLi"
        private val WORKSPACE_DIRS = listOf("config", "data", "plugins")
        private const val MAX_ENTRIES = 100_000
        private const val MAX_DEPTH = 64
        private const val MAX_FILE_BYTES = 512L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
    }
}
