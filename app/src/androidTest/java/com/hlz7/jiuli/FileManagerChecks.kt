package com.hlz7.jiuli

import android.app.Instrumentation
import android.system.Os
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.UUID

class FileManagerChecks(private val owner: Instrumentation) {
    fun run() = runBlocking {
        val context = owner.targetContext
        val repository = RuntimeFiles(context)
        val manager = RuntimeFileManager(context)
        val root = repository.resolve(emptyList())
        root.mkdirs(); repository.resolve(listOf("data")).mkdirs()
        val anchor = listOf("data", "file-manager-test-${UUID.randomUUID()}")
        manager.create(anchor.dropLast(1), anchor.last(), false, true)
        try {
            manager.create(anchor, "one", false, true)
            manager.create(anchor, "destination", false, true)
            manager.create(anchor + "one", "value.txt", false, false)
            val first = repository.read(anchor + listOf("one", "value.txt"), false)
            repository.write(anchor + listOf("one", "value.txt"), false, "独立文件管理验证", first.revision)
            check(runCatching { manager.rename(anchor + "one", "destination", false) }.isFailure) { "重命名不能覆盖同名目标" }
            manager.rename(anchor + "one", "renamed", false)
            manager.pin(anchor + "renamed", false)
            check(manager.pinned(anchor + "renamed", false))
            check(runCatching { manager.move(anchor + "renamed", anchor + listOf("renamed", "child"), false) }.isFailure)
            manager.copy(anchor + "renamed", anchor + "destination", false)
            check(repository.read(anchor + listOf("destination", "renamed", "value.txt"), false).text == "独立文件管理验证")
            manager.move(anchor + listOf("destination", "renamed", "value.txt"), anchor + "destination", false)
            check(repository.read(anchor + listOf("destination", "value.txt"), false).text == "独立文件管理验证")
            manager.create(anchor + "renamed", "empty", false, true)
            val compressed = listOf(anchor + "renamed", anchor + listOf("destination", "value.txt"))
            manager.compress(compressed, anchor, "backup", false)
            check(runCatching { manager.compress(compressed, anchor, "backup", false) }.isFailure)
            val archive = anchor + "backup.zip"
            manager.extract(archive, "unpacked", false)
            check(repository.read(anchor + listOf("unpacked", "renamed", "value.txt"), false).text == "独立文件管理验证")
            check(repository.read(anchor + listOf("unpacked", "destination", "value.txt"), false).text == "独立文件管理验证")
            check(repository.resolve(anchor + listOf("unpacked", "renamed", "empty")).isDirectory)
            check(runCatching { manager.extract(archive, "unpacked", false) }.isFailure)
            manager.delete(anchor + "unpacked", false)
            check(!repository.resolve(anchor + "unpacked").exists() &&
                manager.recycled().none { it.path == anchor + "unpacked" })
            manager.recycle(anchor + "renamed", false)
            val recycled = manager.recycled().single { it.path == anchor + "renamed" }
            check(!repository.resolve(anchor + "renamed").exists())
            manager.restore(recycled)
            check(repository.resolve(anchor + "renamed").isDirectory)
            manager.recycle(anchor + listOf("destination", "value.txt"), false)
            manager.purge(manager.recycled().single { it.path == anchor + listOf("destination", "value.txt") })
            check(manager.recycled().none { it.path == anchor + listOf("destination", "value.txt") })
            check(runCatching { manager.recycle(listOf("plugins"), false) }.isFailure) { "固定根目录必须受保护" }
            check(runCatching { manager.delete(listOf("data"), false) }.isFailure)
            check(runCatching { manager.rename(anchor + "renamed", "../escape", false) }.isFailure)
            val outside = File(context.filesDir, "file-manager-outside-${UUID.randomUUID()}").apply { writeText("outside") }
            val link = repository.resolve(anchor + listOf("renamed", "link"))
            try {
                Os.symlink(outside.absolutePath, link.absolutePath)
                manager.create(anchor, "link-check", false, true)
                check(runCatching { manager.copy(anchor + "renamed", anchor + "link-check", false) }.isFailure)
                check(outside.readText() == "outside")
                check(!repository.resolve(anchor + listOf("link-check", "renamed")).exists())
            } finally { Files.deleteIfExists(link.toPath()); outside.delete() }
            val error = runCatching { LocalManagement(context).installPlugin("https://invalid.example/test.git", "fixture") }.exceptionOrNull()
            check(error?.message?.contains("运行环境") == true) { "未安装环境时必须明确说明原因：${error?.message}" }
        } finally {
            manager.recycle(anchor, false)
            manager.purge(manager.recycled().single { it.path == anchor })
        }
    }
}
