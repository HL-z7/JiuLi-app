package com.hlz7.jiuli

import android.app.Instrumentation
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import com.hlz7.jiuli.runtime.RuntimeDocumentsAccess
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.RuntimeFiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import java.util.UUID

class RuntimeDocumentsChecks(private val owner: Instrumentation) {
    fun run(live: Boolean = false) = runBlocking {
        val app = owner.targetContext
        val runtime = RuntimeManager.get(app)
        val files = RuntimeFiles(app)
        val access = RuntimeDocumentsAccess(app)
        check(access.rootDocument == null) { "请使用未启用系统文件入口的测试设备" }
        val resolver = app.contentResolver
        val authority = access.authority
        val roots = DocumentsContract.buildRootsUri(authority)
        val project = runtime.frameworkDirectory()
        val fixture = File(project, "saf-fixture-${UUID.randomUUID()}")
        val outside = File(app.cacheDir, "${fixture.name}-outside")
        val link = File(fixture, "link-to-cache")
        fun read(documentId: String) = resolver.openFileDescriptor(
            DocumentsContract.buildDocumentUri(authority, documentId), "r",
        )?.let { ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { source -> source.readText() } }

        var process: Job? = null
        check(fixture.mkdirs() && outside.mkdir())
        try {
            if (live) {
                check(File(project, "package.json").readText().contains("jiuli-live-file-fixture"))
                process = launch(Dispatchers.IO) { runtime.start(importShared = false) }
                withTimeout(15_000) { runtime.state.first { it.running } }
            }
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
            val path = listOf(fixture.name, "value.txt")
            val old = files.read(path, false)
            files.write(path, false, "in-app save", old.revision)
            check(sample.readText() == "in-app save")
            check(runCatching { files.write(path, false, "stale", old.revision) }.isFailure)
            val writable = requireNotNull(resolver.openFileDescriptor(target, "wt"))
            ParcelFileDescriptor.AutoCloseOutputStream(writable).use { out ->
                out.write("saved through the external document".toByteArray())
                out.flush()
                check(sample.readText() == "in-app save") { "外部编辑器关闭前不应截断原文件" }
                check(runCatching { resolver.openFileDescriptor(target, "rw")?.close() }.isFailure)
                check(runCatching { runBlocking { RuntimeManager.get(app).withStoppedFiles {} } }.isFailure)
            }
            withTimeout(8_000) { while (sample.readText() != "saved through the external document") delay(25) }
            val share = files.entry(path, false).uri
            val viaShare = requireNotNull(resolver.openFileDescriptor(share, "wt"))
            ParcelFileDescriptor.AutoCloseOutputStream(viaShare).use { out ->
                out.write("external conflicting save".toByteArray())
                sample.writeText("framework changed file")
            }
            withTimeout(8_000) {
                while (fixture.listFiles().orEmpty().none { it.name.startsWith("编辑冲突-") &&
                        it.readText() == "external conflicting save" }) delay(25)
            }
            check(sample.readText() == "framework changed file")
            if (live) check(runtime.state.value.running)
            access.setEnabled(false)
            check(resolver.query(roots, null, null, null, null)?.use { it.count } == 0)
            access.setEnabled(true)
            check(access.rootDocument != root && runCatching { read("$folder/value.txt") }.isFailure)
        } finally {
            if (process != null) {
                runtime.stop(force = true)
                process.cancelAndJoin()
            }
            access.setEnabled(false)
            Files.deleteIfExists(link.toPath())
            fixture.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
