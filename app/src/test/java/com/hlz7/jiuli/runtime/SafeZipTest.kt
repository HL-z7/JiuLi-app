package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SafeZipTest {
    private fun archive(file: File, name: String) {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(name)); zip.write("payload".toByteArray()); zip.closeEntry()
        }
    }
    @Test fun extractsNestedFilesWithoutChangingBytes() {
        val directory = Files.createTempDirectory("jiuli-zip").toFile()
        try {
            val zip = File(directory, "payload.zip")
            archive(zip, "package/napcat.mjs")
            SafeZip.extract(zip, File(directory, "target"))
            assertEquals("payload", File(directory, "target/package/napcat.mjs").readText())
        } finally { directory.deleteRecursively() }
    }
    @Test fun rejectsTraversalAndWindowsAndAbsolutePaths() {
        val directory = Files.createTempDirectory("jiuli-zip").toFile()
        try {
            listOf("../escaped", "/outside", "C:/outside", "a\\..\\escaped", "ok/../../escaped").forEachIndexed { n, name ->
                val zip = File(directory, "$n.zip")
                archive(zip, name)
                assertThrows(IllegalArgumentException::class.java) { SafeZip.extract(zip, File(directory, "target$n")) }
            }
            assertFalse(File(directory, "escaped").exists())
        } finally { directory.deleteRecursively() }
    }
    @Test fun stopsExtractionWhenCancelled() {
        val directory = Files.createTempDirectory("jiuli-zip").toFile()
        try {
            val zip = File(directory, "payload.zip")
            archive(zip, "payload")
            assertThrows(java.util.concurrent.CancellationException::class.java) {
                SafeZip.extract(zip, File(directory, "target")) { throw java.util.concurrent.CancellationException() }
            }
        } finally { directory.deleteRecursively() }
    }
}
