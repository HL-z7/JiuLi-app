package com.hlz7.jiuli.runtime

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

object SafeZip {
    /** Symlink ZIP entries are extracted as ordinary bytes, never followed or created as links. */
    fun extract(archive: File, destination: File, maxEntries: Int = 100_000,
                maxBytes: Long = 3L * 1024 * 1024 * 1024, maxDepth: Int = 128, checkCancelled: () -> Unit = {}) {
        require(!destination.exists() || destination.list().isNullOrEmpty()) { "解包暂存目录必须为空" }
        check(destination.mkdirs() || destination.isDirectory)
        val root = destination.canonicalFile.toPath()
        var total = 0L
        var count = 0
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                checkCancelled()
                val entry = zip.nextEntry ?: break
                require(++count <= maxEntries) { "ZIP 文件数量超过限制" }
                val name = entry.name
                require(name.isNotBlank() && !name.startsWith('/') && !name.contains('\\') &&
                    !name.contains('\u0000') && !name.contains(':') && name.split('/').none { it == ".." }) { "ZIP 包含越界路径" }
                val path = root.resolve(name).normalize()
                require(path.startsWith(root)) { "ZIP 路径越界" }
                if (path == root) {
                    require(entry.isDirectory) { "ZIP 根条目类型无效" }
                    continue
                }
                require(root.relativize(path).nameCount <= maxDepth) { "ZIP 目录层级超过限制" }
                var parent = root
                for (part in root.relativize(path.parent ?: root)) {
                    parent = parent.resolve(part)
                    require(!Files.isSymbolicLink(parent)) { "ZIP 父目录含符号链接" }
                    Files.createDirectories(parent)
                }
                require(!Files.isSymbolicLink(path)) { "ZIP 不能覆盖符号链接" }
                if (entry.isDirectory) Files.createDirectories(path) else {
                    require(!Files.exists(path)) { "ZIP 包含重复文件" }
                    var fileBytes = 0L
                    Files.newOutputStream(path).use { output ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            checkCancelled()
                            val read = zip.read(buffer)
                            if (read < 0) break
                            fileBytes += read; total += read
                            require(fileBytes <= 512L * 1024 * 1024 && total <= maxBytes) { "ZIP 解包大小超过限制" }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }
}
