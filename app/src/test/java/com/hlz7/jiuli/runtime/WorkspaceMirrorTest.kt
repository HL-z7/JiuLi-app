package com.hlz7.jiuli.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WorkspaceMirrorTest {
    @Test
    fun textPreviewPreservesUnicodeAndRejectsBinaryOrMalformedInput() {
        val content = "插件配置：\n名称: 九黎 🌿\n"
        assertEquals(content, WorkspaceMirror.decodeTextPreview(("\uFEFF" + content).toByteArray()))
        assertEquals("", WorkspaceMirror.decodeTextPreview(byteArrayOf()))
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceMirror.decodeTextPreview(byteArrayOf(0x50, 0x4b, 0x00, 0x03))
        }
        assertThrows(IllegalStateException::class.java) {
            WorkspaceMirror.decodeTextPreview(byteArrayOf(0xC0.toByte(), 0xAF.toByte()))
        }
        val exactLimit = ByteArray(WorkspaceMirror.MAX_PREVIEW_BYTES) { 'a'.code.toByte() }
        assertEquals(exactLimit.size, WorkspaceMirror.decodeTextPreview(exactLimit).length)
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceMirror.decodeTextPreview(exactLimit + byteArrayOf(97))
        }
    }

    @Test
    fun rejectsTraversalAndSeparatorNames() {
        listOf("", ".", "..", "../escape", "a/b", "a\\b", "bad\u0000name", "x".repeat(256), "字".repeat(86)).forEach { name ->
            assertFalse("should reject $name", WorkspaceMirror.isSafeName(name))
        }
        assertTrue(WorkspaceMirror.isSafeName("插件配置.json"))
    }

    @Test
    fun privateDirectoryCreatesOnlyInsideAnchorAndRejectsLinks() {
        val parent = Files.createTempDirectory("jiuli-private-root-test").toFile()
        try {
            val anchor = File(parent, "files").apply { mkdir() }
            val nested = File(anchor, "jiuli-runtime/ubuntu/root/jiuli")
            assertTrue(WorkspaceMirror.safePrivateDirectory(anchor, nested).isDirectory)
            val outside = File(parent, "files-backup/escape")
            runCatching { WorkspaceMirror.safePrivateDirectory(anchor, outside) }
                .onSuccess { throw AssertionError("sibling-prefix path must be rejected") }
            assertFalse(File(parent, "files-backup").exists())

            val external = File(parent, "external").apply { mkdir() }
            val link = File(anchor, "link")
            try {
                Files.createSymbolicLink(link.toPath(), external.toPath())
            } catch (failure: Exception) {
                org.junit.Assume.assumeNoException(failure)
            }
            runCatching { WorkspaceMirror.safePrivateDirectory(anchor, File(link, "created")) }
                .onSuccess { throw AssertionError("symbolic-link parent must be rejected") }
            assertFalse(File(external, "created").exists())
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test
    fun containmentUsesPathSegmentsAndCanonicalPaths() {
        val parent = Files.createTempDirectory("jiuli-workspace-test").toFile()
        try {
            val root = File(parent, "workspace").apply { mkdir() }
            val nested = File(root, "config/plugin.yaml")
            val siblingPrefix = File(parent, "workspace-backup/config.yaml")
            val traversal = File(root, "../outside/config.yaml")

            assertTrue(WorkspaceMirror.isWithinRoot(root, nested))
            assertFalse(WorkspaceMirror.isWithinRoot(root, siblingPrefix))
            assertFalse(WorkspaceMirror.isWithinRoot(root, traversal))
        } finally {
            parent.deleteRecursively()
        }
    }
}
