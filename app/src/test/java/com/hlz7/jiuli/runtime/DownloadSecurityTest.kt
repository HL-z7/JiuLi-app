package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test

class DownloadSecurityTest {
    @Test fun githubCredentialsNeverGoToProxyOrLookalikeHostOrAlternatePort() {
        assertTrue(GitHubSources.mayAuthorize("https://api.github.com/repos/a/b", "sample"))
        listOf("https://api.github.com.evil.invalid/repos/a/b", "http://api.github.com/repos/a/b",
            "https://proxy.invalid/https://api.github.com/repos/a/b", "https://api.github.com:444/repos/a/b",
            "https://release-assets.githubusercontent.com/file").forEach {
            assertFalse(it, GitHubSources.mayAuthorize(it, "sample"))
        }
    }
    @Test fun proxyTemplatesPreserveCompleteSignedUrlAndRejectCleartext() {
        val url = "https://release-assets.githubusercontent.com/a?sig=x&name=b"
        assertEquals("https://proxy.invalid/$url", GitHubSources.proxyUrl(url, "https://proxy.invalid/"))
        assertEquals("https://proxy.invalid/?url=https%3A%2F%2Frelease-assets.githubusercontent.com%2Fa%3Fsig%3Dx%26name%3Db",
            GitHubSources.proxyUrl(url, "https://proxy.invalid/?url={encodedUrl}"))
        assertThrows(IllegalArgumentException::class.java) { GitHubSources.proxyUrl(url, "http://proxy.invalid/") }
        assertThrows(IllegalArgumentException::class.java) { GitHubSources.https("https://user:password@github.com/a") }
    }
    @Test fun automaticProxyRoutesOnlyPublicGithubDownloads() {
        val proxy = "https://proxy.invalid/"
        val repository = "https://github.com/owner/project.git"
        val raw = "https://raw.githubusercontent.com/owner/project/main/README.md"
        assertEquals(proxy + repository, githubProxyRoute(repository, proxy, git = true))
        assertEquals(proxy + raw, githubProxyRoute(raw, proxy))
        assertNull(githubProxyRoute(repository, "https://proxy.invalid/?url={encodedUrl}", git = true))
        listOf(
            "https://github.com.example.org/owner/project.git",
            "https://user:token@github.com/owner/project.git",
            "https://github.com:444/owner/project.git",
            "$raw?token=private-value",
            "https://release-assets.githubusercontent.com/file?sig=private-value",
        ).forEach { assertNull(it, githubProxyRoute(it, proxy)) }
    }
    @Test fun repositoryParsingHasNoOptionOrPathInjection() {
        assertEquals("hl-oo/NapCatQQ-backup", GitHubSources.repository("https://github.com/hl-oo/NapCatQQ-backup.git/"))
        listOf("../repo", "a/b/c", "a/..", "a/b?token=value").forEach {
            assertThrows(IllegalArgumentException::class.java) { GitHubSources.repository(it) }
        }
    }
    @Test fun frameworkProxyAcceptsOnlyTheOfficialPublicGitHubRepository() {
        val origin = "https://github.com/HL-z7/JiuLi.git"
        val proxy = "https://proxy.invalid/"
        assertEquals(proxy + origin, frameworkProxyRoute(origin, proxy))
        assertNull(frameworkProxyRoute(origin, "https://proxy.invalid/?url={encodedUrl}"))
        assertNull(frameworkProxyRoute("https://github.com/HL-z7/Private.git", proxy))
        assertNull(frameworkProxyRoute("https://x:y@github.com/HL-z7/JiuLi.git", proxy))
    }
    @Test fun logRedactionRemovesCredentialsAndRetainsUsefulErrors() {
        val text = LogRedactor.clean("ERROR Authorization: Bearer abcdefg access_token=secret123 https://user:pass@example.org/path")
        assertFalse(text, text.contains("abcdefg"))
        assertFalse(text, text.contains("secret123"))
        assertFalse(text, text.contains("user:pass"))
        assertTrue(text, text.contains("ERROR"))
    }
}
