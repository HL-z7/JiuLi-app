package com.hlz7.jiuli

import android.app.Instrumentation
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import com.hlz7.jiuli.runtime.RuntimeDocumentsAccess
import com.hlz7.jiuli.runtime.RuntimeManager
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking

class RuntimeDocumentsChecks(private val owner: Instrumentation) {
    fun run() {
        val app = owner.targetContext
        val access = RuntimeDocumentsAccess(app)
        check(access.rootDocument == null) { "请使用未启用系统文件入口的测试设备" }
        val resolver = app.contentResolver
        val authority = access.authority
        val roots = DocumentsContract.buildRootsUri(authority)
        val fixture = File(RuntimeManager.get(app).frameworkDirectory(), "saf-fixture-${UUID.randomUUID()}")
        val outside = File(app.cacheDir, "${fixture.name}-outside")
        val link = File(fixture, "link-to-cache")
        fun read(documentId: String) = resolver.openFileDescriptor(
            DocumentsContract.buildDocumentUri(authority, documentId), "r",
        )?.let { ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { source -> source.readText() } }

        check(fixture.mkdirs() && outside.mkdir())
        try {
            val sample = File(fixture, "value.txt")
            sample.writeText("live file")
            File(outside, "outside.txt").writeText("unrelated private file")
            Os.symlink(outside.absolutePath, link.absolutePath)
            check(resolver.query(roots, null, null, null, null)?.use { it.count } == 0)
            access.setEnabled(true)
            val root = requireNotNull(access.rootDocument)
            check(resolver.query(roots, null, null, null, null)?.use { it.count } == 1)
            val folder = "$root/${fixture.name}"
            val result = resolver.query(DocumentsContract.buildChildDocumentsUri(authority, folder),
                arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            check(result == listOf("value.txt")) { "系统入口只应公布普通文件：$result" }
            check(read("$folder/value.txt") == "live file")
            sample.writeText("updated live file")
            check(read("$folder/value.txt") == "updated live file")
            check(runCatching { read("$folder/link-to-cache/outside.txt") }.isFailure)
            check(runCatching { read("$folder/../${outside.name}/outside.txt") }.isFailure)
            val target = DocumentsContract.buildDocumentUri(authority, "$folder/value.txt")
            val writable = requireNotNull(resolver.openFileDescriptor(target, "wt"))
            ParcelFileDescriptor.AutoCloseOutputStream(writable).use { out ->
                out.write("saved through the external document".toByteArray())
                out.flush()
                check(runCatching { resolver.openFileDescriptor(target, "rw")?.close() }.isFailure)
                check(runCatching { runBlocking { RuntimeManager.get(app).withStoppedFiles {} } }.isFailure)
            }
            owner.waitForIdleSync()
            runBlocking { RuntimeManager.get(app).withStoppedFiles {} }
            check(sample.readText() == "saved through the external document")
            access.setEnabled(false)
            check(resolver.query(roots, null, null, null, null)?.use { it.count } == 0)
            access.setEnabled(true)
            check(access.rootDocument != root && runCatching { read("$folder/value.txt") }.isFailure)
        } finally {
            access.setEnabled(false)
            Files.deleteIfExists(link.toPath())
            fixture.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
