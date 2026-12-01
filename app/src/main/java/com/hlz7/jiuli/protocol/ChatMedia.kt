package com.hlz7.jiuli.protocol

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import coil3.ImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class Sticker(val key: String, val title: String, val file: File, val mime: String)

class ChatMedia private constructor(context: Context) {
    private val app = context.applicationContext
    private val outgoing = File(app.filesDir, "outgoing-media").apply { mkdirs() }
    private val stickers = File(app.filesDir, "stickers").apply { mkdirs() }
    private val cache = File(app.cacheDir, "chat-media").apply { mkdirs() }
    private val labels = app.getSharedPreferences("sticker-labels", Context.MODE_PRIVATE)
    private val requests = Semaphore(4)
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
    val imageLoader: ImageLoader = ImageLoader.Builder(app).components {
        if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
    }.memoryCache { MemoryCache.Builder().maxSizeBytes(20L * 1024 * 1024).build() }.build()

    fun local(key: String): File {
        val name = key.removePrefix("sticker:")
        require(name.matches(Regex("[a-f0-9]{64}\\.[a-z0-9]{1,8}"))) { "本地媒体标识无效" }
        return File(if (key.startsWith("sticker:")) stickers else outgoing, name)
    }

    suspend fun importImage(uri: Uri, saveAsSticker: Boolean = false): String = withContext(Dispatchers.IO) {
        val bytes = app.contentResolver.openInputStream(uri)?.use { bounded(it, IMAGE_LIMIT) } ?: error("无法读取图片")
        val mime = validateImage(bytes)
        val suffix = extension(mime)
        val name = digest(bytes) + "." + suffix
        val file = File(if (saveAsSticker) stickers else outgoing, name)
        if (!file.exists()) file.writeBytes(bytes)
        if (saveAsSticker) labels.edit().putString(name, "本地表情").apply()
        if (saveAsSticker) "sticker:$name" else name
    }

    suspend fun imageSegment(key: String): JSONObject = withContext(Dispatchers.IO) {
        val file = local(key)
        require(file.isFile && file.length() <= IMAGE_LIMIT) { "图片已清理或超过 10 MiB" }
        MessageContent.segment("image", "file", "base64://" + Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)).apply {
            getJSONObject("data").put("_app_local", key)
        }
    }
    suspend fun importAudio(uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = app.contentResolver.openInputStream(uri)?.use { bounded(it, 10L * 1024 * 1024) } ?: error("无法读取语音")
        require(bytes.size > 8) { "语音文件为空" }
        val type = app.contentResolver.getType(uri).orEmpty()
        val extension = when { bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII) == "#!AMR\n" -> "amr"
            type.contains("mpeg") -> "mp3"; type.contains("ogg") -> "ogg"; type.contains("wav") -> "wav"; else -> "m4a" }
        val name = digest(bytes) + ".$extension"
        File(outgoing, name).writeBytes(bytes)
        name
    }
    suspend fun importFile(uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = app.contentResolver.openInputStream(uri)?.use { bounded(it, 10L * 1024 * 1024) } ?: error("无法读取文件")
        require(bytes.isNotEmpty()) { "文件为空" }
        val name = digest(bytes) + ".bin"
        File(outgoing, name).writeBytes(bytes)
        name
    }
    suspend fun fileUpload(key: String, name: String): JSONObject = withContext(Dispatchers.IO) {
        val file = local(key)
        require(file.isFile && file.length() <= 10L * 1024 * 1024 && name.length in 1..255 && '/' !in name && '\\' !in name)
        JSONObject().put("file", "base64://" + Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)).put("name", name)
    }
    suspend fun recordSegment(key: String): JSONObject = withContext(Dispatchers.IO) {
        val file = local(key)
        require(file.isFile && file.length() <= 10L * 1024 * 1024)
        MessageContent.segment("record", "file", "base64://" + Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)).apply {
            getJSONObject("data").put("_app_local", key)
        }
    }

    suspend fun load(part: MessagePart, config: ProtocolConfig, image: Boolean = true, cacheOnly: Boolean = false,
                     directImage: Boolean = false): File = withContext(Dispatchers.IO) {
        val localKey = part.value("_app_local")
        if (localKey.isNotBlank()) {
            val file = local(localKey)
            check(file.isFile) { "本机媒体已清理" }
            return@withContext file
        }
        val value = imageCandidates(part).firstOrNull().orEmpty()
        val inline = inlineImage(value)
        if (inline != null) {
            require(inline.length < IMAGE_LIMIT * 1.4) { "内嵌媒体超过限制" }
            val bytes = Base64.decode(inline, Base64.DEFAULT)
            val mime = validateImage(bytes)
            return@withContext File(cache, digest(bytes) + "." + extension(mime)).apply { if (!exists()) writeBytes(bytes) }
        }
        var url: String = mediaUrl(value, config, image && !directImage)
        require(url.startsWith("https://") || url.startsWith("http://")) { "协议端没有提供可访问的媒体地址" }
        if (url.startsWith("http://") && !sameOrigin(url, config.baseUrl)) url = url.replaceFirst("http://", "https://")
        val key = digest((MessageIdentity.profileKey(config) + url).toByteArray())
        val cached = cache.listFiles()?.firstOrNull { it.name.startsWith("$key.") }
        if (cached != null) { cached.setLastModified(System.currentTimeMillis()); return@withContext cached }
        check(!cacheOnly) { "离线媒体没有本机缓存，请连接协议端后读取" }
        requests.withPermit {
            var current = url
            repeat(6) {
                currentCoroutineContext().ensureActive()
                val address = current.toHttpUrl()
                require(address.username.isEmpty() && address.password.isEmpty()) { "媒体地址不能内嵌凭据" }
                if (address.scheme == "http") require(sameOrigin(current, config.baseUrl) && (config.allowLanHttp || config.allowPublicHttp)) { "此媒体地址需要 HTTPS" }
                val request = Request.Builder().url(current)
                if (mayAuthenticate(current, config) && config.accessToken.isNotBlank()) request.header("Authorization", "Bearer ${config.accessToken}")
                client.newCall(request.build()).execute().use { response ->
                    if (response.code in setOf(301, 302, 303, 307, 308)) {
                        current = address.resolve(response.header("Location") ?: error("媒体重定向缺少地址"))?.toString() ?: error("媒体重定向无效")
                    } else {
                        check(response.isSuccessful) { "媒体请求失败（HTTP ${response.code}）" }
                        val body = response.body ?: error("媒体内容为空")
                        val limit = if (image) IMAGE_LIMIT else 64L * 1024 * 1024
                        require(body.contentLength() <= limit) { "媒体超过大小限制" }
                        val bytes = body.byteStream().use { bounded(it, limit) }
                        val mime = if (image) validateImage(bytes) else body.contentType()?.toString()?.substringBefore(';').orEmpty()
                        val result = File(cache, "$key.${extension(mime)}")
                        val temporary = File.createTempFile("media-", ".tmp", cache)
                        try { temporary.writeBytes(bytes); check(temporary.renameTo(result)) }
                        finally { temporary.delete() }
                        trimCache(result)
                        return@withPermit result
                    }
                }
            }
            error("媒体重定向次数过多")
        }
    }

    suspend fun loadChatImage(part: MessagePart, config: ProtocolConfig, cacheOnly: Boolean): File {
        if (part.value("_app_local").isNotBlank()) return load(part, config, cacheOnly = cacheOnly)
        var failure: Exception? = null
        for (address in imageCandidates(part)) {
            try {
                val candidate = MessagePart(part.type, JSONObject().put("url", address))
                return load(candidate, config, cacheOnly = cacheOnly)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { failure = error }
        }
        throw failure ?: IllegalArgumentException("图片未提供可用的地址")
    }

    suspend fun saveSticker(part: MessagePart, config: ProtocolConfig, title: String = "收藏表情"): Sticker = withContext(Dispatchers.IO) {
        val source = loadChatImage(part, config, cacheOnly = false)
        saveFileAsSticker(source, title)
    }
    suspend fun saveFileAsSticker(source: File, title: String = "收藏表情"): Sticker = withContext(Dispatchers.IO) {
        require(listOf(outgoing, stickers, cache).any { source.canonicalFile.toPath().startsWith(it.canonicalFile.toPath()) })
        val bytes = source.readBytes()
        val mime = validateImage(bytes)
        val name = digest(bytes) + "." + extension(mime)
        val file = File(stickers, name)
        if (!file.exists()) source.copyTo(file)
        labels.edit().putString(name, title.take(80)).apply()
        Sticker("sticker:$name", title.take(80), file, mime)
    }
    suspend fun stickers(): List<Sticker> = withContext(Dispatchers.IO) {
        stickers.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}\\.[a-z0-9]+")) }
            .sortedByDescending { it.lastModified() }.map {
                Sticker("sticker:${it.name}", labels.getString(it.name, "收藏表情").orEmpty(), it,
                    android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.extension) ?: "image/*")
            }
    }
    suspend fun removeSticker(key: String) = withContext(Dispatchers.IO) {
        require(key.startsWith("sticker:"))
        val file = local(key)
        check(!file.exists() || file.delete()) { "表情删除失败" }
        labels.edit().remove(file.name).apply()
    }
    fun renameSticker(key: String, name: String) {
        require(key.startsWith("sticker:") && name.length in 1..80)
        labels.edit().putString(local(key).name, name).apply()
    }
    suspend fun exportFile(file: File): File = withContext(Dispatchers.IO) {
        val allowed = listOf(outgoing, stickers, cache).any { file.canonicalFile.toPath().startsWith(it.canonicalFile.toPath()) }
        require(allowed && file.isFile) { "媒体文件无效" }
        val folder = File(app.cacheDir, "media-exports").apply { mkdirs() }
        file.copyTo(File(folder, file.name), overwrite = true)
    }
    private suspend fun bounded(input: InputStream, limit: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(65536)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            require(output.size() + n <= limit) { "媒体超过 ${limit / 1024 / 1024} MiB 限制" }
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }
    private fun validateImage(bytes: ByteArray): String {
        require(bytes.size <= IMAGE_LIMIT) { "图片超过 10 MiB" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..16384 && bounds.outHeight in 1..16384 &&
            bounds.outWidth.toLong() * bounds.outHeight <= 80_000_000) { "图片格式不支持或像素尺寸过大" }
        return bounds.outMimeType ?: "image/png"
    }
    @Synchronized private fun trimCache(keep: File) {
        val files = cache.listFiles().orEmpty().filter { it.isFile }
        var bytes = files.sumOf { it.length() }
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (bytes > 192L * 1024 * 1024 && file != keep) { val length = file.length(); if (file.delete()) bytes -= length }
        }
    }
    companion object {
        internal fun imageCandidates(part: MessagePart): List<String> {
            val file = part.data.optJSONObject("file")
            return listOf(part.data.opt("url") as? String, file?.optString("url"), part.data.opt("file") as? String,
                file?.optString("file"), part.data.opt("src") as? String).filterNotNull().filter { it.isNotBlank() && it != "null" }.distinct()
        }
        internal fun inlineImage(value: String): String? {
            if (value.startsWith("base64://")) return value.removePrefix("base64://")
            val prefix = value.substringBefore(',')
            return if (prefix.startsWith("data:image/") && prefix.endsWith(";base64") && ',' in value) value.substringAfter(',') else null
        }
        private const val IMAGE_LIMIT = 10L * 1024 * 1024
        @Volatile private var instance: ChatMedia? = null
        fun get(context: Context): ChatMedia = instance ?: synchronized(this) { instance ?: ChatMedia(context).also { instance = it } }
        fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun sameOrigin(first: String, second: String): Boolean = runCatching {
            val a = first.toHttpUrl(); val b = second.toHttpUrl()
            a.scheme == b.scheme && a.host == b.host && a.port == b.port
        }.getOrDefault(false)
        fun mayAuthenticate(url: String, config: ProtocolConfig): Boolean = sameOrigin(url, config.baseUrl) &&
            url.toHttpUrl().encodedPath.startsWith(config.baseUrl.toHttpUrl().encodedPath.trimEnd('/') + "/")
        internal fun mediaUrl(value: String, config: ProtocolConfig, image: Boolean): String {
            val base = config.baseUrl.toHttpUrl()
            val resolved = if (value.startsWith('/')) base.resolve(value)?.toString().orEmpty() else value
            if (image && config.kind == ProtocolKind.ICQQ_WEB && !mayAuthenticate(resolved, config)) {
                // icqq image files may be server-local paths, or QQ links requiring the server's Referer.
                return (config.baseUrl.trimEnd('/') + "/api/bot/${config.selfId}/image-proxy").toHttpUrl().newBuilder()
                    .addQueryParameter("url", value.removePrefix("file://")).build().toString()
            }
            return resolved
        }
        private fun extension(mime: String): String = when (mime.lowercase()) {
            "image/gif" -> "gif"; "image/webp" -> "webp"; "image/jpeg" -> "jpg"; "image/png" -> "png"
            "audio/mpeg" -> "mp3"; "audio/ogg" -> "ogg"; "audio/wav" -> "wav"; "video/mp4" -> "mp4"
            else -> "bin"
        }
    }
}
