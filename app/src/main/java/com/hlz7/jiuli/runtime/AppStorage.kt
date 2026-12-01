package com.hlz7.jiuli.runtime

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

data class StorageBucket(val id: String, val name: String, val description: String, val bytes: Long,
    val defaultSelected: Boolean, val blocked: String?)
data class StorageCleanup(val bytes: Long, val skipped: Map<String, String>)

class AppStorage(context: Context) {
    var skippedEntries: Int = 0
        private set
    private val app = context.applicationContext
    private val runtime = RuntimeManager.get(app)
    private fun targets(): Map<String, List<File>> = mapOf(
        "downloads" to listOf(File(app.cacheDir, "release-downloads"), File(app.filesDir, "jiuli-runtime/downloads")),
        "media" to listOf(File(app.cacheDir, "chat-media")),
        "exports" to listOf(File(app.cacheDir, "media-exports")),
        "updates" to listOf(File(app.cacheDir, "updates")),
        "outgoing" to listOf(File(app.filesDir, "outgoing-media")),
        "stickers" to listOf(File(app.filesDir, "stickers")),
        "backups" to listOf(File(app.filesDir, "file-backups"), File(app.filesDir, "ai-file-backups")),
        "database" to listOf(File(app.filesDir, "database-backups")),
        "trash" to listOf(File(app.filesDir, "plugin-trash")),
        "fileTrash" to listOf(File(app.filesDir, "file-trash")),
        "logs" to listOf(File(runtime.frameworkDirectory(), "logs")),
        "runtimeTemp" to listOf(runtime.guestFile("tmp")),
        "aptArchives" to listOf(runtime.guestFile("var/cache/apt/archives")),
        "aptIndexes" to listOf(runtime.guestFile("var/lib/apt/lists")),
        "terminal" to listOf(File(app.filesDir, "terminal-history")),
        "wallpapers" to File(app.filesDir, "backgrounds").listFiles().orEmpty().filter {
            val appearance = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            it.name !in setOf(appearance.getString("backgroundName", null), appearance.getString("splashBackgroundName", null))
        },
    )
    private val stoppedOnly = setOf("logs", "runtimeTemp", "aptArchives", "aptIndexes", "downloads")
    private val defaults = setOf("downloads", "media", "exports", "wallpapers")
    private fun blocked(id: String): String? {
        val terminal = InteractiveTerminal.get(app).state.value
        return when {
            runtime.state.value.busy || ProtocolRuntime.get(app).state.value.busy ||
                (AppUpdates.get(app).state.value.busy && id in setOf("updates", "downloads")) -> "有安装、更新或同步任务正在使用这些文件"
            id in stoppedOnly && (runtime.state.value.running || terminal.running || terminal.closing) -> "请先停止框架和交互终端"
            id == "terminal" && (terminal.running || terminal.closing) -> "请先结束终端会话"
            else -> null
        }
    }
    suspend fun inspect(): Pair<Long, List<StorageBucket>> = withContext(Dispatchers.IO) {
        skippedEntries = 0
        val groups = targets()
        val definitions = listOf(
            Triple("downloads", "安装包与下载缓存", "可重新下载，不删除已安装环境"),
            Triple("media", "消息媒体缓存", "再次查看时可能需要重新下载"),
            Triple("exports", "临时分享文件", "仅清理 App 留下的导出副本"),
            Triple("updates", "已下载的 App 更新", "下次安装更新时重新下载"),
            Triple("aptArchives", "APT 软件包缓存", "保留已安装的软件和 APT 锁文件"),
            Triple("aptIndexes", "APT 软件包索引", "清理后安装软件前需重新运行 apt update"),
            Triple("runtimeTemp", "Linux 临时目录", "清理运行环境 /tmp，保留目录本身"),
            Triple("outgoing", "已发送媒体的本机副本", "清理后部分已发图片预览可能不可用"),
            Triple("backups", "编辑器和助手备份", "清理已保存的文件恢复副本"),
            Triple("database", "数据库备份", "当前数据库保留，已选备份无法恢复"),
            Triple("trash", "已卸载插件回收站", "主动清理后无法从回收站恢复"),
            Triple("fileTrash", "文件回收站", "永久清理此前移入回收站的文件"),
            Triple("logs", "框架日志文件", "需停止框架与交互终端后清理"),
            Triple("terminal", "终端历史会话", "本机加密的终端输出快照；需先停止交互终端"),
            Triple("wallpapers", "历史背景图片", "保留当前正在使用的背景"),
            Triple("stickers", "本地表情库", "这是主动收藏的内容，建议保留"),
        )
        val buckets = definitions.map { (id, name, detail) ->
            StorageBucket(id, name, detail, groups.getValue(id).sumOf(::bytes), id in defaults, blocked(id))
        }
        val total = bytes(File(app.applicationInfo.dataDir)) + File(app.applicationInfo.sourceDir).length() +
            bytes(File(app.applicationInfo.nativeLibraryDir))
        total to buckets
    }
    suspend fun clean(ids: Set<String>): StorageCleanup = withContext(Dispatchers.IO) {
        val mapping = targets()
        require(ids.all { it in mapping }) { "清理项目无效" }
        var removed = 0L
        val skipped = linkedMapOf<String, String>()
        for (id in ids) {
            currentCoroutineContext().ensureActive()
            try {
                blocked(id)?.let { error(it) }
                val cleanGroup: suspend () -> Unit = {
                    for (file in mapping.getValue(id)) {
                        currentCoroutineContext().ensureActive()
                        remove(file, skipLock = id in setOf("aptArchives", "aptIndexes"),
                            keepDirectory = id != "wallpapers") { removed += it }
                    }
                    when (id) {
                        "stickers" -> app.getSharedPreferences("sticker-labels", Context.MODE_PRIVATE).edit().clear().apply()
                        "media" -> ChatMediaHolder.clear(app)
                        "updates" -> AppUpdates.get(app).forgetMissingApk()
                        "logs" -> runtime.clearLogs()
                    }
                }
                if (id in stoppedOnly) runtime.withStoppedFiles(cleanGroup) else cleanGroup()
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) {
                skipped[id] = blocked(id) ?: when (failure) {
                    is java.io.IOException, is SecurityException -> "部分文件不可访问"
                    else -> failure.message ?: "清理未完成"
                }
            }
        }
        StorageCleanup(removed, skipped)
    }

    private fun remove(file: File, skipLock: Boolean, keepDirectory: Boolean, removed: (Long) -> Unit) {
        val absolute = file.absoluteFile.toPath().normalize()
        val anchors = listOf(app.filesDir, app.cacheDir).map { it.absoluteFile.toPath().normalize() }
        val anchor = anchors.firstOrNull { absolute != it && absolute.startsWith(it) } ?: error("清理路径越界")
        // Android can expose the same app directory as /data/user/0 and /data/data.
        // Resolve only the trusted app root, then check each child without following links.
        var path = anchor.toFile().canonicalFile.toPath()
        anchor.relativize(absolute).forEach { component ->
            path = path.resolve(component)
            require(!Files.isSymbolicLink(path)) { "清理路径含符号链接" }
        }
        if (!Files.exists(path)) return
        var failed = false
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(target: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (skipLock && target == path.resolve("lock")) return FileVisitResult.CONTINUE
                try { if (Files.deleteIfExists(target) && attrs.isRegularFile) removed(attrs.size()) }
                catch (_: java.io.IOException) { failed = true }
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(target: Path, error: java.io.IOException): FileVisitResult {
                failed = true
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, error: java.io.IOException?): FileVisitResult {
                if (error != null) failed = true
                else if ((!keepDirectory || dir != path) && (!skipLock || dir != path.resolve("partial"))) {
                    try { Files.deleteIfExists(dir) } catch (_: java.io.IOException) { failed = true }
                }
                return FileVisitResult.CONTINUE
            }
        })
        check(!failed) { "部分文件不可访问" }
    }
    private fun bytes(file: File): Long {
        if (!file.exists() || Files.isSymbolicLink(file.toPath())) return 0
        if (file.isFile) return file.length()
        var total = 0L
        // Linux rootfs contains mount points and unreadable directories. A single denial must
        // not discard all the independently readable cache categories.
        var entries = 0
        try {
            Files.walkFileTree(file.toPath(), object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                    if (++entries > 500_000) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
                override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return if (++entries > 500_000) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(path: Path, failure: java.io.IOException): FileVisitResult {
                    skippedEntries++
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, failure: java.io.IOException?): FileVisitResult {
                    if (failure != null) skippedEntries++
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (_: java.io.IOException) {
            skippedEntries++
        } catch (_: SecurityException) {
            skippedEntries++
            }
        return total
    }
    private object ChatMediaHolder {
        fun clear(context: Context) { com.hlz7.jiuli.protocol.ChatMedia.get(context).imageLoader.memoryCache?.clear() }
    }
}
