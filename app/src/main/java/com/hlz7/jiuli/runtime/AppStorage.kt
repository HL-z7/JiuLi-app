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

data class StorageBucket(val id: String, val name: String, val description: String, val bytes: Long, val defaultSelected: Boolean = false)

class AppStorage(context: Context) {
    var skippedEntries: Int = 0
        private set
    private val app = context.applicationContext
    private val runtime = RuntimeManager.get(app)
    private fun targets(): Map<String, List<File>> = mapOf(
        "downloads" to listOf(File(app.cacheDir, "release-downloads"), File(app.filesDir, "jiuli-runtime/downloads")),
        "media" to listOf(File(app.cacheDir, "chat-media"), File(app.cacheDir, "media-exports")),
        "outgoing" to listOf(File(app.filesDir, "outgoing-media")),
        "stickers" to listOf(File(app.filesDir, "stickers")),
        "backups" to listOf(File(app.filesDir, "file-backups"), File(app.filesDir, "database-backups"), File(app.filesDir, "ai-file-backups")),
        "trash" to listOf(File(app.filesDir, "plugin-trash")),
        "logs" to listOf(File(runtime.frameworkDirectory(), "logs")),
        "terminal" to listOf(File(app.filesDir, "terminal-history")),
        "wallpapers" to File(app.filesDir, "backgrounds").listFiles().orEmpty().filter {
            val appearance = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            it.name !in setOf(appearance.getString("backgroundName", null), appearance.getString("splashBackgroundName", null))
        },
    )
    suspend fun inspect(): Pair<Long, List<StorageBucket>> = withContext(Dispatchers.IO) {
        skippedEntries = 0
        val groups = targets()
        val definitions = listOf(
            Triple("downloads", "安装包与下载缓存", "可重新下载，不删除已安装环境"),
            Triple("media", "消息媒体缓存与导出临时文件", "再次查看时可能需要重新下载"),
            Triple("outgoing", "已发送媒体的本机副本", "清理后部分已发图片预览可能不可用"),
            Triple("backups", "编辑器与数据库备份", "保存文件和修改数据库前创建的恢复副本"),
            Triple("trash", "已卸载插件回收站", "主动清理后无法从回收站恢复"),
            Triple("logs", "框架日志文件", "需停止框架与交互终端后清理"),
            Triple("terminal", "终端历史会话", "本机加密的终端输出快照；需先停止交互终端"),
            Triple("wallpapers", "历史背景图片", "保留当前正在使用的背景"),
            Triple("stickers", "本地表情库", "这是主动收藏的内容，建议保留"),
        )
        val buckets = definitions.map { (id, name, detail) ->
            StorageBucket(id, name, detail, groups.getValue(id).sumOf(::bytes), id in setOf("downloads", "media", "wallpapers"))
        }
        val total = bytes(File(app.applicationInfo.dataDir)) + File(app.applicationInfo.sourceDir).length() +
            bytes(File(app.applicationInfo.nativeLibraryDir))
        total to buckets
    }
    suspend fun clean(ids: Set<String>): Long = withContext(Dispatchers.IO) {
        check(!runtime.state.value.busy && !ProtocolRuntime.get(app).state.value.busy && !AppUpdates.get(app).state.value.busy) {
            "安装、更新或同步进行中，请等待后再清理"
        }
        if ("logs" in ids) check(!runtime.state.value.running && !InteractiveTerminal.get(app).state.value.running) { "请先停止框架与交互终端再清理日志" }
        if ("terminal" in ids) check(!InteractiveTerminal.get(app).state.value.running) { "请先停止交互终端再清理历史" }
        val mapping = targets()
        require(ids.all { it in mapping }) { "清理项目无效" }
        var removed = 0L
        for (id in ids) for (file in mapping.getValue(id)) {
            currentCoroutineContext().ensureActive()
            val path = file.absoluteFile.toPath().normalize()
            val anchors = listOf(app.filesDir.canonicalFile.toPath(), app.cacheDir.canonicalFile.toPath())
            val anchor = anchors.firstOrNull { path != it && path.startsWith(it) } ?: error("清理路径越界")
            var parent = anchor
            anchor.relativize(path).forEach { component ->
                parent = parent.resolve(component)
                require(!Files.isSymbolicLink(parent)) { "清理路径含符号链接，已跳过" }
            }
            removed += bytes(file)
            val keepRoot = file.isDirectory
            if (file.exists()) Files.walk(path).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { target -> if (!keepRoot || target != path) Files.deleteIfExists(target) }
            }
        }
        if ("stickers" in ids) app.getSharedPreferences("sticker-labels", Context.MODE_PRIVATE).edit().clear().apply()
        if ("media" in ids) ChatMediaHolder.clear(app)
        removed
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
