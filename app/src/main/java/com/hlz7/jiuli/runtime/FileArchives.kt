package com.hlz7.jiuli.runtime

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val FILE_TRANSFER_LIMIT = 512L * 1024 * 1024

/** Writes relative entries to a staged ZIP. The caller publishes it after the stream closes. */
internal suspend fun writeFileArchive(
    output: File,
    paths: List<List<String>>,
    entry: suspend (List<String>) -> WorkspaceFile,
    children: suspend (List<String>) -> List<WorkspaceFile>,
    open: (WorkspaceFile) -> InputStream,
    checkpoint: () -> Unit,
) {
    val budget = FileTransferBudget(checkpoint)
    val names = mutableSetOf<String>()
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        suspend fun append(path: List<String>, name: String, item: WorkspaceFile) {
            budget.entry(path)
            val zipPath = if (item.isDirectory) "$name/" else name
            require(names.add(zipPath)) { "压缩包中存在重复路径：$zipPath" }
            zip.putNextEntry(ZipEntry(zipPath).apply { if (item.modifiedAt > 0) time = item.modifiedAt })
            if (!item.isDirectory) open(item).use { budget.copy(it, zip) }
            zip.closeEntry()
            if (item.isDirectory) children(path).forEach { child -> append(path + child.name, "$name/${child.name}", child) }
        }
        val commonParent = paths.first().dropLast(1).takeWhileIndexed { index, segment ->
            paths.all { it.size > index + 1 && it[index] == segment }
        }
        for (path in paths) append(path, path.drop(commonParent.size).joinToString("/"), entry(path))
    }
}

private inline fun <T> List<T>.takeWhileIndexed(predicate: (Int, T) -> Boolean): List<T> {
    val firstMismatch = indices.firstOrNull { !predicate(it, this[it]) } ?: size
    return take(firstMismatch)
}

internal class FileTransferBudget(private val checkpoint: () -> Unit) {
    private val buffer = ByteArray(64 * 1024)
    private var bytes = 0L
    private var entries = 0

    fun entry(path: List<String>) {
        checkpoint()
        require(path.size in 1..64 && WorkspaceMirror.isSafeName(path.last())) { "条目名称或目录层级不受支持" }
        require(++entries <= 20_000) { "文件超过 20,000 项，请分批处理" }
    }

    fun copy(input: InputStream, output: OutputStream) {
        while (true) {
            checkpoint()
            val size = input.read(buffer)
            if (size < 0) break
            bytes += size
            require(bytes <= FILE_TRANSFER_LIMIT) { "文件超过 512 MiB，请分批处理" }
            output.write(buffer, 0, size)
        }
    }
}
