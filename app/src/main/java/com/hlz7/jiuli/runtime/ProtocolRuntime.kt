package com.hlz7.jiuli.runtime

import android.content.Context
import android.system.Os
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ProtocolRuntimeState(
    val busy: Boolean = false, val running: Boolean = false, val installed: Boolean = false,
    val phase: String = "未安装 NC", val progress: Float = 0f, val version: String = "",
    val logs: String = "", val error: String? = null, val qqReady: Boolean = false,
)

class ProtocolRuntime private constructor(context: Context) {
    private val app = context.applicationContext
    private val runtime = RuntimeManager.get(app)
    private val directory = runtime.protocolDirectory()
    private val metadata = File(directory, "installed.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(ProtocolRuntimeState(installed = metadata.isFile,
        version = runCatching { JSONObject(metadata.readText()).getString("version") }.getOrDefault(""),
        phase = if (metadata.isFile) "NC 已安装" else "未安装 NC", qqReady = runtime.hasLinuxQq()))
    val state: StateFlow<ProtocolRuntimeState> = mutable
    private var process: Process? = null
    @Volatile private var stopRequested = false
    private var installation: Job? = null
    @Volatile private var downloader: GitHubSources? = null

    fun install(source: ProtocolSource, release: SourceRelease, asset: ReleaseAsset, checksum: String) {
        check(!mutable.value.busy && !mutable.value.running) { "请先停止 NC 或等待当前操作结束" }
        mutable.update { it.copy(busy = true, phase = "下载 ${asset.name}", progress = 0f, error = null) }
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        installation = scope.launch {
            var staging: File? = null
            try {
                require(asset.name.endsWith(".zip", true)) { "请选择 NapCat.Shell.zip 或兼容的 ZIP 包" }
                val downloads = GitHubSources(app)
                downloader = downloads
                val archive = downloads.download(source, release, asset, checksum) { p -> mutable.update { it.copy(progress = p.fraction * 0.75f) } }
                mutable.update { it.copy(phase = "校验通过，正在解包", progress = 0.78f) }
                val versions = File(directory, "versions").apply { mkdirs() }
                staging = File(versions, ".staging-${UUID.randomUUID()}")
                val job = currentCoroutineContext().job
                SafeZip.extract(archive, staging) { job.ensureActive() }
                val root = staging.takeIf { File(it, "napcat.mjs").isFile } ?: staging.listFiles()?.singleOrNull()
                    ?.takeIf { it.isDirectory && File(it, "napcat.mjs").isFile } ?: error("安装包没有 napcat.mjs，未激活")
                val configuration = File(directory, "profile/config").apply { mkdirs() }
                val bundled = File(root, "config")
                if (bundled.isDirectory) {
                    bundled.walkTopDown().filter { it.isFile }.forEach { input ->
                        val target = File(configuration, input.relativeTo(bundled).path)
                        if (!target.exists()) { target.parentFile?.mkdirs(); input.copyTo(target) }
                    }
                    check(bundled.renameTo(File(root, "config-defaults"))) { "无法保留 NC 默认配置" }
                }
                // Relative link stays valid after the version directory is activated.
                Os.symlink("../../profile/config", File(root, "config").absolutePath)
                val destination = File(versions, checksum.lowercase())
                if (!destination.exists()) check(root.renameTo(destination)) { "无法激活版本目录" }
                val active = File(directory, "active")
                require(Files.isSymbolicLink(active.toPath()) || !active.exists()) { "active 路径类型异常，已保留原文件" }
                val pending = File(directory, ".active-${UUID.randomUUID()}")
                Os.symlink("versions/${destination.name}", pending.absolutePath)
                try { Files.move(pending.toPath(), active.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
                finally { Files.deleteIfExists(pending.toPath()) }
                File(directory, "installed.json.tmp").apply {
                    writeText(JSONObject().put("version", release.tag).put("sha256", checksum.lowercase())
                        .put("repository", GitHubSources.repository(source.repository)).toString())
                    check(renameTo(metadata))
                }
                mutable.update { it.copy(installed = true, version = release.tag, progress = 0.88f, phase = "NC 文件已安装，检查 Linux QQ") }
                if (source.qqPackageUrl.isNotBlank() || runtime.hasLinuxQq()) {
                    val qqPackage = if (source.qqPackageUrl.isNotBlank())
                        downloads.downloadUrl(source.qqPackageUrl, source.qqPackageSha256) else null
                    runtime.prepareProtocolQq(qqPackage)
                }
                mutable.update { it.copy(progress = 1f, qqReady = runtime.hasLinuxQq(),
                    phase = if (runtime.hasLinuxQq()) "NC 安装完成，可启动登录" else "NC 已安装，请配置 Linux QQ 安装包后准备运行依赖") }
                append("NC ${release.tag} 校验并安装完成；配置保存在独立 profile 目录。")
            } catch (cancelled: CancellationException) {
                mutable.update { it.copy(phase = "安装已取消") }
                throw cancelled
            } catch (failure: Exception) {
                if (!currentCoroutineContext().isActive) mutable.update { it.copy(phase = "安装已取消", error = null) }
                else mutable.update { it.copy(error = failure.message ?: "NC 安装失败", phase = "安装未完成", qqReady = runtime.hasLinuxQq()) }
            } finally {
                staging?.let { safeDeleteStaging(it) }
                mutable.update { it.copy(busy = false) }
                downloader = null
            }
        }
    }

    fun cancelInstall() { downloader?.cancel(); installation?.cancel() }
    fun clearLogs() { mutable.update { it.copy(logs = "") } }
    private fun append(text: String) {
        val clean = LogRedactor.clean(text)
        mutable.update { it.copy(logs = (it.logs + clean).takeLast(200_000)) }
    }

    fun start(source: ProtocolSource) {
        check(mutable.value.installed && !mutable.value.busy && !mutable.value.running) { "请先完成安装或停止当前进程" }
        if (source.launchCommand.contains("/opt/QQ/qq")) check(runtime.hasLinuxQq()) { "尚未安装 Linux QQ，请先填写 Linux QQ 包地址和校验值" }
        stopRequested = false
        mutable.update { it.copy(running = true, error = null, phase = "正在启动 NC") }
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        scope.launch {
            try {
                val owned = runtime.openShell("cd /root/jiuli-nc/active\n${source.launchCommand}")
                process = owned
                if (stopRequested) owned.destroy()
                mutable.update { it.copy(phase = "NC 进程运行中，登录与在线状态请看日志和 WebUI") }
                owned.inputStream.bufferedReader().useLines { lines -> lines.forEach { append(it + "\n") } }
                val code = owned.waitFor()
                append("\n进程已退出（$code）\n")
            } catch (failure: Exception) { mutable.update { it.copy(error = failure.message ?: "启动失败") } }
            finally { process?.destroy(); process = null; mutable.update { it.copy(running = false, phase = "NC 已停止") } }
        }
    }
    fun stop() { stopRequested = true; process?.destroy() }
    fun configureOneBot(qq: String, httpPort: Int, wsPort: Int, token: String) {
        check(!mutable.value.running && !mutable.value.busy) { "停止 NC 后再修改接口配置" }
        require(qq.matches(Regex("[1-9][0-9]{4,19}")) && httpPort in 1024..65535 && wsPort in 1024..65535 && httpPort != wsPort)
        require(token.length in 1..4096 && token.none { it == '\r' || it == '\n' }) { "请设置接口访问令牌" }
        val http = JSONObject().put("name", "JiuLi HTTP").put("enable", true).put("host", "127.0.0.1").put("port", httpPort)
            .put("token", token).put("messagePostFormat", "array").put("enableCors", false)
        val ws = JSONObject().put("name", "JiuLi WS").put("enable", true).put("host", "127.0.0.1").put("port", wsPort)
            .put("token", token).put("messagePostFormat", "array").put("reportSelfMessage", true)
        val config = JSONObject().put("network", JSONObject().put("httpServers", org.json.JSONArray().put(http))
            .put("websocketServers", org.json.JSONArray().put(ws)).put("httpClients", org.json.JSONArray())
            .put("websocketClients", org.json.JSONArray()).put("httpSseServers", org.json.JSONArray()))
            .put("parseMultMsg", true).put("enableLocalFile2Url", true)
        val folder = File(directory, "profile/config").apply { mkdirs() }
        val destination = File(folder, "onebot11_$qq.json")
        if (destination.exists()) destination.copyTo(File(folder, "onebot11_$qq.json.bak"), overwrite = true)
        File(folder, "onebot11_$qq.json.tmp").apply { writeText(config.toString(2)); check(renameTo(destination)) }
        Os.chmod(destination.absolutePath, 384)
    }
    private fun safeDeleteStaging(path: File) {
        val expected = File(directory, "versions").canonicalFile.toPath()
        if (path.absoluteFile.toPath().normalize().parent != expected || !path.name.startsWith(".staging-")) return
        if (path.exists()) Files.walk(path.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }
    companion object {
        @Volatile private var instance: ProtocolRuntime? = null
        fun get(context: Context): ProtocolRuntime = instance ?: synchronized(this) {
            instance ?: ProtocolRuntime(context).also { instance = it }
        }
    }
}
