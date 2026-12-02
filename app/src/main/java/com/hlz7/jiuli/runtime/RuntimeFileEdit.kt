package com.hlz7.jiuli.runtime

import android.content.Context
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.widget.Toast
import kotlinx.coroutines.runBlocking
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/** Resolve one component at a time relative to an opened directory, without following links. */
internal object RuntimePathAccess {
    private val project = listOf("jiuli-runtime", "ubuntu", "root", "jiuli")
    fun path(fd: ParcelFileDescriptor) = "/proc/self/fd/${fd.fd}"
    fun stat(fd: ParcelFileDescriptor): StructStat = try { Os.fstat(fd.fileDescriptor) }
    catch (_: ErrnoException) { throw FileNotFoundException("文件不可用") }
    fun visibleType(info: StructStat): Boolean = OsConstants.S_ISDIR(info.st_mode) ||
        (OsConstants.S_ISREG(info.st_mode) && info.st_nlink == 1L)
    fun safeName(name: String) = WorkspaceMirror.isSafeName(name) && name.none(Char::isISOControl)

    fun open(app: Context, parts: List<String>, directory: Boolean = false): ParcelFileDescriptor {
        require(parts.size <= 64 && parts.all(::safeName)) { "文件路径无效" }
        val relative = project + parts
        var current = openAt(app.filesDir.absolutePath, directory = true)
        try {
            for ((index, name) in relative.withIndex()) {
                val next = openAt("${path(current)}/$name", directory || index < relative.lastIndex)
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

    fun openChild(parent: ParcelFileDescriptor, name: String) = openAt("${path(parent)}/$name", false)

    private fun openAt(path: String, directory: Boolean): ParcelFileDescriptor = try {
        val flags = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK
        // Android 8.0 supports the asm-generic O_CLOEXEC flag, but does not expose it in OsConstants.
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
}

/** A writer edits a sibling draft. Readers keep seeing the old complete file until a single rename. */
internal class RuntimeFileEdit private constructor(
    private val app: Context, private val path: List<String>, private val parent: ParcelFileDescriptor,
    private val draftEntry: File, private val draftFd: ParcelFileDescriptor,
    private val original: Version, private val byteLimit: Long,
) : Closeable {
    private data class Identity(val device: Long, val inode: Long, val size: Long, val modified: Long, val changed: Long, val mode: Int)
    private data class Version(val identity: Identity, val digest: List<Byte>)
    private var committed = false
    val draft: File get() = File(RuntimePathAccess.path(draftFd))

    private fun confirmDraftEntry() {
        val pinned = RuntimePathAccess.stat(draftFd)
        val current = Os.lstat(draftEntry.absolutePath)
        check(OsConstants.S_ISREG(current.st_mode) && current.st_nlink == 1L &&
            current.st_dev == pinned.st_dev && current.st_ino == pinned.st_ino) { "保存暂存文件已变化" }
    }

    fun commit(files: RuntimeFiles) {
        val root = RuntimePathAccess
        check(draft.length() <= byteLimit) { "修改后的文件过大" }
        root.open(app, path.dropLast(1), directory = true).use { currentParent ->
            val expected = root.stat(parent)
            val actual = root.stat(currentParent)
            check(actual.st_dev == expected.st_dev && actual.st_ino == expected.st_ino) { CONFLICT }
        }
        val destination = File(root.path(parent), path.last())
        root.openChild(parent, path.last()).use { current ->
            check(snapshot(current, byteLimit) == original) { CONFLICT }
            files.backupExternalEdit(path, File(root.path(current)), original.identity.size)
            check(snapshot(current, byteLimit) == original &&
                identity(Os.lstat(destination.absolutePath)) == original.identity) { CONFLICT }
            confirmDraftEntry()
            Os.fchmod(draftFd.fileDescriptor, original.identity.mode and 0x1ff)
            Os.rename(draftEntry.absolutePath, destination.absolutePath)
            committed = true
        }
        files.queueLocalEdit(path)
    }

    fun preserveDraft(): String? {
        if (committed || !draft.isFile) return null
        // Do not keep a script extension on a conflict copy where a plugin watcher could load it.
        val name = "编辑冲突-${UUID.randomUUID().toString().take(8)}-${path.last().take(60)}.draft"
        val result = File(RuntimePathAccess.path(parent), name)
        if (runCatching { confirmDraftEntry() }.isSuccess) Os.rename(draftEntry.absolutePath, result.absolutePath)
        else draft.copyTo(result)
        return (path.dropLast(1) + name).joinToString("/")
    }

    override fun close() {
        try {
            if (!committed && runCatching { confirmDraftEntry() }.isSuccess) draftEntry.delete()
        } finally {
            try { draftFd.close() } finally { parent.close() }
        }
    }

    companion object {
        const val STAGING_PREFIX = ".jiuli-editor-"
        private const val CONFLICT = "原文件已变化，当前修改没有覆盖原文件"

        fun prepare(app: Context, path: List<String>, limit: Long, signal: CancellationSignal? = null): RuntimeFileEdit {
            require(path.isNotEmpty() && path.size <= 64 && path.all(RuntimePathAccess::safeName) &&
                path.none { it.startsWith(STAGING_PREFIX) }) { "文件路径无效" }
            val root = RuntimePathAccess
            val parent = root.open(app, path.dropLast(1), directory = true)
            try {
                val draft = File.createTempFile(STAGING_PREFIX, ".tmp", File(root.path(parent)))
                var opened: ParcelFileDescriptor? = null
                try {
                    val pin = root.openChild(parent, draft.name).also { opened = it }
                    val version = root.openChild(parent, path.last()).use { fd ->
                        File(root.path(pin)).outputStream().use { snapshot(fd, limit, it, signal) }
                    }
                    return RuntimeFileEdit(app, path.toList(), parent, draft, pin, version, limit)
                } catch (failure: Exception) {
                    opened?.close()
                    draft.delete()
                    throw failure
                }
            } catch (failure: Exception) {
                parent.close()
                throw failure
            }
        }

        private fun identity(info: StructStat) = Identity(info.st_dev, info.st_ino, info.st_size, info.st_mtime,
            info.st_ctime, info.st_mode)

        private fun snapshot(fd: ParcelFileDescriptor, limit: Long, out: OutputStream? = null,
                             signal: CancellationSignal? = null): Version {
            val root = RuntimePathAccess
            val stat = root.stat(fd)
            require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L) { "只能编辑普通文件" }
            require(stat.st_size <= limit) { "文件超过编辑大小限制" }
            val before = identity(stat)
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            File(root.path(fd)).inputStream().use { input ->
                val bytes = ByteArray(32 * 1024)
                while (true) {
                    signal?.throwIfCanceled()
                    val length = input.read(bytes)
                    if (length < 0) break
                    size += length
                    require(size <= limit) { "文件超过编辑大小限制" }
                    digest.update(bytes, 0, length)
                    out?.write(bytes, 0, length)
                }
            }
            check(size == before.size && identity(root.stat(fd)) == before) { CONFLICT }
            return Version(before, digest.digest().toList())
        }
    }
}

/** Shared writer for SAF and per-file editor grants. The close callback runs off the UI thread. */
internal object ExternalRuntimeFileEdit {
    private const val LIMIT_BYTES = 64L * 1024 * 1024
    private val handler by lazy { Handler(HandlerThread("jiuli-file-save").apply { start() }.looper) }

    fun open(app: Context, path: List<String>, mode: String, signal: CancellationSignal? = null,
             validate: () -> Unit = {}, changed: () -> Unit = {}): ParcelFileDescriptor {
        if (mode !in setOf("w", "wt", "wa", "rw", "rwt")) throw FileNotFoundException("不支持的写入方式")
        val runtime = RuntimeManager.get(app)
        return try {
            runtime.openExternalFileForWrite(path) { release ->
                validate()
                val edit = RuntimeFileEdit.prepare(app, path, LIMIT_BYTES, signal)
                try {
                    signal?.throwIfCanceled()
                    val flags = ParcelFileDescriptor.parseMode(mode) and ParcelFileDescriptor.MODE_CREATE.inv()
                    ParcelFileDescriptor.open(edit.draft, flags, handler) { error ->
                        try {
                            if (error != null) throw error
                            runBlocking {
                                runtime.withEditableFile(path, external = true) {
                                    validate()
                                    edit.commit(RuntimeFiles(app))
                                }
                            }
                            changed()
                        } catch (failure: Exception) {
                            val recovered = runCatching { edit.preserveDraft() }.getOrNull()
                            val message = if (recovered != null) "外部编辑未写回原文件，修改保存在 $recovered"
                                else "外部编辑保存未完成：${failure.message.orEmpty()}"
                            runtime.reportFileEdit(message)
                            Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                            }
                        } finally {
                            try { runCatching { edit.close() } } finally { release() }
                        }
                    }
                } catch (failure: Exception) { edit.close(); throw failure }
            }
        } catch (blocked: IllegalStateException) {
            throw FileNotFoundException(blocked.message ?: "暂时无法保存此文件")
        } catch (invalid: IllegalArgumentException) {
            throw FileNotFoundException(invalid.message ?: "不支持这个文件")
        }
    }
}
