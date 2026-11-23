package com.hlz7.jiuli.runtime

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class SafeTarTest {
    @Test fun extractsRegularFileInsideRoot() {
        val temp = Files.createTempDirectory("jiuli-safe-tar").toFile()
        try {
            val archive = File(temp, "rootfs.tar.gz")
            GZIPOutputStream(archive.outputStream()).use { gzip ->
                TarArchiveOutputStream(gzip).use { tar ->
                    val data = "contained".toByteArray()
                    tar.putArchiveEntry(TarArchiveEntry("etc/example").apply { size = data.size.toLong(); mode = 0b110100100 })
                    tar.write(data); tar.closeArchiveEntry(); tar.finish()
                }
            }
            val root = File(temp, "rootfs")
            SafeTar.extractGzip(archive, root)
            assertTrue(File(root, "etc/example").readText() == "contained")
        } finally { temp.deleteRecursively() }
    }

    @Test fun materializesContainedHardLinkAsCopy() {
        val temp = Files.createTempDirectory("jiuli-safe-hardlink").toFile()
        try {
            val archive = File(temp, "rootfs.tar.gz")
            GZIPOutputStream(archive.outputStream()).use { gzip ->
                TarArchiveOutputStream(gzip).use { tar ->
                    val data = "contained".toByteArray()
                    tar.putArchiveEntry(TarArchiveEntry("etc/example").apply { size = data.size.toLong() })
                    tar.write(data); tar.closeArchiveEntry()
                    tar.putArchiveEntry(TarArchiveEntry("etc/copy", org.apache.commons.compress.archivers.tar.TarConstants.LF_LINK).apply {
                        linkName = "etc/example"
                    })
                    tar.closeArchiveEntry(); tar.finish()
                }
            }
            val root = File(temp, "rootfs")
            SafeTar.extractGzip(archive, root)
            assertTrue(File(root, "etc/example").readText() == "contained")
            assertTrue(File(root, "etc/copy").readText() == "contained")
        } finally { temp.deleteRecursively() }
    }

    @Test fun refusesParentTraversal() {
        val temp = Files.createTempDirectory("jiuli-tar-slip").toFile()
        try {
            val archive = File(temp, "bad.tar.gz")
            GZIPOutputStream(archive.outputStream()).use { gzip ->
                TarArchiveOutputStream(gzip).use { tar ->
                    val data = "escape".toByteArray()
                    tar.putArchiveEntry(TarArchiveEntry("../../outside").apply { size = data.size.toLong() })
                    tar.write(data); tar.closeArchiveEntry(); tar.finish()
                }
            }
            assertThrows(IllegalArgumentException::class.java) { SafeTar.extractGzip(archive, File(temp, "stage")) }
            assertFalse(File(temp.parentFile, "outside").exists())
        } finally { temp.deleteRecursively() }
    }
}
