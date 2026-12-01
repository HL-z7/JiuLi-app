package com.hlz7.jiuli.runtime

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import java.io.File
import java.security.MessageDigest

data class AppUpdateState(
    val busy: Boolean = false, val phase: String = "", val progress: Float = 0f,
    val releases: List<SourceRelease> = emptyList(), val error: String? = null, val apk: File? = null,
    val unread: Boolean = false, val availableTag: String? = null,
    val autoInstall: Boolean = false, val pendingInstaller: Boolean = false, val apkTag: String? = null,
    val apkInstallable: Boolean = false,
)

internal object UpdateVersion {
    fun parse(tag: String): List<Int>? {
        val match = Regex("[vV]?(\\d+)\\.(\\d+)\\.(\\d+)").matchEntire(tag.trim()) ?: return null
        return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
    }
    fun compare(a: String, b: String): Int? {
        val left = parse(a) ?: return null
        val right = parse(b) ?: return null
        for (i in left.indices) if (left[i] != right[i]) return left[i].compareTo(right[i])
        return 0
    }
}

class AppUpdates internal constructor(context: Context,
    private val releaseLookup: (suspend (ProtocolSource) -> List<SourceRelease>)? = null,
    noticeStore: String = "update-notices", behaviorStore: String = "update-behavior") {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val behavior = app.getSharedPreferences(behaviorStore, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(AppUpdateState(autoInstall = behavior.getBoolean("autoInstall", false)))
    val state: StateFlow<AppUpdateState> = mutable
    private var job: Job? = null
    private var downloads: GitHubSources? = null
    private val notices = app.getSharedPreferences(noticeStore, Context.MODE_PRIVATE)
    private val currentVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    private val noticeLock = Any()
    private var viewing = false
    private var noticeKey: String? = null
    private var lastAutomaticCheck: Long? = null
    fun setAutoInstall(enabled: Boolean) {
        behavior.edit().putBoolean("autoInstall", enabled).apply()
        mutable.update { it.copy(autoInstall = enabled, pendingInstaller = enabled && it.pendingInstaller) }
    }
    fun claimInstaller(): File? {
        val old = mutable.getAndUpdate { if (it.busy) it else it.copy(pendingInstaller = false) }
        return old.apk?.takeIf { old.autoInstall && old.pendingInstaller && !old.busy && it.isFile }
    }
    fun checkOnForeground() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (mutable.value.busy || mutable.value.pendingInstaller || lastAutomaticCheck?.let { now - it < 15 * 60_000 } == true) return
        lastAutomaticCheck = now
        check()
    }
    fun onUpdatePage(visible: Boolean) = synchronized(noticeLock) {
        viewing = visible
        val key = noticeKey
        val tag = mutable.value.availableTag
        if (key != null && tag != null) {
            notices.edit().putString(key, tag).apply()
            mutable.update { it.copy(unread = false) }
        }
    }
    fun reset() { mutable.update { if (it.busy) it else AppUpdateState(autoInstall = it.autoInstall) } }
    internal fun forgetMissingApk() = mutable.update { state ->
        if (state.apk?.isFile == false) state.copy(apk = null, apkTag = null, pendingInstaller = false, phase = "已清理下载的更新包") else state
    }
    fun check() {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, phase = "正在检查 App Release", error = null) }
        job = scope.launch {
            try {
                val source = preferences(app).load()
                val client = GitHubSources(app).also { downloads = it }
                val releases = releaseLookup?.invoke(source) ?: client.releases(source, includePrereleases = false)
                val latest = releases.filter { release -> release.assets.any { it.name.endsWith(".apk", true) } &&
                    (UpdateVersion.compare(release.tag, currentVersion) ?: 0) > 0 }
                    .maxWithOrNull { a, b -> UpdateVersion.compare(a.tag, b.tag) ?: 0 }
                synchronized(noticeLock) {
                    val key = "seen.${source.repository.lowercase()}"
                    noticeKey = key
                    if (viewing && latest != null) notices.edit().putString(key, latest.tag).apply()
                    val unread = latest != null && (UpdateVersion.compare(latest.tag, notices.getString(key, "").orEmpty()) ?: 1) > 0
                    mutable.update { it.copy(releases = releases, availableTag = latest?.tag, unread = unread,
                        phase = when { latest != null -> "有新版本 ${latest.tag}"; releases.isEmpty() -> "仓库暂无已发布的 Release"; else -> "已是最新版本" }) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutable.update { it.copy(phase = "检查未完成", error = failure.message ?: "检查更新失败") } }
            finally { downloads = null; mutable.update { it.copy(busy = false) } }
        }
    }
    fun download(release: SourceRelease, asset: ReleaseAsset, checksum: String) {
        check(!mutable.value.busy)
        mutable.update { it.copy(busy = true, phase = "正在下载更新", error = null, apk = null, apkTag = null, progress = 0f, pendingInstaller = false) }
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        job = scope.launch {
            var completed = false
            try {
                require(asset.name.endsWith(".apk", true)) { "请选择 APK 安装包" }
                val source = preferences(app).load()
                val client = GitHubSources(app).also { downloads = it }
                val downloadSource = if (release.privateRepository && source.proxy == DEFAULT_PROXY) source.copy(proxy = "") else source
                val downloaded = client.download(downloadSource, release, asset, checksum) { p ->
                    mutable.update { it.copy(progress = p.fraction) }
                }
                val directory = File(app.cacheDir, "updates").apply { mkdirs() }
                val apk = File(directory, "JiuLi-update.apk")
                downloaded.copyTo(apk, overwrite = true)
                val installable = validate(apk)
                // Publish the installer request together with the completed download state.
                // A foreground check that starts next must not lose the downloaded APK.
                downloads = null
                completed = true
                mutable.update { it.copy(apk = apk, apkTag = release.tag, apkInstallable = installable,
                    busy = false, pendingInstaller = it.autoInstall && installable, progress = 1f,
                    phase = if (installable) "SHA-256、包名与签名已验证，可以安装"
                        else "APK 已验证，可以保存到文件。覆盖安装需要更高的版本号。") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { if (currentCoroutineContext().isActive) mutable.update { it.copy(error = failure.message ?: "更新下载失败") } }
            finally {
                if (!completed) { downloads = null; mutable.update { it.copy(busy = false) } }
            }
        }
    }
    fun cancel() {
        if (!mutable.value.busy) return
        job?.cancel(); downloads?.cancel(); mutable.update { it.copy(phase = "已取消", error = null) }
    }

    @Suppress("DEPRECATION")
    private fun validate(file: File): Boolean {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = app.packageManager.getPackageInfo(app.packageName, flags)
        val archive = app.packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("APK 解析失败")
        require(archive.packageName == app.packageName) { "APK 包名与当前 App 不一致" }
        val oldVersion = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
        val newVersion = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        fun signers(info: android.content.pm.PackageInfo): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                val signing = info.signingInfo ?: error("APK 没有可验证签名")
                if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
            } else info.signatures
            return signatures.orEmpty().map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet()
        }
        val currentSigners = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo?.apkContentsSigners.orEmpty() else installed.signatures.orEmpty()
        val installedKeys = currentSigners.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
        val accepted = signers(archive)
        require(installedKeys.isNotEmpty() && accepted.containsAll(installedKeys) &&
            (installedKeys.size <= 1 || accepted == installedKeys)) { "APK 签名与已安装版本不一致，请使用相同签名的发行包" }
        return newVersion > oldVersion
    }
    companion object {
        const val DEFAULT_PROXY = "https://v4.gh-proxy.org/"
        fun preferences(context: Context) = SourcePreferences(context, "app-update-sources", "HL-z7/JiuLi-app", DEFAULT_PROXY)
        @Volatile private var instance: AppUpdates? = null
        fun get(context: Context): AppUpdates = instance ?: synchronized(this) { instance ?: AppUpdates(context).also { instance = it } }
    }
}
