package com.hlz7.jiuli.runtime

import android.content.Context

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

data class CatalogPlugin(val name: String, val url: String, val description: String)

object PluginCatalog {
    suspend fun readme(context: Context, repository: String): String = withContext(Dispatchers.IO) {
        val uri = URI(repository); require(uri.scheme == "https" && uri.userInfo == null)
        val parts = uri.path.trim('/').removeSuffix(".git").split('/'); require(parts.size == 2)
        val urls = if (uri.host == "github.com") listOf("https://api.github.com/repos/${parts.joinToString("/")}/readme")
            else { require(uri.host in setOf("gitee.com", "gitcode.com")); listOf("master", "main").map { "$repository/raw/$it/README.md" } }
        for (url in urls) publicRequest(context, Request.Builder().url(url).header("Accept", "application/vnd.github.raw+json").build()).use { response ->
            if (response.isSuccessful) { val source = response.body?.source() ?: error("说明为空"); require(!source.request(2_000_001)); return@withContext source.readUtf8() }
        }
        error("仓库未提供可访问的README.md，请检查网络或仓库权限")
    }
    suspend fun branches(context: Context, repository: String): List<String> = withContext(Dispatchers.IO) {
        val uri = URI(repository); require(uri.scheme == "https" && uri.host == "github.com" && uri.userInfo == null) { "此仓库请手动填写分支" }
        val parts = uri.path.trim('/').removeSuffix(".git").split('/'); require(parts.size == 2)
        publicRequest(context, Request.Builder().url("https://api.github.com/repos/${parts.joinToString("/")}/branches?per_page=100").build()).use {
            check(it.isSuccessful) { "分支查询HTTP ${it.code}，可手动填写" }; val source = it.body!!.source(); require(!source.request(1_000_001))
            val values = org.json.JSONArray(source.readUtf8()); (0 until values.length()).map { index -> values.getJSONObject(index).getString("name") }
        }
    }
    const val DEFAULT_SOURCE = "https://raw.githubusercontent.com/yhArcadia/Yunzai-Bot-plugins-index/main/Function-Plugin.md"
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS).build()

    suspend fun search(context: Context, source: String, keyword: String): List<CatalogPlugin> = withContext(Dispatchers.IO) {
        val uri = URI(source)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) { "索引源须为 HTTPS Markdown 原始文件地址" }
        publicRequest(context, Request.Builder().url(source).build()).use { response ->
            check(response.isSuccessful) { "索引加载失败：HTTP ${response.code}" }
            val data = response.body?.source() ?: error("索引内容为空")
            require(!data.request(2L * 1024 * 1024 + 1)) { "索引超过 2 MiB" }
            parse(data.readUtf8()).filter { keyword.isBlank() || "$it".contains(keyword, true) }.take(300)
        }
    }

    private val accelerated = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    private fun publicRequest(context: Context, request: Request): okhttp3.Response {
        GitHubDownloadProxy(context).route(request.url.toString())?.let { url ->
            try {
                val response = accelerated.newCall(request.newBuilder().url(url).build()).execute()
                if (response.isSuccessful && !response.header("Content-Type").orEmpty().contains("text/html", true)) {
                    return response
                }
                response.close()
            } catch (failure: java.io.IOException) {
                // A proxy outage still leaves the public GitHub endpoint available.
            }
        }
        return http.newCall(request).execute()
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
