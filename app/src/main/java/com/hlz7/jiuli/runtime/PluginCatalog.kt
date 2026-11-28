package com.hlz7.jiuli.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

data class CatalogPlugin(val name: String, val url: String, val description: String)

object PluginCatalog {
    const val DEFAULT_SOURCE = "https://raw.githubusercontent.com/yhArcadia/Yunzai-Bot-plugins-index/main/Function-Plugin.md"
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS).build()

    suspend fun search(source: String, keyword: String): List<CatalogPlugin> = withContext(Dispatchers.IO) {
        val uri = URI(source)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) { "索引源须为 HTTPS Markdown 原始文件地址" }
        http.newCall(Request.Builder().url(source).build()).execute().use { response ->
            check(response.isSuccessful) { "索引加载失败：HTTP ${response.code}" }
            val data = response.body?.source() ?: error("索引内容为空")
            require(!data.request(2L * 1024 * 1024 + 1)) { "索引超过 2 MiB" }
            parse(data.readUtf8()).filter { keyword.isBlank() || "$it".contains(keyword, true) }.take(300)
        }
    }

    internal fun parse(markdown: String): List<CatalogPlugin> = markdown.lineSequence().mapNotNull { line ->
        val cells = line.trim().trim('|').split('|').map(String::trim)
        if (cells.size < 2) return@mapNotNull null
        val link = Regex("""\[([^\]]+)]\((https://(?:github\.com|gitee\.com|gitcode\.com)/[^)\s]+)\)""").find(cells[0])
            ?: return@mapNotNull null
        val uri = URI(link.groupValues[2])
        if (uri.path.trim('/').split('/').size != 2 || uri.userInfo != null) return@mapNotNull null
        CatalogPlugin(link.groupValues[1], link.groupValues[2].trimEnd('/'), cells.last()
            .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1").take(500))
    }.distinctBy { it.url }.toList()
}
