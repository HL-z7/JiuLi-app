package com.hlz7.jiuli.runtime

import java.net.URI
import java.util.Base64

/** Ephemeral credentials: sent to the child over stdin, never placed in argv, URLs, preferences or logs. */
class PluginGitCredentials(val username: String, private val token: String) {
    init {
        require(username.isNotBlank() && username.length <= 200 && token.isNotBlank() && token.length <= 4096)
        require((username + token).none { it == '\r' || it == '\n' || it == '\u0000' })
    }
    internal fun input(): String = "Authorization: Basic " + Base64.getEncoder().encodeToString("$username:$token".toByteArray()) + "\n"
    internal fun script(url: String): String {
        val parsed = URI(url)
        require(parsed.scheme == "https" && parsed.userInfo == null && !parsed.rawAuthority.isNullOrBlank())
        return "IFS= read -r JIULI_GIT_AUTH; export GIT_CONFIG_COUNT=1; " +
            "export GIT_CONFIG_KEY_0=${LocalManagement.quote("http.https://${parsed.rawAuthority}/.extraheader")}; " +
            "export GIT_CONFIG_VALUE_0=\"${'$'}JIULI_GIT_AUTH\"; unset JIULI_GIT_AUTH; "
    }
    internal fun redact(value: String): String = value.replace(token, "[已隐藏]")
        .replace(input().trim().substringAfter("Basic "), "[已隐藏]")
    override fun toString(): String = "PluginGitCredentials([已隐藏])"
}
