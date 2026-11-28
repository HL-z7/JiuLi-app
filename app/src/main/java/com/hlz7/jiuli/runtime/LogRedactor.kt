package com.hlz7.jiuli.runtime

object LogRedactor {
    private val ansi = Regex("\\u001B\\[[;\\d]*[ -/]*[@-~]")
    private val bearer = Regex("(?i)(authorization[\"']?\\s*[:=]\\s*[\"']?)(?:(?:bearer|token|basic)\\s+)?[^\\s,\"';}]+")
    private val fields = Regex("(?i)((?:access[_-]?token|token|password|passwd|secret|api[_-]?key|github[_-]?key)[\"']?\\s*[:=]\\s*[\"']?)[^\\s,\"';}]+")
    private val github = Regex("\\b(?:github_pat_[A-Za-z0-9_]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|hlw_[A-Za-z0-9_-]{16,})\\b")
    private val credentials = Regex("(https?://)[^\\s/@:]+:[^\\s/@]+@")
    fun clean(value: String): String = value.replace(ansi, "").replace(bearer, "$1[已隐藏]")
        .replace(fields, "$1[已隐藏]").replace(github, "[已隐藏]").replace(credentials, "$1[已隐藏]@")
}
