package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class PluginGitCredentialsTest {
    @Test fun credentialOnlyAppearsInPrivateInputAndIsScopedToRepositoryOrigin() {
        val credential = PluginGitCredentials("fixture-user", "fixture-secret")
        val script = credential.script("https://gitee.com/example/plugin.git")
        assertTrue(script.contains("http.https://gitee.com/.extraheader"))
        assertFalse(script.contains("fixture-secret"))
        assertFalse(script.contains("fixture-user"))
        assertFalse(credential.toString().contains("fixture-secret"))
        assertFalse(credential.redact("remote reported fixture-secret").contains("fixture-secret"))
        val payload = credential.input().trim().substringAfter("Basic ")
        assertEquals("fixture-user:fixture-secret", String(Base64.getDecoder().decode(payload)))
        assertTrue(runCatching { credential.script("https://user:secret@gitee.com/example.git") }.isFailure)
        assertTrue(runCatching { PluginGitCredentials("user", "value\ninjected") }.isFailure)
    }
}
