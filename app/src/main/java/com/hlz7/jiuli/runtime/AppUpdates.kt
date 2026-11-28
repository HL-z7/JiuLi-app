package com.hlz7.jiuli.runtime

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.security.MessageDigest

data class AppUpdateState(
    val busy: Boolean = false, val phase: String = "", val progress: Float = 0f,
    val releases: List<SourceRelease> = emptyList(), val error: String? = null, val apk: File? = null,
)

class AppUpdates private constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = mutable
    private var job: Job? = null
    private var downloads: GitHubSources? = null
    fun reset() { if (!mutable.value.busy) mutable.value = AppUpdateState() }
    fun check() {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, phase = "正在检查 App Release", error = null) }
        job = scope.launch {
            try {
                val source = SourcePreferences(app, "app-update-sources", "HL-z7/JiuLi-app").load()
                val client = GitHubSources(app).also { downloads = it }
                val releases = client.releases(source)
                mutable.update { it.copy(releases = releases, phase = if (releases.isEmpty()) "仓库暂无已发布的 Release" else "已读取 ${releases.size} 个发行版本") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutable.update { it.copy(phase = "检查未完成", error = failure.message ?: "检查更新失败") } }
            finally { downloads = null; mutable.update { it.copy(busy = false) } }
        }
    }
    fun download(release: SourceRelease, asset: ReleaseAsset, checksum: String) {
        check(!mutable.value.busy)
        mutable.update { it.copy(busy = true, phase = "正在下载更新", error = null, apk = null, progress = 0f) }
        RuntimeService.request(app, RuntimeService.ACTION_KEEP)
        job = scope.launch {
            try {
                require(asset.name.endsWith(".apk", true)) { "请选择 APK 安装包" }
                val source = SourcePreferences(app, "app-update-sources", "HL-z7/JiuLi-app").load()
                val client = GitHubSources(app).also { downloads = it }
                val downloaded = client.download(source, release, asset, checksum) { p ->
                    mutable.update { it.copy(progress = p.fraction) }
                }
                val directory = File(app.cacheDir, "updates").apply { mkdirs() }
                val apk = File(directory, "JiuLi-update.apk")
                downloaded.copyTo(apk, overwrite = true)
                validate(apk)
                mutable.update { it.copy(apk = apk, phase = "SHA-256、包名与签名已验证，可以安装", progress = 1f) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { if (currentCoroutineContext().isActive) mutable.update { it.copy(error = failure.message ?: "更新下载失败") } }
            finally { downloads = null; mutable.update { it.copy(busy = false) } }
        }
    }
    fun cancel() {
        if (!mutable.value.busy) return
        job?.cancel(); downloads?.cancel(); mutable.update { it.copy(phase = "已取消", error = null) }
    }

    @Suppress("DEPRECATION")
    private fun validate(file: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = app.packageManager.getPackageInfo(app.packageName, flags)
        val archive = app.packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("APK 解析失败")
        require(archive.packageName == app.packageName) { "APK 包名与当前 App 不一致" }
        val oldVersion = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
        val newVersion = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        require(newVersion > oldVersion) { "此 APK 不是更新版本，已拒绝覆盖安装" }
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
    }
    companion object {
        @Volatile private var instance: AppUpdates? = null
        fun get(context: Context): AppUpdates = instance ?: synchronized(this) { instance ?: AppUpdates(context).also { instance = it } }
    }
}
