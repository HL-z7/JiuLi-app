package com.hlz7.jiuli.runtime

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.GZIPInputStream

/** Extracts only ordinary files, directories and contained links into a private staging root. */
object SafeTar {
    fun extractGzip(archive: File, directory: File, onEntry: (Int) -> Unit = {}) {
        GZIPInputStream(archive.inputStream().buffered()).use { extract(it, directory, "", onEntry) }
    }

    fun extractDebian(archive: File, directory: File, abi: String, onEntry: (Int) -> Unit = {}) {
        val arch = if (abi == "arm64-v8a") "aarch64" else "x86_64"
        archive.inputStream().buffered().use { input ->
            org.tukaani.xz.XZInputStream(input, 128 * 1024).use {
                extract(it, directory, "debian-trixie-$arch", onEntry)
            }
        }
    }

    private fun extract(input: InputStream, directory: File, prefix: String, onEntry: (Int) -> Unit) {
        fun relative(name: String): String {
            if (prefix.isEmpty()) return name
            require(name == prefix || name.startsWith("$prefix/")) { "系统归档顶层目录异常" }
            return name.removePrefix(prefix).removePrefix("/")
        }
        require(!directory.exists() || directory.list().isNullOrEmpty()) { "解包目录必须为空" }
        directory.mkdirs()
        val root = directory.canonicalFile.toPath()
        var total = 0L
        var count = 0
        val links = mutableListOf<Triple<Path, Path, Int>>()
        val directoryModes = mutableListOf<Pair<Path, Int>>()
        TarArchiveInputStream(input).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                require(++count <= 300_000) { "归档文件数超出限制" }
                require(entry.size in 0..536_870_912L) { "归档单文件过大" }
                total += entry.size
                require(total <= 3_221_225_472L) { "归档解包总量超出限制" }
                val path = contained(root, relative(entry.name))
                if (path == root) continue
                ensureSafeParents(root, path.parent, entry.name)
                require(!Files.isSymbolicLink(path)) { "不允许覆盖归档链接" }
                when {
                    entry.isDirectory -> { Files.createDirectories(path); directoryModes += path to entry.mode }
                    entry.isSymbolicLink -> {
                        val target = if (entry.linkName.startsWith('/')) contained(root, entry.linkName.removePrefix("/"))
                            else path.parent.resolve(entry.linkName).normalize()
                        require(target.startsWith(root)) { "归档符号链接越界" }
                        Os.symlink(path.parent.relativize(target).toString(), path.toString())
                    }
                    entry.isLink -> links += Triple(path, contained(root, relative(entry.linkName)), entry.mode)
                    entry.isFile -> {
                        require(!Files.exists(path, NOFOLLOW_LINKS) || Files.isRegularFile(path, NOFOLLOW_LINKS)) { "归档文件类型冲突" }
                        path.toFile().outputStream().use { output -> tar.copyTo(output) }
                        mode(path, entry.mode)
                    }
                    // Android provides /dev through a read-only choice of guest bind mounts.
                    entry.isBlockDevice || entry.isCharacterDevice || entry.isFIFO -> Unit
                    else -> error("不支持的归档条目：${entry.name}")
                }
                if (count % 500 == 0) onEntry(count)
            }
        }
        var linkedBytes = 0L
        links.forEach { (path, target, entryMode) ->
            require(!Files.exists(path, NOFOLLOW_LINKS)) { "硬链接目标路径已存在" }
            require(isWithinRoot(root, path.parent.toFile())) { "硬链接父目录越界" }
            require(Files.isRegularFile(target, NOFOLLOW_LINKS) && isWithinRoot(root, target.toFile())) { "无效硬链接目标" }
            val size = Files.size(target)
            linkedBytes += size
            require(linkedBytes + total <= 3_221_225_472L) { "归档硬链接展开总量超出限制" }
            target.toFile().inputStream().use { input -> path.toFile().outputStream().use { output -> input.copyTo(output) } }
            mode(path, entryMode)
        }
        directoryModes.asReversed().forEach { (path, value) -> mode(path, value) }
        onEntry(count)
    }

    private fun ensureSafeParents(root: Path, parent: Path, entry: String) {
        require(parent.startsWith(root)) { "归档父目录越界：$entry" }
        var current = root
        root.relativize(parent).forEach { component ->
            current = current.resolve(component)
            if (!Files.exists(current, NOFOLLOW_LINKS)) Files.createDirectory(current)
            require(!Files.isSymbolicLink(current) && Files.isDirectory(current, NOFOLLOW_LINKS) &&
                isWithinRoot(root, current.toFile())) {
                "归档父目录越界：root=${root.toFile().canonicalPath} parent=${current.toFile().canonicalPath} entry=$entry"
            }
        }
    }

    private fun isWithinRoot(root: Path, candidate: File): Boolean {
        val rootPath = root.toFile().canonicalPath.trimEnd(File.separatorChar)
        val candidatePath = candidate.canonicalPath
        return candidatePath == rootPath || candidatePath.startsWith(rootPath + File.separator)
    }

    private fun contained(root: Path, name: String): Path {
        require(!name.startsWith('/') && !name.contains('\\') && !name.contains('\u0000')) { "无效归档路径" }
        val result = root.resolve(name).normalize()
        require(result.startsWith(root)) { "归档路径越界" }
        return result
    }

    private fun mode(path: Path, mode: Int) {
        val flags = listOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE)
        if (System.getProperty("java.vm.name") == "Dalvik") {
            Os.chmod(path.toString(), mode and 0x1ff)
        } else if (java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, flags.filterIndexed { i, _ -> mode and (256 shr i) != 0 }.toSet())
        }
    }
}
