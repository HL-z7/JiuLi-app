package com.hlz7.jiuli.runtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.system.Os
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.TimeUnit

 data class RuntimeState(
    val phase: String = "尚未安装", val progress: Float = 0f, val installed: Boolean = false,
    val running: Boolean = false, val busy: Boolean = false, val logs: List<String> = emptyList(),
    val error: String? = null, val heapMb: Int = 512,
    val workspaceName: String? = null, val workspaceStatus: String = "未选择共享文件夹",
    val workspacePath: String? = null, val workspaceError: String? = null,
    val workspaceLastSyncAt: Long = 0, val installing: Boolean = false,
    val installStep: Int = 0, val startedAtElapsedMs: Long = 0, val distribution: LinuxDistribution? = null,
    val hasEnvironment: Boolean = false, val savedProject: Boolean = false, val removalPending: Boolean = false,
    val aptMirror: String = "", val maintenanceReport: String? = null, val starting: Boolean = false,
    val logStart: Long = 0,
    val switchingMirror: Boolean = false, val cancellingMirror: Boolean = false,
)

class RuntimeManager private constructor(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "jiuli-runtime").apply { mkdirs() }
    private val guest = File(root, "ubuntu")
    private val retiredGuest = File(root, "uninstall-pending")
    private val savedProject = File(root, "saved-framework")
    private val cache = File(root, "downloads").apply { mkdirs() }
    private val marker = File(root, "installed-v1")
    private val preferences = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
    private val workspace = WorkspaceMirror(app)
    private fun installedOnDisk() = marker.isFile && guest.isDirectory && !retiredGuest.exists()
    private val mutable = MutableStateFlow(RuntimeState(installed = installedOnDisk(),
        phase = if (retiredGuest.exists()) "卸载尚未完成" else if (installedOnDisk()) "已安装，未启动" else "尚未安装",
        progress = if (installedOnDisk()) 1f else 0f, installStep = if (installedOnDisk()) 6 else 0,
        heapMb = preferences.getInt("heapMb", 512).coerceIn(128, 2048),
        workspaceName = workspace.displayName(),
        workspacePath = workspace.location(),
        workspaceLastSyncAt = preferences.getLong("workspaceLastSyncAt", 0),
        workspaceStatus = if (workspace.displayName() == null) "未选择共享文件夹" else "已授权，停止后同步文件",
        distribution = existingDistribution(), hasEnvironment = guest.isDirectory || retiredGuest.exists(),
        removalPending = retiredGuest.exists(), savedProject = savedProject.isDirectory,
        aptMirror = preferences.getString("activeAptMirror", "").orEmpty()))
    val state: StateFlow<RuntimeState> = mutable
    private val logLock = Any()
    private val logLines = ArrayDeque<String>(600)
    private var logSequence = 0L
    private val logUpdates = Channel<Unit>(Channel.CONFLATED)
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            for (update in logUpdates) {
                delay(80)
                synchronized(logLock) {
                    val start = logSequence - logLines.size
                    val snapshot = logLines.toList()
                    mutable.update { it.copy(logs = snapshot, logStart = start) }
                }
            }
        }
    }
    private val operations = Mutex()
    private val externalFiles = mutableSetOf<List<String>>()

    private fun checkNoExternalEdit() = synchronized(externalFiles) {
        check(externalFiles.isEmpty()) { "请先关闭外部编辑器中正在写入的 JiuLi 文件" }
    }

    internal fun <T> openExternalFileForWrite(path: List<String>, open: (release: () -> Unit) -> T): T {
        check(operations.tryLock()) { "框架正在执行操作，请稍后再保存" }
        try {
            checkEditableFile(path)
            synchronized(externalFiles) { check(externalFiles.add(path)) { "此文件已被外部编辑器打开写入" } }
            val release: () -> Unit = { synchronized(externalFiles) { externalFiles.remove(path) } }
            return try { open(release) } catch (failure: Throwable) { release(); throw failure }
        } finally { operations.unlock() }
    }

    private fun checkEditableFile(path: List<String>) {
        check(!mutable.value.busy) { "环境正在维护或同步，请稍后再保存" }
        val name = path.lastOrNull().orEmpty().lowercase()
        val database = listOf(".db", ".sqlite", ".sqlite3", ".sq3", ".rdb", ".aof", "-wal", "-shm", "-journal")
        check(bot == null || database.none(name::endsWith)) { "数据库正在使用，请通过数据库工具修改，或停止框架后编辑文件" }
    }

    internal suspend fun <T> withEditableFile(path: List<String>, external: Boolean = false, block: suspend () -> T): T =
        operations.withLock {
            checkEditableFile(path)
            if (!external) synchronized(externalFiles) {
                check(path !in externalFiles) { "此文件正由外部编辑器保存" }
            }
            block()
        }

    internal fun reportFileEdit(message: String) { log(message) }
    private val http = OkHttpClient.Builder().followRedirects(true).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.MINUTES).build()
    @Volatile private var task: Process? = null
    @Volatile private var bot: Process? = null
    @Volatile private var installJob: Job? = null
    @Volatile private var downloadCall: okhttp3.Call? = null
    private val abi get() = Build.SUPPORTED_ABIS.firstOrNull { it in setOf("arm64-v8a", "x86_64") }
        ?: error("当前仅支持 ARM64 和 x86_64 设备")

    fun setHeap(mb: Int) {
        require(mb in 128..2048)
        preferences.edit().putInt("heapMb", mb).apply()
        mutable.update { it.copy(heapMb = mb) }
    }

    fun workspaceTreeUri(): Uri? = workspace.selectedTree()

    suspend fun setWorkspaceTree(uri: Uri?) = withContext(Dispatchers.IO) {
        operations.withLock {
            checkNoExternalEdit()
            check(bot == null && !mutable.value.busy && !InteractiveTerminal.get(app).state.value.running) { "请先停止框架与交互终端再更改共享文件夹" }
            mutable.update { it.copy(busy = true, workspaceError = null) }
            try {
                workspace.selectTree(uri)
                val name = workspace.displayName()
                preferences.edit().remove("workspaceLastSyncAt").apply()
                mutable.update { it.copy(workspaceName = name, workspacePath = workspace.location(), workspaceLastSyncAt = 0,
                    workspaceStatus = if (name == null) "未选择共享文件夹" else "已授权，可立即同步或在安装后自动同步") }
                log(if (name == null) "已移除共享工作区授权" else "已选择共享工作区：$name")
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun reportWorkspaceError(message: String) {
        mutable.update { it.copy(workspaceError = message, workspaceStatus = "文件夹授权失败") }
        log("共享工作区授权失败：$message")
    }

    suspend fun syncWorkspace() = withContext(Dispatchers.IO) {
        operations.lock()
        try {
            checkNoExternalEdit()
            check(bot == null && !InteractiveTerminal.get(app).state.value.running) { "请先停止机器人与交互终端再同步工作区" }
            check(workspace.selectedTree() != null) { "请先选择共享文件夹" }
            check(installedOnDisk()) { "请先安装运行环境" }
            mutable.update { it.copy(busy = true, workspaceError = null, workspaceStatus = "正在双向同步") }
            val directory = File(guest, "root/jiuli")
            exportPendingLocalFiles(directory)
            workspace.importInto(directory) { message -> mutable.update { it.copy(workspaceStatus = message) }; log(message) }
            workspace.exportFrom(directory) { message -> mutable.update { it.copy(workspaceStatus = message) }; log(message) }
            noteWorkspaceSynced()
            mutable.update { it.copy(workspaceStatus = "同步完成 · ${workspace.displayName()}") }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            mutable.update { it.copy(workspaceError = e.message ?: "共享文件夹同步失败", workspaceStatus = "同步失败") }
            log("共享工作区同步失败：${e.message}")
        } finally {
            mutable.update { it.copy(busy = false) }
            operations.unlock()
        }
    }

    private suspend fun importWorkspace() {
        if (workspace.selectedTree() == null) return
        val directory = File(guest, "root/jiuli")
        exportPendingLocalFiles(directory)
        workspace.importInto(directory) { message -> mutable.update { it.copy(workspaceStatus = message) }; log(message) }
        mutable.update { it.copy(workspaceStatus = "已导入共享文件 · ${workspace.displayName()}") }
    }

    private suspend fun exportPendingLocalFiles(directory: File) {
        val pending = preferences.getStringSet("pendingLocalFiles", emptySet()).orEmpty().toSet()
        if (pending.isEmpty() || workspace.selectedTree() == null) return
        workspace.exportSelected(directory, pending)
        check(preferences.edit().remove("pendingLocalFiles").commit()) { "待同步状态更新失败" }
    }

    private suspend fun exportWorkspace() {
        if (workspace.selectedTree() == null) return
        val directory = File(guest, "root/jiuli")
        workspace.exportFrom(directory) { message -> mutable.update { it.copy(workspaceStatus = message) }; log(message) }
        noteWorkspaceSynced()
        mutable.update { it.copy(workspaceStatus = "已导出共享文件 · ${workspace.displayName()}") }
    }

    private fun noteWorkspaceSynced() {
        val timestamp = System.currentTimeMillis()
        preferences.edit().putLong("workspaceLastSyncAt", timestamp).apply()
        mutable.update { it.copy(workspaceLastSyncAt = timestamp, workspaceError = null) }
    }

    suspend fun workspaceFolderUri(): Uri? = withContext(Dispatchers.IO) { workspace.workspaceUri() }
    suspend fun workspaceFiles(path: List<String>): List<WorkspaceFile> =
        withContext(Dispatchers.IO) { workspace.listFiles(path) }
    suspend fun workspacePreview(path: List<String>): String =
        withContext(Dispatchers.IO) { workspace.previewText(path) }

    private suspend fun exportWorkspaceSafely(prefix: String) {
        if (InteractiveTerminal.get(app).state.value.running) {
            mutable.update { it.copy(workspaceStatus = "交互终端仍在运行，将在终端退出后同步") }
            log("共享同步已延后：交互终端仍在运行。")
            return
        }
        try {
            exportWorkspace()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            mutable.update { it.copy(workspaceStatus = "导出失败", workspaceError = failure.message) }
            log("$prefix：${failure.message}")
        }
    }

    fun clearLogs() = synchronized(logLock) {
        logLines.clear()
        mutable.update { it.copy(logs = emptyList(), logStart = logSequence) }
    }

    suspend fun writeProcessInput(text: String) = withContext(Dispatchers.IO) {
        require(text.toByteArray().size <= 8192) { "单次输入不能超过 8 KiB" }
        val owned = bot?.takeIf { it.isAlive } ?: error("框架进程未运行")
        synchronized(owned.outputStream) {
            owned.outputStream.write((text + "\n").toByteArray())
            owned.outputStream.flush()
        }
    }

    internal fun frameworkDirectory(): File = File(guest, "root/jiuli")
    internal fun guestFile(relative: String): File = File(guest, relative)
    internal fun protocolDirectory(): File = WorkspaceMirror.safePrivateDirectory(app.filesDir, File(root, "protocols"))
    internal fun hasLinuxQq(): Boolean = File(guest, "opt/QQ/qq").isFile

    /** Acquire the real operation lock. A cancelled service may have left a stale UI busy flag. */
    internal suspend fun openTerminal(script: String, columns: Int, rows: Int): Process = operations.withLock {
        currentCoroutineContext().ensureActive()
        checkNoExternalEdit()
        check(installJob?.isActive != true && task?.isAlive != true) { "正在执行运行环境操作，请稍后重试" }
        mutable.update { it.copy(busy = false) }
        openShell(script, terminal = true, terminalColumns = columns, terminalRows = rows)
    }

    internal suspend fun <T> withStoppedFiles(block: suspend () -> T): T = operations.withLock {
        checkNoExternalEdit()
        val terminal = InteractiveTerminal.get(app).state.value
        check(bot == null && !mutable.value.busy && !terminal.running && !terminal.closing) { "请先停止框架与交互终端，并等待当前文件操作结束" }
        mutable.update { it.copy(busy = true) }
        try { block() } finally { mutable.update { it.copy(busy = false) } }
    }

    internal fun openIndependentShell(script: String, directory: File): Process {
        require(script.isNotBlank() && script.length <= 16_000)
        require(directory.canonicalFile.toPath().startsWith(app.filesDir.canonicalFile.toPath()) && directory.isDirectory) { "命令目录不在应用工作区" }
        verifyNative()
        return ProcessBuilder("${app.applicationInfo.nativeLibraryDir}/libprocess-runner.so", "/system/bin/sh", "-c", script)
            .directory(directory).redirectErrorStream(true).start()
    }

    internal fun openShell(script: String, terminal: Boolean = false, terminalColumns: Int = 100, terminalRows: Int = 28): Process {
        check(installedOnDisk()) { "请先安装运行环境" }
        verifyNative()
        val builder = guestProcess(script)
        if (terminal) {
            val command = builder.command().toList()
            require(terminalColumns in 1..1000 && terminalRows in 1..1000)
            builder.command(listOf(command.first(), "${app.applicationInfo.nativeLibraryDir}/libterminal-runner.so",
                terminalColumns.toString(), terminalRows.toString()) + command.drop(1))
        }
        return builder.start()
    }

    suspend fun prepareProtocolQq(packageFile: File?) = withContext(Dispatchers.IO) {
        operations.withLock {
            check(installedOnDisk() && bot == null && !mutable.value.busy) { "请先安装环境并停止框架，再部署 Linux QQ" }
            mutable.update { it.copy(busy = true, phase = "准备协议运行依赖", error = null) }
            try {
                runGuest("export DEBIAN_FRONTEND=noninteractive; apt-get update && apt-get install -y --no-install-recommends xvfb xauth libnss3 libgbm1 libgtk-3-0t64 libasound2t64 libxss1 libxtst6 libsecret-1-0 libnotify4", 1800)
                if (packageFile != null) {
                    val expectedRoot = File(app.cacheDir, "release-downloads").canonicalFile.toPath()
                    require(packageFile.canonicalFile.toPath().startsWith(expectedRoot) && packageFile.isFile) { "无效的 Linux QQ 附件" }
                    val payload = File(cache, "linux-qq.deb")
                    packageFile.copyTo(payload, overwrite = true)
                    runGuest("export DEBIAN_FRONTEND=noninteractive; apt-get install -y /host-downloads/linux-qq.deb", 1800)
                }
                check(hasLinuxQq()) { "尚未安装 Linux QQ，请在协议安装源中填写兼容的 Linux QQ DEB 地址与 SHA-256" }
                runGuest("""
                    target=/opt/QQ/resources/app/app_launcher/index.js
                    test -f "${'$'}target"
                    if [ ! -f "${'$'}target.jiuli-backup" ]; then cp "${'$'}target" "${'$'}target.jiuli-backup"; fi
                    printf '%s\n' "import('file:///root/jiuli-nc/active/napcat.mjs');" > "${'$'}target"
                """.trimIndent(), 30)
            } finally { mutable.update { it.copy(busy = false, phase = if (bot == null) "已安装，未启动" else "进程运行中") } }
        }
    }

    private fun log(line: String) {
        val redacted = LogRedactor.clean(line.take(8192))
        val clean = if (redacted.length > 2000) redacted.take(1975) + " …[本行过长，已截断]" else redacted
        synchronized(logLock) {
            if (logLines.size == 600) logLines.removeFirst()
            logLines.addLast(clean)
            logSequence++
        }
        logUpdates.trySend(Unit)
    }

    private fun stage(phase: String, progress: Float) {
        val step = Regex("^(\\d)/6").find(phase)?.groupValues?.get(1)?.toIntOrNull()
        mutable.update { it.copy(phase = phase, progress = progress, installStep = step ?: it.installStep) }; log(phase)
    }

    fun installOptions(): LinuxInstallOptions = LinuxInstallOptions(
        existingDistribution() ?: enumValues<LinuxDistribution>().firstOrNull { it.name == preferences.getString("distribution", "") }
            ?: LinuxDistribution.UBUNTU,
        enumValues<LinuxMirror>().firstOrNull { it.name == preferences.getString("mirror", "") } ?: LinuxMirror.OFFICIAL,
        preferences.getString("mirrorPackages", "").orEmpty(), preferences.getString("mirrorSecurity", "").orEmpty(),
        preferences.getString("mirrorImage", "").orEmpty(), preferences.getBoolean("mirrorFallback", true),
    )

    fun existingDistribution(): LinuxDistribution? = if (!guest.isDirectory) null else
        if (File(guest, ".jiuli-debian").isFile) LinuxDistribution.DEBIAN else LinuxDistribution.UBUNTU

    fun saveInstallOptions(options: LinuxInstallOptions) {
        options.validate()
        preferences.edit().putString("distribution", options.distribution.name).putString("mirror", options.mirror.name)
            .putString("mirrorPackages", options.customPackages).putString("mirrorSecurity", options.customSecurity)
            .putString("mirrorImage", options.customImage).putBoolean("mirrorFallback", options.fallback).apply()
    }

    suspend fun maintain(action: EnvironmentAction, options: LinuxInstallOptions?, packageSpecs: List<String>? = null) = withContext(Dispatchers.IO) {
        val switching = action == EnvironmentAction.SWITCH_MIRROR
        try {
            mutable.update { it.copy(error = null, maintenanceReport = null, phase = "正在${action.label}",
                switchingMirror = switching, cancellingMirror = false) }
            if (action == EnvironmentAction.UPDATE_FRAMEWORK) {
                check(installedOnDisk()) { "请先安装运行环境" }
                verifyMaintenanceIdle()
                log("开始更新 JiuLi 框架")
                val report = LocalManagement(app).changeVersion("framework", rollback = false)
                mutable.update { it.copy(maintenanceReport = report.takeLast(3000)) }
                report.lineSequence().take(30).forEach(::log)
            } else withStoppedFiles {
                verifyMaintenanceIdle()
                log("开始${action.label}")
                if (action == EnvironmentAction.UNINSTALL) {
                    uninstallEnvironment()
                } else {
                    check(installedOnDisk()) { "请先安装运行环境" }
                    verifyNative()
                    val current = installOptions()
                    when (action) {
                        EnvironmentAction.CHECK_PACKAGES -> checkPackages()
                        EnvironmentAction.INSTALL_BASE -> installMaintenancePackages(current, PackageSelection.decode(packageSpecs))
                        EnvironmentAction.INSTALL_MEDIA -> installLinuxDependencies(current, "ffmpeg")
                        EnvironmentAction.INSTALL_BROWSER -> installBrowser(current)
                        EnvironmentAction.SWITCH_MIRROR -> switchAptMirror(requireNotNull(options).copy(distribution = current.distribution))
                    }
                }
            }
            mutable.update { it.copy(progress = if (it.installed) 1f else it.progress, phase = when {
                action != EnvironmentAction.UNINSTALL -> "${action.label}完成"
                it.savedProject -> "环境已卸载，框架项目已保留"
                else -> "环境已卸载"
            }) }
            log(mutable.value.phase)
        } catch (cancelled: CancellationException) {
            if (switching) {
                mutable.update { it.copy(phase = "已取消换源，当前软件源保持生效", error = null) }
                log("已取消换源，保留当前软件源")
            }
            throw cancelled
        }
        catch (failure: Exception) {
            val error = failure.message ?: "操作失败，请查看日志"
            mutable.update { it.copy(error = error, progress = if (it.installed) 1f else it.progress, phase = "${action.label}未完成") }
            log("${action.label}失败：$error")
        } finally { if (switching) mutable.update { it.copy(switchingMirror = false, cancellingMirror = false) } }
    }
    internal fun markMirrorCancelling() = mutable.update {
        if (it.switchingMirror) it.copy(cancellingMirror = true, phase = "正在取消换源…") else it
    }

    private suspend fun installMaintenancePackages(options: LinuxInstallOptions, selected: List<PackageSelection>) {
        val apt = selected.flatMap { (item, version) ->
            item.apt.map { if (version.isEmpty()) it else "$it=$version" }
        }
        if (apt.isNotEmpty()) {
            val allowDowngrade = selected.any { it.packageId.apt.isNotEmpty() && it.version.isNotEmpty() }
            installLinuxDependencies(options, apt.joinToString(" ") { LocalManagement.quote(it) }, allowDowngrade)
        }
        // Keep npm last: the bundled npm can install pnpm even when npm itself is being replaced.
        for ((item, version) in selected.sortedBy { it.packageId == MaintenancePackage.NPM }) {
            val name = item.npm ?: continue
            val spec = LocalManagement.quote("$name@${version.ifBlank { "latest" }}")
            runGuest("npm install --global --prefix /usr/local --ignore-scripts --engine-strict " +
                "--fetch-retries=1 --fetch-timeout=30000 --registry=https://registry.npmjs.org $spec", 180)
        }
    }

    internal suspend fun maintenanceVersions(item: MaintenancePackage, refresh: Boolean = false): List<String> =
        withContext(Dispatchers.IO) {
            withStoppedFiles {
                check(installedOnDisk()) { "请先安装运行环境" }
                val npm = item.npm
                val output = mutableListOf<String>()
                if (npm == null) {
                    val name = item.apt.singleOrNull() ?: return@withStoppedFiles emptyList()
                    val cacheOptions = if (refresh) {
                        prepareApt(installOptions())
                        "-o Dir::Etc::sourcelist=/etc/apt/jiuli-install.list -o Dir::Etc::sourceparts=- "
                    } else ""
                    runGuest("apt-cache ${cacheOptions}madison $name", 20) { line ->
                        line.split('|').getOrNull(1)?.trim()?.takeIf(PackageSelection.aptVersion::matches)?.let(output::add)
                    }
                } else {
                    runGuest("set -o pipefail; npm view $npm versions --json --fetch-retries=0 --fetch-timeout=12000 " +
                        "--registry=https://registry.npmjs.org | node -e " +
                        LocalManagement.quote("let t='';process.stdin.on('data',c=>t+=c).on('end',()=>JSON.parse(t).filter(x=>/^\\d+\\.\\d+\\.\\d+$/.test(x)).slice(-35).reverse().forEach(x=>console.log(x)))"), 25) {
                        if (PackageSelection.npmVersion.matches(it)) output.add(it)
                    }
                }
                output.distinct().take(35)
            }
        }

    private fun verifyMaintenanceIdle() {
        check(!ProtocolRuntime.get(app).state.value.let { it.busy || it.running }) {
            "请先停止本机 NC / OneBot 服务与安装任务"
        }
    }

    /** Detach the OS before deleting it. A restart can resume cleanup without following guest symlinks. */
    private fun uninstallEnvironment() {
        check(guest.isDirectory || Files.exists(retiredGuest.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "当前没有运行环境" }
        if (guest.isDirectory) {
            check(!Files.isSymbolicLink(guest.toPath()) && !retiredGuest.exists()) { "运行目录状态异常" }
            val project = File(guest, "root/jiuli")
            check(!project.exists() || !savedProject.exists()) { "已保留一份项目备份，请先完成恢复" }
            check(guest.renameTo(retiredGuest)) { "无法移出 Linux 运行目录" }
        }
        mutable.update { it.copy(installed = false, distribution = null, removalPending = true, installStep = 0,
            progress = 0f, startedAtElapsedMs = 0, aptMirror = "") }
        Files.deleteIfExists(marker.toPath())
        preferences.edit().remove("activeAptMirror").apply()
        val retiredRoot = File(retiredGuest, "root")
        val project = File(retiredRoot, "jiuli")
        check(!Files.isSymbolicLink(retiredGuest.toPath()) &&
            !Files.isSymbolicLink(retiredRoot.toPath()) && !Files.isSymbolicLink(project.toPath())) { "项目目录含异常链接，已保留原目录" }
        if (project.exists()) {
            check(project.isDirectory && !Files.exists(savedProject.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                project.renameTo(savedProject)) { "无法保留框架项目，已暂停卸载" }
        }
        mutable.update { it.copy(savedProject = savedProject.isDirectory) }
        removeDisposableGuest(retiredGuest)
        mutable.update { it.copy(hasEnvironment = false, removalPending = false) }
    }

    private fun restoreSavedProject() {
        if (!savedProject.isDirectory) return
        val destination = frameworkDirectory()
        check(!Files.isSymbolicLink(savedProject.toPath()) &&
            !Files.isSymbolicLink(destination.parentFile!!.toPath()) &&
            !Files.exists(destination.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "当前运行目录已有框架文件，请检查后再恢复保留的项目" }
        File(guest, ".jiuli-project-restored").writeText("1\n")
        check(savedProject.renameTo(destination)) { "无法恢复保留的框架项目" }
        mutable.update { it.copy(savedProject = false) }
        log("已恢复保留的框架项目，将重新核对 Node 依赖")
    }

    suspend fun install() = withContext(Dispatchers.IO) {
        if (!operations.tryLock()) return@withContext
        installJob = currentCoroutineContext().job
        try {
            checkNoExternalEdit()
            check(bot == null) { "请先停止机器人" }
            check(!retiredGuest.exists()) { "请先在环境维护中完成卸载" }
            val terminal = InteractiveTerminal.get(app).state.value
            check(!terminal.running && !terminal.closing) { "请先结束交互终端" }
            verifyMaintenanceIdle()
            mutable.update { it.copy(busy = true, installing = true, error = null, workspaceError = null) }
            stage("1/6 校验原生运行工具", 0f)
            verifyNative()
            check(root.usableSpace >= 2L * 1024 * 1024 * 1024) { "安装至少需要 2 GB 可用空间，建议预留 4 GB" }
            val sources = JSONObject(app.assets.open("runtime/sources.lock.json").bufferedReader().use { it.readText() })
                .getJSONObject("architectures").getJSONObject(abi)
            val options = installOptions().also { it.validate() }
            val distro = options.distribution
            mutable.update { it.copy(distribution = distro) }
            if (!guest.isDirectory) {
                stage("2/6 下载 ${distro.label} 系统镜像", .05f)
                val asset = sources.getJSONObject(distro.name.lowercase())
                val officialUrl = asset.getString("url")
                val imageMirror = options.mirror.takeIf { distro == LinuxDistribution.UBUNTU && it == LinuxMirror.USTC }
                val firstImage = options.customImage.takeIf(String::isNotBlank)?.let { checkedMirrorUrl(it) }
                    ?: imageMirror?.let { ubuntuImageMirror(officialUrl, it) } ?: officialUrl
                val imageUrls = buildList {
                    add(firstImage)
                    if (options.fallback) {
                        add(officialUrl)
                        if (distro == LinuxDistribution.UBUNTU) add(ubuntuImageMirror(officialUrl, LinuxMirror.USTC))
                        else add(AppUpdates.DEFAULT_PROXY + officialUrl)
                    }
                }
                val archive = download(asset, distro.archive, .05f, .25f, imageUrls.distinct())
                stage("3/6 解包系统镜像", .30f)
                val staging = File(root, "ubuntu.staging")
                removeDisposableGuest(staging)
                val progress: (Int) -> Unit = { count ->
                    currentCoroutineContextCheck()
                    if (count % 500 == 0) log("已解包 $count 个条目")
                }
                if (distro == LinuxDistribution.DEBIAN) {
                    SafeTar.extractDebian(archive, staging, abi, progress)
                    File(staging, ".jiuli-debian").writeText("trixie\n")
                } else SafeTar.extractGzip(archive, staging, progress)
                check(staging.renameTo(guest)) { "无法完成系统目录原子切换" }
                mutable.update { it.copy(hasEnvironment = true) }
            }
            File(guest, "root").mkdirs()
            File(guest, "tmp").mkdirs()
            prepareGuestNetwork()
            File(guest, "usr/sbin/policy-rc.d").apply { writeText("#!/bin/sh\nexit 101\n"); setExecutable(true, false) }
            stage("4/6 安装 Linux 依赖", .40f)
            installLinuxDependencies(options)
            stage("5/6 下载并部署 Node.js", .60f)
            download(sources.getJSONObject("node"), "node.tar.gz", .60f, .15f)
            runGuest("tar -xzf /host-downloads/node.tar.gz --strip-components=1 -C /usr/local && node --version && npm install -g pnpm@10.11.0", 900)
            stage("6/6 安装 JiuLi 框架与依赖", .80f)
            restoreSavedProject()
            runGuest("""
                if [ ! -f /root/jiuli/package.json ]; then
                  mkdir -p /root/jiuli
                  cd /root/jiuli
                  if [ ! -d .git ]; then git init; fi
                  if ! git remote get-url origin >/dev/null 2>&1; then
                    git remote add origin https://github.com/HL-z7/JiuLi.git
                  fi
                  attempt=1
                  until git -c http.version=HTTP/1.1 fetch --depth 1 origin refs/heads/release; do
                    if [ ${'$'}attempt -ge 3 ]; then exit 1; fi
                    echo "GitHub 连接中断，${'$'}attempt/3 次失败，稍后重试"
                    sleep ${'$'}((attempt * 2))
                    attempt=${'$'}((attempt + 1))
                  done
                  git checkout --detach FETCH_HEAD
                fi
                cd /root/jiuli
                test -f package.json
                if [ -f /.jiuli-project-restored ]; then
                  PUPPETEER_SKIP_DOWNLOAD=1 pnpm install --force --no-frozen-lockfile
                  rm -f /.jiuli-project-restored
                else
                  PUPPETEER_SKIP_DOWNLOAD=1 pnpm install --no-frozen-lockfile
                fi
                node --version
                pnpm --version
            """.trimIndent(), 2400)
            currentCoroutineContext().ensureActive()
            importWorkspace()
            File(root, "installed-v1.tmp").apply { writeText("1\n"); check(renameTo(marker)) }
            mutable.update { it.copy(installed = true, progress = 1f, phase = "安装完成", error = null) }
            exportWorkspaceSafely("运行环境已安装，但共享文件夹导出失败")
            log("已安装。请在协议端完成账号登录，再到消息页添加连接。")
        } catch (e: CancellationException) {
            mutable.update { it.copy(busy = false, phase = "安装已取消", error = "可重新点击安装继续，已有框架数据不会被删除") }
            log("安装已取消"); throw e
        } catch (e: Exception) {
            mutable.update { it.copy(phase = "安装失败", error = e.message ?: "未知错误") }; log("安装失败：${e.message}")
        } finally {
            task?.let { terminate(it) }; task = null; installJob = null; downloadCall = null
            mutable.update { it.copy(busy = false, installing = false) }; operations.unlock()
        }
    }

    private fun currentCoroutineContextCheck() {
        if (installJob?.isActive == false) throw CancellationException("操作已取消")
    }

    fun cancelInstall() {
        installJob?.cancel(); downloadCall?.cancel(); task?.destroy()
    }

    suspend fun start(importShared: Boolean = true) = withContext(Dispatchers.IO) {
        val owned = operations.withLock {
            if (bot != null) return@withContext
            try {
                checkNoExternalEdit()
                check(installedOnDisk()) { "请先安装运行环境" }; verifyNative()
                if (importShared) {
                    check(!InteractiveTerminal.get(app).state.value.running) { "启动前请先结束交互终端，以便安全导入共享文件" }
                    mutable.update { it.copy(busy = true, starting = true, error = null, phase = "正在导入共享工作区") }
                    importWorkspace()
                }
                currentCoroutineContext().ensureActive()
                mutable.update { it.copy(busy = true, starting = true, error = null, phase = "正在启动机器人") }
                val heap = mutable.value.heapMb
                LocalFrameworkBridge.prepare(app)
                val process = guestProcess("""
                    redis-server --bind 127.0.0.1 --port 6379 --save '' --appendonly no &
                    redis_pid=${'$'}!
                    trap 'kill ${'$'}redis_pid 2>/dev/null || true' EXIT
                    cd /root/jiuli
                    ${frameworkEnvironment(heap)}
                    export JIULI_APP_BRIDGE=/host-app-bridge
                    export NODE_OPTIONS="${'$'}NODE_OPTIONS --import=/host-app-bridge/app-bridge.mjs"
                    node . start
                """.trimIndent()).start()
                bot = process
                mutable.update { it.copy(running = true, busy = false, starting = false, phase = "进程运行中",
                    startedAtElapsedMs = android.os.SystemClock.elapsedRealtime()) }
                log("JiuLi 进程已启动，账号是否在线以协议连接和日志为准。")
                process
            } catch (cancelled: CancellationException) {
                mutable.update { it.copy(busy = false, starting = false, running = bot != null,
                    phase = if (bot != null) "进程运行中" else "启动已取消") }
                throw cancelled
            } catch (e: Exception) {
                mutable.update { it.copy(busy = false, starting = false, running = false, phase = "启动失败", error = e.message) }
                log("启动失败：${e.message}")
                return@withContext
            }
        }
        try {
            try {
                owned.inputStream.reader().use { it.forEachBoundedLine(4096, ::log) }
            } catch (failure: java.io.IOException) {
                // Process.destroy() closes stdout on Android. Stopping from another coroutine is
                // an expected EOF, not an uncaught exception that should kill the entire app.
                if (bot === owned && owned.isAlive) throw failure
            }
            val exit = owned.waitFor()
            operations.withLock {
                if (bot === owned) {
                    bot = null
                    mutable.update { it.copy(running = false, startedAtElapsedMs = 0, busy = true, phase = "正在保存共享工作区") }
                    log("进程退出，退出码 $exit")
                    try { exportWorkspaceSafely("JiuLi 进程退出后的共享工作区导出失败") }
                    finally { mutable.update { it.copy(busy = false, phase = "进程已退出（$exit）") } }
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                operations.withLock {
                    if (bot === owned) {
                        bot = null; terminate(owned)
                        mutable.update { it.copy(running = false, busy = false, startedAtElapsedMs = 0, phase = "启动任务已结束") }
                    }
                }
            }
            throw cancelled
        } catch (failure: Exception) {
            operations.withLock {
                if (bot === owned) {
                    bot = null; terminate(owned)
                    mutable.update { it.copy(running = false, startedAtElapsedMs = 0, busy = true,
                        phase = "进程已停止", error = "框架输出读取失败：${failure.message}") }
                    log("框架输出读取失败：${failure.message}")
                    try { exportWorkspaceSafely("输出中断后的共享工作区导出失败") }
                    finally { mutable.update { it.copy(busy = false) } }
                }
            }
        } finally { terminate(owned) }
    }

    suspend fun stop(force: Boolean = false) = withContext(Dispatchers.IO) {
        operations.withLock {
            val owned = bot ?: return@withLock
            try {
                mutable.update { it.copy(busy = true, phase = if (force) "正在强制停止" else "正在停止") }
                bot = null
                terminate(owned)
                log(if (force) "已强制结束 JiuLi 进程树，跳过导出共享文件" else "已停止 JiuLi 及其子进程")
                if (!force) {
                    mutable.update { it.copy(running = false, startedAtElapsedMs = 0, phase = "正在保存共享工作区") }
                    exportWorkspaceSafely("机器人已停止，但共享工作区导出失败")
                }
            } finally { mutable.update { it.copy(running = false, startedAtElapsedMs = 0,
                phase = if (force) "已强制停止" else "已停止", busy = false) } }
        }
    }

    suspend fun command(command: String) = withContext(Dispatchers.IO) {
        if (!operations.tryLock()) return@withContext
        try {
            checkNoExternalEdit()
            check(installedOnDisk()) { "请先安装运行环境" }
            check(command.isNotBlank() && command.length <= 4096) { "命令不能为空或超过 4096 字符" }
            mutable.update { it.copy(busy = true, error = null) }
            log("执行用户终端命令")
            runGuest("cd /root/jiuli\n$command", 180)
            exportWorkspace()
        } catch (cancelled: CancellationException) {
            mutable.update { it.copy(phase = "命令已取消", busy = false) }
            throw cancelled
        } catch (e: Exception) {
            mutable.update { it.copy(error = e.message) }; log("命令执行失败：${e.message}")
        } finally { task = null; mutable.update { it.copy(busy = false) }; operations.unlock() }
    }

    private fun ubuntuImageMirror(official: String, mirror: LinuxMirror) =
        official.replace("cdimage.ubuntu.com/ubuntu-base", "${mirror.host}/ubuntu-cdimage/ubuntu-base")

    private suspend fun download(asset: JSONObject, name: String, start: Float, span: Float,
                                 urls: List<String> = listOf(asset.getString("url"))): File {
        val expected = asset.getString("sha256")
        val destination = File(cache, name)
        if (destination.isFile && sha256(destination) == expected) { log("复用已校验缓存：$name"); return destination }
        val partial = File(cache, "$name.part")
        var lastFailure: Exception? = null
        for ((index, url) in urls.withIndex()) {
            currentCoroutineContext().ensureActive()
            val request = Request.Builder().url(checkedMirrorUrl(url)).build()
            log("下载 $name · ${index + 1}/${urls.size} · ${request.url.host}")
            mutable.update { it.copy(progress = start) }
            val call = http.newCall(request); downloadCall = call
            try {
                call.execute().use { response ->
                    check(response.isSuccessful) { "下载失败：HTTP ${response.code}" }
                    val body = response.body ?: error("下载内容为空")
                    val length = body.contentLength()
                    var done = 0L
                    body.byteStream().use { input ->
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val size = input.read(buffer)
                                if (size < 0) break
                                done += size
                                check(done <= 512L * 1024 * 1024) { "下载文件超出限制" }
                                output.write(buffer, 0, size)
                                if (length > 0) mutable.update {
                                    it.copy(progress = start + span * (done.toFloat() / length).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                check(sha256(partial) == expected) { "SHA-256 校验失败" }
                Files.move(partial.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                log("SHA-256 校验通过：$name")
                return destination
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                lastFailure = failure
                log("下载源失败：${request.url.host} · ${if (failure is java.io.IOException) failure.javaClass.simpleName else failure.message}")
            } finally {
                downloadCall = null
                partial.delete()
            }
        }
        error("$name 的下载源均失败（${lastFailure?.javaClass?.simpleName ?: "没有可用源"}），请查看安装日志")
    }

    private fun verifyNative() {
        val manifest = JSONObject(app.assets.open("runtime/native.json").bufferedReader().use { it.readText() }).getJSONObject(abi)
        manifest.keys().forEach { name ->
            val file = File(app.applicationInfo.nativeLibraryDir, name)
            check(file.isFile && sha256(file) == manifest.getString(name)) { "原生工具校验失败：$name，请重新安装完整 APK" }
        }
    }

    private fun prepareGuestNetwork() {
        val connectivity = app.getSystemService(android.net.ConnectivityManager::class.java)
        val dns = connectivity.activeNetwork?.let(connectivity::getLinkProperties)?.dnsServers.orEmpty()
            .mapNotNull { it.hostAddress?.substringBefore('%') }.distinct()
        check(dns.isNotEmpty()) { "设备未连接可用网络" }
        val resolv = File(guest, "etc/resolv.conf")
        if (Files.isSymbolicLink(resolv.toPath())) Files.delete(resolv.toPath())
        resolv.writeText(dns.joinToString(separator = "", postfix = "") { "nameserver $it\n" })
        val systemRoots = java.security.KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val bundle = File(guest, "etc/ssl/certs/ca-certificates.crt")
        bundle.parentFile?.mkdirs()
        bundle.bufferedWriter().use { writer ->
            val aliases = systemRoots.aliases()
            while (aliases.hasMoreElements()) {
                val cert = systemRoots.getCertificate(aliases.nextElement()) ?: continue
                val pem = android.util.Base64.encodeToString(cert.encoded, android.util.Base64.NO_WRAP)
                writer.append("-----BEGIN CERTIFICATE-----\n")
                pem.chunked(64).forEach { writer.append(it).append("\n") }
                writer.append("-----END CERTIFICATE-----\n")
            }
        }
        File(guest, "etc/apt/apt.conf.d/99jiuli").writeText(
            "APT::Update::Error-Mode \"any\";\nAcquire::Retries \"1\";\n" +
                "Acquire::https::Timeout \"20\";\nAcquire::http::Timeout \"20\";\nAcquire::Languages \"none\";\n")
    }

    private suspend fun installLinuxDependencies(options: LinuxInstallOptions, packages: String = BASE_LINUX_PACKAGES,
                                                 allowDowngrade: Boolean = false) {
        val arguments = if (allowDowngrade) "--allow-downgrades $packages" else packages
        val selected = prepareApt(options, arguments)
        runGuest("export DEBIAN_FRONTEND=noninteractive; $managedApt install -y --no-download --no-remove --no-install-recommends $arguments", 1200)
        activateAptSources(selected)
    }

    private val managedApt get() = "apt-get -o Dir::Etc::sourcelist=/etc/apt/jiuli-install.list -o Dir::Etc::sourceparts=-"

    private suspend fun prepareApt(options: LinuxInstallOptions, packages: String = ""): LinuxMirror {
        options.validate()
        val sources = File(guest, "etc/apt/jiuli-install.list")
        val apt = managedApt
        val mirrors = options.mirrors()
        for ((index, mirror) in mirrors.withIndex()) {
            writeAptFile(sources, options.packageSources(mirror, abi))
            log("APT 软件源 · ${index + 1}/${mirrors.size} · ${mirror.label}")
            try {
                val download = if (packages.isBlank()) "" else " && $apt install -y -d --no-remove --no-install-recommends $packages"
                runGuest("$apt -o APT::Get::List-Cleanup=false update$download", if (packages.isBlank()) 240 else 900)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                log("APT 索引或软件包下载失败：${mirror.label} · ${failure.message}")
                if (index == mirrors.lastIndex) throw failure
                continue
            }
            return mirror
        }
        error("没有可用的 APT 源")
    }

    private suspend fun switchAptMirror(options: LinuxInstallOptions) = coroutineScope {
        options.validate()
        val mirrors = options.mirrors()
        val source = File(guest, "etc/apt/jiuli-switch.list")
        for ((index, mirror) in mirrors.withIndex()) {
            ensureActive()
            val phase = "验证 APT 源 ${index + 1}/${mirrors.size} · ${mirror.label}"
            mutable.update { it.copy(phase = phase) }
            log(phase)
            val sources = options.packageSources(mirror, abi)
            writeAptFile(source, sources)
            val heartbeat = launch {
                val start = android.os.SystemClock.elapsedRealtime()
                while (isActive) {
                    delay(4_000)
                    log("${mirror.label} · 等待签名索引 ${(android.os.SystemClock.elapsedRealtime() - start) / 1000} 秒，可取消")
                }
            }
            try {
                // Verify the signed Release metadata against the configured distro keyring.
                // Package indexes are refreshed by the next install or dependency refresh.
                runGuest("""
                    lists=$(mktemp -d /var/lib/apt/jiuli-switch.XXXXXX)
                    trap 'rm -rf -- "${'$'}lists"' EXIT
                    chmod 755 "${'$'}lists"
                    apt-get -o Dir::Etc::sourcelist=/etc/apt/jiuli-switch.list -o Dir::Etc::sourceparts=- \
                      -o Dir::State::lists="${'$'}lists" -o APT::Get::List-Cleanup=false -o APT::Update::Error-Mode=any \
                      -o Acquire::Retries=0 -o Acquire::https::Timeout=8 -o Acquire::http::Timeout=8 \
                      -o Acquire::Languages=none -o Acquire::IndexTargets::deb::Packages::DefaultEnabled=false \
                      -o Acquire::IndexTargets::deb::DEP-11::DefaultEnabled=false \
                      -o Acquire::IndexTargets::deb::CNF::DefaultEnabled=false update
                """.trimIndent(), 28)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                log("${mirror.label} 未通过验证：${failure.message}")
                if (index == mirrors.lastIndex) throw failure
                continue
            } finally { heartbeat.cancelAndJoin() }
            ensureActive()
            writeAptFile(File(guest, "etc/apt/jiuli-install.list"), sources)
            activateAptSources(mirror)
            saveInstallOptions(options.copy(mirror = mirror))
            mutable.update { it.copy(maintenanceReport = "已验证签名，当前软件源为 ${mirror.label}。安装依赖时刷新完整的软件包索引。") }
            return@coroutineScope
        }
        error("没有可用的 APT 源")
    }

    private fun activateAptSources(selected: LinuxMirror) {
        val sourceDir = File(guest, "etc/apt/sources.list.d")
        check(sourceDir.canonicalFile.toPath().startsWith(guest.canonicalFile.toPath()))
        for (name in listOf("ubuntu.sources", "debian.sources")) {
            val vendor = File(sourceDir, name)
            val backup = File(sourceDir, "$name.jiuli-original")
            if (vendor.isFile && !backup.exists()) check(vendor.renameTo(backup)) { "无法备份默认 APT 源" }
        }
        val list = File(guest, "etc/apt/sources.list")
        val backup = File(guest, "etc/apt/sources.list.jiuli-original")
        check(!Files.isSymbolicLink(backup.toPath()))
        if (list.isFile && !backup.exists()) list.copyTo(backup)
        writeAptFile(list, File(guest, "etc/apt/jiuli-install.list").readText())
        preferences.edit().putString("activeAptMirror", selected.label).apply()
        mutable.update { it.copy(aptMirror = selected.label) }
        log("已启用 APT 源：${selected.label}")
    }

    private fun writeAptFile(file: File, text: String) {
        require(file.parentFile!!.canonicalFile.toPath().startsWith(guest.canonicalFile.toPath()) &&
            !Files.isSymbolicLink(file.toPath())) { "APT 配置路径异常" }
        val atomic = android.util.AtomicFile(file)
        val stream = atomic.startWrite()
        try { stream.write(text.toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
        catch (failure: Exception) { atomic.failWrite(stream); throw failure }
    }

    private suspend fun installBrowser(options: LinuxInstallOptions) {
        val browserPath = if (options.distribution == LinuxDistribution.DEBIAN) {
            installLinuxDependencies(options, "chromium fonts-noto-cjk")
            "/usr/bin/chromium"
        } else {
            val source = JSONObject(app.assets.open("runtime/sources.lock.json").bufferedReader().use { it.readText() })
                .getJSONObject("architectures").getJSONObject(abi).getJSONObject("browser")
            val version = source.getString("version")
            val directory = source.getString("directory")
            require(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+")) &&
                directory in setOf("chrome-headless-shell-linux64", "chrome-headless-shell-linux-arm64"))
            val name = "$directory-$version.zip"
            mutable.update { it.copy(phase = "下载框架浏览器") }
            download(source, name, 0f, .55f)
            mutable.update { it.copy(phase = "安装浏览器依赖", progress = .55f) }
            installLinuxDependencies(options, UBUNTU_BROWSER_PACKAGES)
            mutable.update { it.copy(phase = "解包框架浏览器", progress = .8f) }
            // Extract the SHA-256-verified upstream archive into a private staging directory first.
            runGuest("""
                mkdir -p /opt/jiuli-browser
                target=/opt/jiuli-browser/$version
                if [ ! -x "${'$'}target/chrome-headless-shell" ]; then
                    staging=${'$'}(mktemp -d /opt/jiuli-browser/.extract.XXXXXX)
                    trap 'rm -rf -- "${'$'}staging"' EXIT
                    unzip -q /host-downloads/$name -d "${'$'}staging"
                    chmod +x "${'$'}staging/$directory/chrome-headless-shell"
                    test ! -e "${'$'}target"
                    mv -T "${'$'}staging/$directory" "${'$'}target"
                fi
            """.trimIndent(), 180)
            "/opt/jiuli-browser/$version/chrome-headless-shell"
        }
        // Keep the browser path stable across distributions and supply PRoot's launch flags.
        runGuest("""
            test -x '$browserPath'
            timeout 25s '$browserPath' --no-sandbox --disable-dev-shm-usage --version
            launcher=${'$'}(mktemp /usr/local/bin/.jiuli-browser.XXXXXX)
            trap 'rm -f -- "${'$'}launcher"' EXIT
            printf '%s\n' '#!/bin/sh' 'exec "$browserPath" --no-sandbox --disable-dev-shm-usage "${'$'}@"' > "${'$'}launcher"
            chmod 755 "${'$'}launcher"
            mv -fT "${'$'}launcher" /usr/local/bin/jiuli-browser
        """.trimIndent(), 45)
        mutable.update { it.copy(maintenanceReport = "浏览器已安装并通过版本检查。JiuLi 下次启动时自动使用。\n$browserPath") }
    }

    private suspend fun checkPackages() {
        val packages = if (existingDistribution() == LinuxDistribution.DEBIAN) "$BASE_LINUX_PACKAGES ffmpeg chromium"
            else "$BASE_LINUX_PACKAGES ffmpeg"
        val buffer = mutableListOf<String>()
        runGuest("""
            apt-get update
            echo JIULI_DEPENDENCY_REPORT
            node --version
            pnpm --version
            if [ -x /usr/local/bin/jiuli-browser ]; then /usr/local/bin/jiuli-browser --version || true; fi
            apt-cache policy $packages | awk '/^[^ ]/{print} /^  (Installed|Candidate):/{print}'
        """.trimIndent(), 240) { line ->
            if (line == "JIULI_DEPENDENCY_REPORT" || buffer.isNotEmpty()) buffer += line
        }
        mutable.update { it.copy(maintenanceReport = "Node.js / pnpm 与软件包版本\n" + buffer.drop(1).joinToString("\n")
            .replace("Installed:", "已安装：").replace("Candidate:", "候选版本：").replace("(none)", "无")) }
    }

    private fun guestProcess(script: String): ProcessBuilder {
        val native = app.applicationInfo.nativeLibraryDir
        val temporary = File(root, "tmp").apply { mkdirs() }
        val args = listOf("$native/libprocess-runner.so", "$native/libproot.so", "--kill-on-exit", "--link2symlink", "-0",
            "-r", guest.absolutePath, "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${cache.absolutePath}:/host-downloads",
            "-b", "${File(root, "shm").apply { mkdirs() }.absolutePath}:/dev/shm",
            "-b", "${protocolDirectory().absolutePath}:/root/jiuli-nc", "-w", "/root",
            "-b", "${LocalFrameworkBridge.directory(app).absolutePath}:/host-app-bridge",
            "/usr/bin/env", "-i", "HOME=/root", "USER=root", "LANG=C.UTF-8", "TERM=xterm-256color",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "JIULI_NO_AUTO_INSTALL=1", "PUPPETEER_SKIP_DOWNLOAD=1",
            "TZ=${java.util.TimeZone.getDefault().id}",
            "/bin/bash", "-e", "-c", script)
        return ProcessBuilder(args).redirectErrorStream(true).directory(root).apply {
            environment().apply {
                remove("LD_PRELOAD"); put("LD_LIBRARY_PATH", native); put("PROOT_LOADER", "$native/libproot-loader.so")
                if (File(native, "libproot-loader32.so").exists()) put("PROOT_LOADER_32", "$native/libproot-loader32.so")
                put("PROOT_TMP_DIR", temporary.absolutePath)
            }
        }
    }

    private suspend fun runGuest(script: String, timeoutSeconds: Int, onLine: (String) -> Unit = {}) = coroutineScope {
        currentCoroutineContext().ensureActive()
        val process = guestProcess(script).start(); task = process
        process.outputStream.close()
        val owner = currentCoroutineContext().job
        // A cancellation child destroys the process even while its stdout reader is blocked.
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { if (process.isAlive) process.destroy() }
        }
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val timer = Timer(true)
        timer.schedule(object : TimerTask() { override fun run() { timedOut.set(true); terminate(process) } }, timeoutSeconds * 1000L)
        try {
            try {
                process.inputStream.reader().use { reader ->
                    reader.forEachBoundedLine { line -> owner.ensureActive(); log(line); onLine(line) }
                }
            } catch (failure: java.io.IOException) {
                owner.ensureActive()
                if (!timedOut.get()) throw failure
            }
            val exit = process.waitFor()
            check(!timedOut.get()) { "执行超时，可重试当前安装步骤" }
            currentCoroutineContextCheck()
            owner.ensureActive()
            check(exit == 0) { "命令退出码 $exit，请查看终端日志" }
        } finally { cancellation.cancel(); timer.cancel(); terminate(process); task = null }
    }

    private fun terminate(process: Process) {
        if (process.isAlive) { process.destroy(); if (!process.waitFor(8, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(2, TimeUnit.SECONDS) } }
    }

    private fun removeDisposableGuest(directory: File) {
        check(directory.absoluteFile in setOf(File(root, "ubuntu.staging").absoluteFile, retiredGuest.absoluteFile))
        if (!Files.exists(directory.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        check(!Files.isSymbolicLink(directory.toPath()))
        Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, error: java.io.IOException?): FileVisitResult { if (error != null) throw error; Files.delete(dir); return FileVisitResult.CONTINUE }
        })
    }

    companion object {
        @Volatile private var instance: RuntimeManager? = null
        fun get(context: Context): RuntimeManager = instance ?: synchronized(this) { instance ?: RuntimeManager(context).also { instance = it } }
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val bytes = ByteArray(65536); while (true) { val n = input.read(bytes); if (n < 0) break; digest.update(bytes, 0, n) } }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** The framework stdin adapter intentionally opts out of pipes unless FORCE_TTY is set. */
internal fun frameworkEnvironment(heap: Int): String {
    require(heap in 128..2048)
    return """
        export NODE_OPTIONS=--max-old-space-size=$heap FORCE_TTY=1
        if [ -x /usr/local/bin/jiuli-browser ]; then
            export PUPPETEER_EXECUTABLE_PATH=/usr/local/bin/jiuli-browser
        elif [ -x /usr/bin/chromium ]; then
            export PUPPETEER_EXECUTABLE_PATH=/usr/bin/chromium
        fi
    """.trimIndent()
}
