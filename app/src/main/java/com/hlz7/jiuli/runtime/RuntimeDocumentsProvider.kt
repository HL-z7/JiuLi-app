package com.hlz7.jiuli.runtime

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.webkit.MimeTypeMap
import com.hlz7.jiuli.R
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.UUID

/** Opt-in SAF access to the live framework project. No other app files are roots. */
class RuntimeDocumentsProvider : DocumentsProvider() {
    private val app get() = requireNotNull(context).applicationContext
    private val access get() = RuntimeDocumentsAccess(app)

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: ROOT_COLUMNS)
        val id = access.rootDocument ?: return cursor
        cursor.add(values = mapOf(
            Root.COLUMN_ROOT_ID to RuntimeDocumentsAccess.ROOT,
            Root.COLUMN_DOCUMENT_ID to id,
            Root.COLUMN_FLAGS to (Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD),
            Root.COLUMN_TITLE to "JiuLi",
            Root.COLUMN_SUMMARY to "框架运行目录",
            Root.COLUMN_ICON to R.drawable.ic_jiuli,
            Root.COLUMN_MIME_TYPES to "*/*",
            Root.COLUMN_AVAILABLE_BYTES to app.filesDir.usableSpace,
        ))
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val parts = decode(documentId)
        val cursor = MatrixCursor(projection ?: DOCUMENT_COLUMNS)
        if (parts.isEmpty()) {
            cursor.addDocument(documentId, "JiuLi", null)
        } else {
            openPath(parts).use { fd ->
                val info = fd.stat()
                if (!visibleType(info)) throw FileNotFoundException("不支持的文件类型")
                cursor.addDocument(documentId, parts.last(), info)
            }
        }
        return cursor
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val parts = decode(parentDocumentId)
        val cursor = MatrixCursor(projection ?: DOCUMENT_COLUMNS)
        val directory = try { openPath(parts, directory = true) }
        catch (missing: FileNotFoundException) { if (parts.isEmpty()) return cursor else throw missing }
        directory.use { fd ->
            val base = pathOf(fd)
            if (parts.size < MAX_DEPTH) Files.newDirectoryStream(File(base).toPath()).use { entries ->
                entries.asSequence().take(MAX_ENTRIES).map { it.fileName.toString() }.filter(::visibleName)
                    .sortedBy { it.lowercase() }.forEach { name ->
                        val info = try { Os.lstat("$base/$name") } catch (_: ErrnoException) { null }
                        if (info != null && visibleType(info)) cursor.addDocument("$parentDocumentId/$name", name, info)
                    }
            }
        }
        return cursor
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val parent = runCatching { decode(parentDocumentId) }.getOrNull() ?: return false
        val child = runCatching { decode(documentId) }.getOrNull() ?: return false
        return child.size > parent.size && child.take(parent.size) == parent
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val parts = decode(documentId)
        if (parts.isEmpty()) throw FileNotFoundException("不能把目录作为文件打开")
        signal?.throwIfCanceled()
        if (mode != "r") return openForWrite(documentId, parts, mode, signal)
        val opened = openPath(parts)
        try {
            signal?.throwIfCanceled()
            val info = opened.stat()
            if (!OsConstants.S_ISREG(info.st_mode) || info.st_nlink != 1L) throw FileNotFoundException("只能打开普通文件")
            return opened
        } catch (failure: Exception) {
            opened.close()
            throw failure
        }
    }

    private fun openForWrite(documentId: String, parts: List<String>, mode: String,
                             signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode !in setOf("w", "wt", "wa", "rw", "rwt")) throw FileNotFoundException("不支持的写入方式")
        return try {
            RuntimeManager.get(app).openExternalFileForWrite(parts) { release ->
                decode(documentId)
                openPath(parts).use { pinned ->
                    signal?.throwIfCanceled()
                    val stat = pinned.stat()
                    if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_nlink != 1L) throw FileNotFoundException("只能写入普通文件")
                    val pinnedFile = File(pathOf(pinned))
                    RuntimeFiles(app).apply {
                        backupExternalEdit(parts, pinnedFile, stat.st_size)
                        queueLocalEdit(parts)
                    }
                    signal?.throwIfCanceled()
                    // Open the pinned inode with a close callback, not the caller-supplied path.
                    // Its lifetime blocks framework startup and synchronization until the client closes it.
                    val flags = ParcelFileDescriptor.parseMode(mode) and ParcelFileDescriptor.MODE_CREATE.inv()
                    ParcelFileDescriptor.open(pinnedFile, flags, Handler(Looper.getMainLooper())) {
                        release()
                        app.contentResolver.notifyChange(DocumentsContract.buildDocumentUri(access.authority, documentId), null)
                    }
                }
            }
        } catch (blocked: IllegalStateException) {
            throw FileNotFoundException(blocked.message ?: "暂时无法保存此文件")
        }
    }

    private fun decode(id: String): List<String> {
        val root = access.rootDocument ?: throw FileNotFoundException("系统文件访问已关闭")
        if (id == root) return emptyList()
        if (id.length > 16_448 || !id.startsWith("$root/")) throw FileNotFoundException("文件标识无效")
        val parts = id.substring(root.length + 1).split('/')
        if (parts.size > MAX_DEPTH || parts.any { !visibleName(it) }) throw FileNotFoundException("文件路径无效")
        return parts
    }

    /** Anchor each lookup to an already opened parent. O_NOFOLLOW also rejects a
     * link introduced after listing, unlike a separate canonical-path check. */
    private fun openPath(parts: List<String>, directory: Boolean = false): ParcelFileDescriptor {
        val relative = listOf("jiuli-runtime", "ubuntu", "root", "jiuli") + parts
        var current = openAt(app.filesDir.absolutePath, directory = true)
        try {
            for ((index, name) in relative.withIndex()) {
                val next = openAt("${pathOf(current)}/$name", directory || index < relative.lastIndex)
                val previous = current
                current = next
                previous.close()
            }
            return current
        } catch (failure: Exception) {
            current.close()
            throw failure
        }
    }

    private fun openAt(path: String, directory: Boolean): ParcelFileDescriptor = try {
        val flags = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK
        // Android 8.0 supports the open(2) flag but does not expose it in OsConstants.
        // This is the asm-generic O_CLOEXEC bit on arm64 and x86_64.
        val closeOnExec = if (Build.VERSION.SDK_INT >= 27) OsConstants.O_CLOEXEC else 0x80000
        if (!visibleType(Os.lstat(path))) throw FileNotFoundException("不支持的文件类型")
        val raw = Os.open(path, flags or closeOnExec, 0)
        try {
            val info = Os.fstat(raw)
            if (!visibleType(info) || (directory && !OsConstants.S_ISDIR(info.st_mode))) {
                throw FileNotFoundException("文件或目录已变化")
            }
            ParcelFileDescriptor.dup(raw)
        } finally { Os.close(raw) }
    } catch (_: ErrnoException) {
        throw FileNotFoundException("文件不可用")
    }

    private fun pathOf(fd: ParcelFileDescriptor) = "/proc/self/fd/${fd.fd}"
    private fun ParcelFileDescriptor.stat(): StructStat = try { Os.fstat(fileDescriptor) }
    catch (_: ErrnoException) { throw FileNotFoundException("文件不可用") }
    private fun visibleType(info: StructStat) = OsConstants.S_ISDIR(info.st_mode) ||
        (OsConstants.S_ISREG(info.st_mode) && info.st_nlink == 1L)

    private fun MatrixCursor.addDocument(id: String, name: String, info: StructStat?) {
        val folder = info == null || OsConstants.S_ISDIR(info.st_mode)
        val mime = if (folder) Document.MIME_TYPE_DIR else MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        add(values = mapOf(
            Document.COLUMN_DOCUMENT_ID to id, Document.COLUMN_DISPLAY_NAME to name, Document.COLUMN_MIME_TYPE to mime,
            Document.COLUMN_FLAGS to if (folder) 0 else Document.FLAG_SUPPORTS_WRITE,
            Document.COLUMN_SIZE to if (folder) null else info.st_size,
            Document.COLUMN_LAST_MODIFIED to info?.st_mtime?.times(1000),
        ))
    }

    private fun MatrixCursor.add(values: Map<String, Any?>) = addRow(columnNames.map(values::get))

    companion object {
        private const val MAX_DEPTH = 64
        private const val MAX_ENTRIES = 20_000
        private val SKIPPED_NAMES = setOf(".git", "node_modules")
        private val ROOT_COLUMNS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES)
        private val DOCUMENT_COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

        private fun visibleName(name: String): Boolean = WorkspaceMirror.isSafeName(name) &&
            name.none(Char::isISOControl) && name !in SKIPPED_NAMES && !name.startsWith(".jiuli-editor-")
    }
}

internal class RuntimeDocumentsAccess(private val app: Context) {
    private val prefs = app.getSharedPreferences("runtime-documents", Context.MODE_PRIVATE)
    val authority get() = authority(app)
    val rootDocument: String? get() = prefs.getString("root", null)

    fun setEnabled(enabled: Boolean) {
        if (enabled == (rootDocument != null)) return
        val change = prefs.edit()
        if (enabled) change.putString("root", UUID.randomUUID().toString()) else change.remove("root")
        check(change.commit()) { "无法保存系统文件访问设置" }
        if (!enabled) app.revokeUriPermission(Uri.Builder().scheme("content").authority(authority).build(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        app.contentResolver.notifyChange(DocumentsContract.buildRootsUri(authority), null)
    }

    companion object {
        const val ROOT = "runtime"
        fun authority(context: Context) = "${context.packageName}.documents"
    }
}
