package com.hlz7.jiuli.runtime

import android.content.Context
import java.net.URI

internal class GitHubDownloadProxy(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("github-download-proxy", Context.MODE_PRIVATE)

    val enabled get() = preferences.getBoolean("enabled", false)
    val customAddress get() = preferences.getString("address", "").orEmpty()
    val defaultAddress get() = AppUpdates.preferences(app).downloadProxy().ifBlank { AppUpdates.DEFAULT_PROXY }
    val address get() = customAddress.ifBlank { defaultAddress }

    fun save(enabled: Boolean, address: String) {
        val input = address.trim()
        if (input.isNotBlank()) GitHubSources.proxyUrl("https://github.com/example/project", input)
        check(preferences.edit().putBoolean("enabled", enabled).putString("address", input).commit()) {
            "GitHub 下载加速设置保存失败"
        }
    }

    fun route(url: String, git: Boolean = false): String? =
        if (enabled) githubProxyRoute(url, address, git) else null
}

internal class FrameworkUpdateProxy(context: Context) {
    private val app = context.applicationContext
    private val settings = app.getSharedPreferences("framework-update-proxy", Context.MODE_PRIVATE)
    val enabled get() = settings.getBoolean("enabled", false)
    val custom get() = settings.getString("url", "").orEmpty()
    val default get() = AppUpdates.preferences(app).downloadProxy().ifBlank { AppUpdates.DEFAULT_PROXY }
    fun save(enabled: Boolean, address: String) {
        val value = address.trim()
        val selected = value.ifBlank { default }
        if (enabled || value.isNotBlank()) require(frameworkProxyRoute(OFFICIAL_FRAMEWORK_REPO, selected) != null) {
            "请填写支持 Git 的 HTTPS 代理（前缀或路径模板），不能使用查询参数"
        }
        settings.edit().putBoolean("enabled", enabled).putString("url", value).apply()
    }
    fun route(origin: String): String? = if (enabled) frameworkProxyRoute(origin, custom.ifBlank { default }) else null
}

private const val OFFICIAL_FRAMEWORK_REPO = "https://github.com/HL-z7/JiuLi.git"

internal fun frameworkProxyRoute(origin: String, proxy: String): String? {
    val uri = runCatching { URI(origin) }.getOrNull() ?: return null
    val path = uri.path?.trimEnd('/')?.removeSuffix(".git") ?: return null
    if (!path.equals("/HL-z7/JiuLi", true) || !uri.host.equals("github.com", true)) return null
    return githubProxyRoute(origin, proxy, git = true)
}

internal fun githubProxyRoute(url: String, proxy: String, git: Boolean = false): String? {
    val origin = runCatching { URI(url) }.getOrNull() ?: return null
    if (origin.scheme != "https" || origin.port !in setOf(-1, 443) || origin.rawUserInfo != null ||
        origin.rawFragment != null || proxy.isBlank()) return null
    val host = origin.host?.lowercase() ?: return null
    val query = origin.rawQuery
    if (query != null && !(host == "api.github.com" && origin.path.endsWith("/branches") && query == "per_page=100")) return null
    if (git) {
        if (host != "github.com" || query != null) return null
    } else if (host !in setOf("github.com", "raw.githubusercontent.com", "codeload.github.com", "api.github.com")) return null
    // Only these public endpoints are routed. Signed asset URLs and authenticated requests stay direct.
    val routed = GitHubSources.proxyUrl(url, proxy)
    return routed.takeIf { !git || URI(it).rawQuery == null }
}
