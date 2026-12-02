package com.hlz7.jiuli.runtime

import android.content.Context
import com.hlz7.jiuli.protocol.ProtocolSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ProtocolSource(
    val repository: String = "hl-oo/NapCatQQ-backup",
    val proxy: String = "",
    val launchCommand: String = "xvfb-run -a /opt/QQ/qq --no-sandbox --disable-gpu",
    val token: String = "",
    val qqPackageUrl: String = "",
    val qqPackageSha256: String = "",
)

class SourcePreferences(context: Context, private val name: String = "download-sources",
                        private val defaultRepository: String = "hl-oo/NapCatQQ-backup",
                        private val defaultProxy: String = "") {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    fun downloadProxy(): String = prefs.getString("proxy", defaultProxy).orEmpty()

    fun load(): ProtocolSource = ProtocolSource(
        prefs.getString("repository", defaultRepository).orEmpty(),
        downloadProxy(),
        prefs.getString("launchCommand", "xvfb-run -a /opt/QQ/qq --no-sandbox --disable-gpu").orEmpty(),
        ProtocolSecurity.decrypt(prefs.getString("githubKey", "").orEmpty()),
        prefs.getString("qqPackageUrl", "").orEmpty(),
        prefs.getString("qqPackageSha256", "").orEmpty(),
    )
    fun save(value: ProtocolSource) {
        val repository = GitHubSources.repository(value.repository)
        GitHubSources.proxyUrl("https://github.com/example/repo/releases/download/v1/test.zip", value.proxy)
        require(value.token.length <= 4096 && value.token.none { it == '\r' || it == '\n' }) { "GitHub 密钥格式无效" }
        require(value.launchCommand.length in 1..4096) { "启动命令不能为空或超过 4096 字符" }
        if (value.qqPackageUrl.isNotBlank()) {
            GitHubSources.https(value.qqPackageUrl)
            require(value.qqPackageSha256.matches(Regex("[a-fA-F0-9]{64}"))) { "请填写 Linux QQ 安装包的 SHA-256" }
        }
        check(prefs.edit().putString("repository", repository).putString("proxy", value.proxy.trim())
            .putString("launchCommand", value.launchCommand).putString("githubKey", ProtocolSecurity.encrypt(value.token))
            .putString("qqPackageUrl", value.qqPackageUrl.trim()).putString("qqPackageSha256", value.qqPackageSha256.lowercase())
            .commit()) { "安装源配置保存失败" }
    }
}

data class ReleaseAsset(val id: Long, val name: String, val size: Long, val url: String, val apiUrl: String, val sha256: String)
data class SourceRelease(val tag: String, val name: String, val notes: String, val privateRepository: Boolean, val assets: List<ReleaseAsset>)
data class DownloadProgress(val received: Long = 0, val total: Long = 0) {
    val fraction get() = if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** Tokens are attached only to api.github.com; redirects and proxy requests never inherit them. */
class GitHubSources(context: Context) {
    private val directory = File(context.applicationContext.cacheDir, "release-downloads").apply { mkdirs() }
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    @Volatile private var activeCall: okhttp3.Call? = null
    @Volatile private var cancelled = false
    fun cancel() { cancelled = true; activeCall?.cancel() }

    suspend fun releases(source: ProtocolSource, repo: String = source.repository, includePrereleases: Boolean = true): List<SourceRelease> = withContext(Dispatchers.IO) {
        val repository = repository(repo)
        val metadata = json("https://api.github.com/repos/$repository", source.token)
        val data = jsonArray("https://api.github.com/repos/$repository/releases?per_page=30", source.token)
        (0 until data.length()).mapNotNull { index ->
            val row = data.getJSONObject(index)
            if (row.optBoolean("draft") || !includePrereleases && row.optBoolean("prerelease")) return@mapNotNull null
            val assets = row.optJSONArray("assets") ?: JSONArray()
            SourceRelease(row.getString("tag_name"), row.optString("name"), row.optString("body"),
                metadata.optBoolean("private"), (0 until assets.length()).map { n ->
                    val a = assets.getJSONObject(n)
                    ReleaseAsset(a.getLong("id"), a.getString("name"), a.getLong("size"),
                        a.getString("browser_download_url"), a.getString("url"),
                        a.optString("digest").removePrefix("sha256:").takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }.orEmpty())
                })
        }
    }

    suspend fun download(source: ProtocolSource, release: SourceRelease, asset: ReleaseAsset, checksum: String = asset.sha256,
                         onProgress: (DownloadProgress) -> Unit = {}): File = withContext(Dispatchers.IO) {
        require(asset.size in 1..MAX_DOWNLOAD) { "安装包为空或超过 1 GiB" }
        require(checksum.matches(Regex("[a-fA-F0-9]{64}"))) { "此附件没有 GitHub SHA-256，请填写发布者提供的校验值后下载" }
        val start = if (release.privateRepository) {
            require(source.token.isNotBlank()) { "私有仓库需要填写有读取权限的 GitHub 密钥" }
            asset.apiUrl
        } else proxyUrl(asset.url, source.proxy)
        downloadVerified(start, if (release.privateRepository) source.token else "", checksum, asset.size, onProgress,
            if (release.privateRepository) source.proxy else "")
    }

    suspend fun downloadUrl(url: String, checksum: String, onProgress: (DownloadProgress) -> Unit = {}): File =
        withContext(Dispatchers.IO) { downloadVerified(url, "", checksum, 0, onProgress) }

    private suspend fun downloadVerified(start: String, token: String, checksum: String, expectedSize: Long,
                                         onProgress: (DownloadProgress) -> Unit, signedDownloadProxy: String = ""): File {
        require(checksum.matches(Regex("[a-fA-F0-9]{64}"))) { "必须提供 64 位 SHA-256" }
        val target = File(directory, checksum.lowercase() + ".asset")
        if (target.isFile && RuntimeManager.sha256(target).equals(checksum, true)) return target
        val partial = File(directory, checksum.lowercase() + ".part")
        try {
            response(start, token, true, signedDownloadProxy).use { response ->
                check(response.isSuccessful) { apiError(response.code) }
                val body = response.body ?: error("下载内容为空")
                val total = body.contentLength().takeIf { it > 0 } ?: expectedSize
                require(total <= MAX_DOWNLOAD) { "安装包超过 1 GiB" }
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                var lastProgress = 0L
                body.byteStream().use { input -> partial.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        count += read
                        require(count <= MAX_DOWNLOAD) { "下载超过 1 GiB 限制" }
                        digest.update(buffer, 0, read); output.write(buffer, 0, read)
                        val now = System.nanoTime()
                        if (now - lastProgress > 120_000_000) {
                            onProgress(DownloadProgress(count, total)); lastProgress = now
                        }
                    }
                } }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                check(hash.equals(checksum, true)) { "SHA-256 不匹配，已拒绝安装" }
                check(expectedSize <= 0 || expectedSize == count) { "附件大小与 Release 元数据不符" }
                check(partial.renameTo(target)) { "无法保存已校验附件" }
                onProgress(DownloadProgress(count, count))
            }
            return target
        } finally { if (partial.exists()) partial.delete() }
    }

    private fun response(start: String, token: String, binary: Boolean, signedDownloadProxy: String = ""): okhttp3.Response {
        var url = https(start)
        var routed = false
        repeat(6) {
            val request = Request.Builder().url(url).header("User-Agent", "JiuLi-Android")
                .header("Accept", if (binary) "application/octet-stream" else "application/vnd.github+json")
            if (mayAuthorize(url, token)) request.header("Authorization", "Bearer $token")
            if (cancelled) throw kotlinx.coroutines.CancellationException("下载已取消")
            val call = http.newCall(request.build())
            activeCall = call
            if (cancelled) call.cancel()
            val response = call.execute()
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val location = response.header("Location")
            response.close()
            val target = https(url.toHttpUrl().resolve(location ?: error("重定向缺少目标地址"))?.toString() ?: error("重定向地址无效"))
            url = if (!routed && binary && signedDownloadProxy.isNotBlank() && URI(url).host == "api.github.com" &&
                URI(target).host.endsWith(".githubusercontent.com")) {
                routed = true
                proxyUrl(target, signedDownloadProxy)
            } else target
        }
        error("下载重定向次数过多")
    }

    private fun json(url: String, token: String): JSONObject = JSONObject(text(url, token))
    private fun jsonArray(url: String, token: String): JSONArray = JSONArray(text(url, token))
    private fun text(url: String, token: String): String = response(url, token, false).use {
        check(it.isSuccessful) {
            if (it.code == 429 || (it.code == 403 && it.header("X-RateLimit-Remaining") == "0")) {
                if (token.isBlank()) "GitHub 匿名请求额度已用尽，请稍后重试或配置自己的访问令牌"
                else "GitHub API 请求额度已用尽，请稍后重试"
            } else apiError(it.code)
        }
        val body = it.body ?: error("GitHub 返回为空")
        check(!body.source().request(8L * 1024 * 1024 + 1)) { "GitHub 元数据超过限制" }
        body.string()
    }

    companion object {
        internal fun frameworkReleaseHead(): String {
            val request = Request.Builder().url("https://api.github.com/repos/HL-z7/JiuLi/git/ref/heads/release")
                .header("Accept", "application/vnd.github+json").cacheControl(okhttp3.CacheControl.FORCE_NETWORK).build()
            val connection = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .callTimeout(12, TimeUnit.SECONDS).build()
            return connection.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "GitHub release 引用查询失败（HTTP ${response.code}）" }
                val body = response.body ?: error("GitHub 未返回 release 引用")
                check(!body.source().request(16_385)) { "GitHub release 引用响应过大" }
                val ref = JSONObject(body.string())
                val target = ref.getJSONObject("object")
                require(ref.optString("ref") == "refs/heads/release" && target.optString("type") == "commit")
                target.getString("sha").also { require(it.matches(Regex("[a-f0-9]{40,64}"))) }
            }
        }

        private const val MAX_DOWNLOAD = 1024L * 1024 * 1024
        fun repository(input: String): String {
            val value = input.trim().removePrefix("https://github.com/").trim('/').removeSuffix(".git")
            require(value.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) && value.split('/').none { it in setOf(".", "..") }) {
                "仓库请填写 owner/repository 或对应 GitHub HTTPS 地址"
            }
            return value
        }
        fun https(input: String): String {
            val uri = URI(input)
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null) { "下载地址必须是无内嵌凭据的 HTTPS 地址" }
            return input
        }
        fun mayAuthorize(url: String, token: String): Boolean = token.isNotBlank() && URI(url).let {
            it.scheme == "https" && it.host.equals("api.github.com", true) && it.port in setOf(-1, 443)
        }
        fun proxyUrl(url: String, proxy: String): String {
            https(url)
            val prefix = proxy.trim()
            if (prefix.isBlank()) return url
            https(prefix.replace("{url}", "asset").replace("{encodedUrl}", "asset"))
            return https(when {
                "{encodedUrl}" in prefix -> prefix.replace("{encodedUrl}", java.net.URLEncoder.encode(url, "UTF-8"))
                "{url}" in prefix -> prefix.replace("{url}", url)
                else -> prefix.trimEnd('/') + "/" + url
            })
        }
        private fun apiError(code: Int) = when (code) {
            401 -> "GitHub 密钥无效或已过期"
            403 -> "GitHub 拒绝访问，请检查密钥权限、组织授权或 API 限额"
            404 -> "仓库或版本不存在；私有仓库需填写有读取权限的 GitHub 密钥"
            else -> "GitHub 请求失败（HTTP $code）"
        }
    }
}
