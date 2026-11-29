package com.hlz7.jiuli

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.hlz7.jiuli.runtime.*
import com.hlz7.jiuli.ui.offlineWeb
import com.hlz7.jiuli.ui.OfflineBridge
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Runs against isolated local fixtures; never connects to a real QQ endpoint. */
class FeatureChecks(private val owner: Instrumentation) {
    private val testContext get() = owner.targetContext
    fun run() {
        val results = mutableListOf<String>()
        val checks = listOf<Pair<String, () -> Unit>>(
            "离线编辑器加载、格式化、撤回、搜索替换、保存和主题" to ::editor,
            "本机文件原子保存、冲突拒绝与备份" to ::fileEditing,
            "SQLite 只读防写、分页、修改及写前备份" to ::database,
            "真实 PTY 输入、持续工作目录和 Ctrl+C" to ::terminal,
            "阻塞子进程取消后及时释放操作锁" to ::cancelCommand,
            "背景图片尺寸探测后正常解码" to ::background,
            "存储统计跳过无权限目录且保留分类" to ::storage,
            "App 更新源与 NC 配置独立且密钥加密" to ::updateSettings,
            "框架 stdin 适配器在管道模式下接收输入" to ::frameworkStdin,
            "插件文档、Git 历史切换与多代回收站恢复" to ::pluginLifecycle,
            "终端会话密文、读取、篡改拒绝与删除" to ::terminalArchive,
            "框架启动后关闭输出管道不闪退" to ::frameworkStop,
            "真实触摸回滚、复制、代码双指缩放与中文替换" to { InteractionChecks(owner).run() },
            "忙碌残留恢复、真实锁等待取消与连续新建终端" to ::terminalRecovery,
            "取消阻塞 Git TLS 操作后及时释放运行锁" to ::cancelGit,
            "独立 AI 工具链、写入确认拒绝取消、工作区隔离与加密持久化" to { AiChecks(owner).run() },
        )
        checks.forEach { (name, test) ->
            try { test(); results += "PASS $name" }
            catch (failure: Throwable) { results += "FAIL $name: ${failure.stackTraceToString().take(4000)}" }
            owner.sendStatus(1, Bundle().apply { putString("stream", results.last()) })
        }
        owner.finish(if (results.all { it.startsWith("PASS") }) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", results.joinToString("\n")); putInt("passed", results.count { it.startsWith("PASS") }) })
    }

    private class Bridge : OfflineBridge {
        val ready = CountDownLatch(1)
        val formatted = CountDownLatch(1)
        val saved = CountDownLatch(1)
        var value = ""
        var error = ""
        @JavascriptInterface override fun initial() = """{"name":"fixture.json","text":"{\"a\":1,\"b\":[2,3]}","dark":false}"""
        @JavascriptInterface fun ready(lines: Int, characters: Int) { ready.countDown() }
        @JavascriptInterface fun changed(text: String, lines: Int, characters: Int) { value = text }
        @JavascriptInterface fun save(text: String) { value = text; saved.countDown() }
        @JavascriptInterface fun message(text: String) { error = text; formatted.countDown() }
        @JavascriptInterface fun copy(text: String) { value = text }
        @JavascriptInterface fun saved() {}
    }
    private fun editor() {
        val bridge = Bridge()
        var web: WebView? = null
        val host = owner.startActivitySync(android.content.Intent(testContext, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            owner.runOnMainSync {
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(host.window, true)
                web = offlineWeb(host, "editor", false, bridge)
                host.setContentView(web)
            }
            check(bridge.ready.await(25, TimeUnit.SECONDS)) { "CodeMirror 未就绪" }
            Thread.sleep(600)
            check(eval(web!!, "document.querySelector('.cm-content').getBoundingClientRect().height").toFloat() > 20)
            check(eval(web!!, "document.querySelector('#root').getBoundingClientRect().height").toFloat() > 300)
            val screenshot = owner.uiAutomation.takeScreenshot()
            check(screenshot != null) { "没有取得实际窗口截图" }
            val pixels = screenshot.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            val lineRect = JSONObject(decoded(eval(web!!, "JSON.stringify(document.querySelector('.cm-line').getBoundingClientRect().toJSON())")))
            val origin = IntArray(2)
            var viewWidth = 0
            owner.runOnMainSync { web!!.getLocationOnScreen(origin); viewWidth = web!!.width }
            val scale = viewWidth / eval(web!!, "window.innerWidth").toFloat()
            val top = (origin[1] + lineRect.getDouble("top") * scale).toInt().coerceIn(0, pixels.height - 1)
            val bottom = (top + maxOf(50, (lineRect.getDouble("height") * scale).toInt())).coerceAtMost(pixels.height)
            var ink = 0
            var paper = 0
            for (y in top until bottom) for (x in 0 until minOf(pixels.width, 900)) {
                val color = pixels.getPixel(x, y)
                if (android.graphics.Color.red(color) < 160 && android.graphics.Color.green(color) < 160) ink++
                if (android.graphics.Color.red(color) > 220 && android.graphics.Color.green(color) > 220) paper++
            }
            File(testContext.filesDir, "test-editor-visible.png").outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            check(ink > 80 && paper > 200) { "编辑器窗口没有可见代码：ink=$ink paper=$paper top=$top bottom=$bottom" }
            pixels.recycle(); screenshot.recycle()
            eval(web!!, "window.JiuLiEditor.command('format'); 'submitted'")
            check(bridge.formatted.await(15, TimeUnit.SECONDS) && bridge.error == "格式化完成，可撤回") { bridge.error }
            val formatted = decoded(eval(web!!, "window.JiuLiEditor.getText()"))
            check(formatted.contains("\n") && JSONObject(formatted).getInt("a") == 1)
            eval(web!!, "window.JiuLiEditor.command('undo'); 'done'")
            check(decoded(eval(web!!, "window.JiuLiEditor.getText()")) == """{"a":1,"b":[2,3]}""")
            eval(web!!, "window.JiuLiEditor.command('search'); 'done'")
            check(eval(web!!, "document.querySelectorAll('.cm-search input').length").toInt() >= 2)
            eval(web!!, "window.JiuLiEditor.setTheme(true); window.JiuLiEditor.command('save'); 'done'")
            check(bridge.saved.await(5, TimeUnit.SECONDS))
            check(bridge.value == """{"a":1,"b":[2,3]}""")
            check(decoded(eval(web!!, "document.body.style.background")).contains("40"))
        } finally { owner.runOnMainSync { web?.destroy(); host.finish() } }
    }
    private fun eval(web: WebView, script: String): String {
        val done = CountDownLatch(1)
        var result = ""
        owner.runOnMainSync { web.evaluateJavascript(script) { result = it; done.countDown() } }
        check(done.await(15, TimeUnit.SECONDS)) { "JavaScript 未返回" }
        return result
    }
    private fun decoded(value: String): String = JSONArray("[$value]").getString(0)

    private fun fileEditing(): Unit = runBlocking {
        val helper = RuntimeFiles(testContext)
        val name = ".jiuli-editor-test-${System.nanoTime()}.json"
        val file = helper.resolve(listOf(name))
        file.parentFile?.mkdirs()
        try {
            file.writeText("""{"original":true}""")
            val first = helper.read(listOf(name), false)
            helper.write(listOf(name), false, """{"edited":true}""", first.revision)
            check(file.readText() == """{"edited":true}""")
            check(runCatching { helper.write(listOf(name), false, "overwrite", first.revision) }.isFailure)
            val backup = File(testContext.filesDir, "file-backups/${RuntimeFiles.hash(name)}")
            check(backup.listFiles().orEmpty().any { it.readText() == first.text })
            backup.deleteRecursively()
        } finally { file.delete() }
    }

    private fun database(): Unit = runBlocking {
        val name = ".jiuli-database-test-${System.nanoTime()}.db"
        val file = RuntimeFiles(testContext).resolve(listOf(name))
        val helper = LocalManagement(testContext)
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use {
                it.execSQL("CREATE TABLE sample (id INTEGER PRIMARY KEY, text TEXT)")
                it.execSQL("INSERT INTO sample VALUES (1, 'original')")
            }
            check("sample" in helper.tables(name))
            check(helper.browse(name, "sample", 0).rows.first()[1] == "original")
            check(runCatching { helper.readDatabase(name, "DELETE FROM sample") }.isFailure)
            check(helper.browse(name, "sample", 0).total == 1L)
            helper.writeDatabase(name, "UPDATE sample SET text='edited' WHERE id=1")
            check(helper.browse(name, "sample", 0).rows.first()[1] == "edited")
            val backups = File(testContext.filesDir, "database-backups/${RuntimeFiles.hash(name)}")
            check(backups.listFiles().orEmpty().size == 1)
            helper.editDatabaseRow(name, "sample", JSONObject().put("id", 1), JSONObject().put("text", "bound ' value"))
            check(helper.browse(name, "sample", 0).rows.first()[1] == "bound ' value")
            helper.editDatabaseRow(name, "sample", JSONObject(), JSONObject().put("id", 2).put("text", "second"), true)
            check(runCatching { helper.editDatabaseRow(name, "sample", JSONObject().put("text", "second"),
                JSONObject().put("unknown", "bad")) }.isFailure)
            helper.editDatabaseRow(name, "sample", JSONObject().put("id", 3), JSONObject().put("id", 3).put("text", "second"), true)
            check(runCatching { helper.editDatabaseRow(name, "sample", JSONObject().put("text", "second"), null) }.isFailure)
            check(helper.browse(name, "sample", 0).total == 3L)
            val saved = helper.backupDatabase(name)
            helper.writeDatabase(name, "DELETE FROM sample")
            helper.restoreDatabase(name, saved)
            check(helper.browse(name, "sample", 0).total == 3L)
            check(helper.databaseInfo(name).contains("ok"))
            backups.deleteRecursively()
        } finally { listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() } }
    }
    private fun terminalArchive() {
        val history = TerminalHistory(testContext)
        val id = java.util.UUID.randomUUID().toString()
        val secret = "private-terminal-value-${System.nanoTime()}"
        try {
            history.save(TerminalRecord(id, 1, 2, "fixture $secret", 0))
            val file = File(testContext.filesDir, "terminal-history/$id.bin")
            check(!String(file.readBytes(), Charsets.ISO_8859_1).contains(secret))
            check(history.list().first { it.id == id }.transcript.contains(secret))
            val saved = file.readBytes()
            file.writeBytes(saved.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() })
            check(runCatching { history.list() }.isFailure) { "篡改密文未被拒绝" }
            file.writeBytes(saved)
        } finally { history.delete(id) }
        check(history.list().none { it.id == id })
    }
    private fun frameworkStop(): Unit = runBlocking {
        val runtime = RuntimeManager.get(testContext)
        check(!runtime.state.value.running && !InteractiveTerminal.get(testContext).state.value.running)
        kotlinx.coroutines.withTimeout(30_000) {
            val job = launch(kotlinx.coroutines.Dispatchers.IO) { runtime.start() }
            try {
                while (!runtime.state.value.running && job.isActive) delay(100)
                check(runtime.state.value.running) { runtime.state.value.error.orEmpty() }
                delay(200)
                runtime.stop()
                job.join()
                check(!runtime.state.value.running && !runtime.state.value.busy)
            } finally { runtime.stop(); job.cancelAndJoin() }
        }
    }
    private fun frameworkStdin() {
        val runtime = RuntimeManager.get(testContext)
        val name = ".jiuli-stdin-fixture-${System.nanoTime()}"
        val directory = File(runtime.frameworkDirectory(), name).apply { mkdirs() }
        val fixture = File(directory, "stdin-test.mjs")
        fixture.writeText("""
            import fs from 'node:fs/promises';
            globalThis.Bot={adapter:[],mkdir:p=>fs.mkdir(p,{recursive:true}),makeLog:()=>{},stat:{},
                em:(name,e)=>{if(name.startsWith('message.')){console.log('ROUNDTRIP:'+e.raw_message);process.exit(0)}},exit:()=>process.exit(5)};
            await import('../plugins/adapter/stdin.js');
            await Bot.adapter[0].load();
            if(!Bot.stdin)throw new Error('stdin adapter inactive');
            console.log('READY');
        """.trimIndent())
        val process = runtime.openShell("${frameworkEnvironment(512)}\ncd /root/jiuli/$name\nnode stdin-test.mjs")
        val timer = java.util.Timer(true)
        timer.schedule(object : java.util.TimerTask() { override fun run() { process.destroy() } }, 15000)
        try {
            val reader = process.inputStream.bufferedReader()
            val before = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: error("stdin 适配器未就绪：$before")
                if (line == "READY") break
                before.appendLine(line)
            }
            process.outputStream.write("#fixture-stdin\n".toByteArray()); process.outputStream.flush()
            check(reader.readText().contains("ROUNDTRIP:#fixture-stdin"))
            check(process.waitFor() == 0)
        } finally { process.destroy(); timer.cancel(); directory.deleteRecursively() }
    }
    private fun pluginLifecycle(): Unit = runBlocking {
        val runtime = RuntimeManager.get(testContext)
        val helper = LocalManagement(testContext)
        val name = "jiuli-fixture-${System.nanoTime()}"
        val directory = File(runtime.frameworkDirectory(), "plugins/$name").apply { mkdirs() }
        val marker = File(testContext.filesDir, "$name-outside").apply { writeText("keep") }
        val stagingName = ".jiuli-plugin-${java.util.UUID.randomUUID()}"
        val staging = File(directory.parentFile, stagingName)
        try {
            File(directory, "README.md").writeText("# Fixture\nfirst")
            File(directory, "docs").mkdirs()
            File(directory, "docs/guide.md").writeText("guide")
            fun shell(script: String): String {
                val process = runtime.openShell(script)
                val output = process.inputStream.bufferedReader().readText()
                check(process.waitFor() == 0) { output }
                return output
            }
            val path = "/root/jiuli/plugins/$name"
            shell("set -e; cd $path; git init; git add .; git -c user.name=Fixture -c user.email=fixture@invalid commit -m first; git tag v1; echo second >> README.md; git add .; git -c user.name=Fixture -c user.email=fixture@invalid commit -m second")
            check(helper.pluginDocuments(name) == listOf("README.md", "docs/guide.md"))
            check(runCatching { helper.readPluginDocument(name, "../outside.md") }.isFailure)
            check(helper.gitDetails(name).contains("second"))
            helper.checkoutVersion(name, "v1")
            check(!helper.readPluginDocument(name, "README.md").contains("second"))
            check(runCatching { helper.checkoutVersion(name, "--force") }.isFailure)
            helper.recycle(name, false)
            val first = helper.plugins().single { it.name == name && it.recycled }
            helper.recycle(name, true, first.storageId)
            check(directory.isDirectory)
            helper.recycle(name, false)
            val second = helper.plugins().single { it.name == name && it.recycled }
            check(first.storageId != second.storageId)
            android.system.Os.symlink(marker.path, File(testContext.filesDir, "plugin-trash/${second.storageId}/outside-link").path)
            helper.purgePlugins(setOf(second.storageId))
            check(marker.readText() == "keep")
            check(helper.plugins().none { it.name == name })
            directory.mkdirs()
            File(directory, "config").mkdirs()
            File(directory, "config/user.yaml").writeText("fixture: preserve")
            File(directory, "README.md").writeText("old source")
            staging.mkdirs(); File(staging, ".git").mkdirs()
            File(staging, "README.md").writeText("new source")
            android.system.Os.symlink(marker.path, File(staging, "config").path)
            runtime.withStoppedFiles {
                check(runCatching { helper.finishPluginInstall(name, stagingName, true) }.isFailure)
            }
            check(File(directory, "config/user.yaml").readText() == "fixture: preserve")
            File(staging, "config").delete()
            val archived = runtime.withStoppedFiles { helper.finishPluginInstall(name, stagingName, true) }
            check(archived != null)
            check(File(directory, "README.md").readText() == "new source")
            check(File(directory, "config/user.yaml").readText() == "fixture: preserve")
            check(File(testContext.filesDir, "plugin-trash/$archived/README.md").readText() == "old source")
        } finally {
            staging.deleteRecursively()
            directory.deleteRecursively()
            helper.plugins().filter { it.name == name && it.recycled }.forEach { helper.purgePlugins(setOf(it.storageId)) }
            marker.delete()
            testContext.getSharedPreferences("runtime", 0).let { prefs ->
                prefs.edit().putStringSet("disabledSharedPlugins", prefs.getStringSet("disabledSharedPlugins", emptySet()).orEmpty() - name).commit()
            }
            File(testContext.filesDir, "version-checkpoints/${RuntimeFiles.hash(name)}.txt").delete()
        }
    }

    private fun terminal() {
        val helper = InteractiveTerminal.get(testContext)
        check(RuntimeManager.get(testContext).state.value.installed) { "此验证需要已安装的模拟器环境" }
        try {
            helper.clear(); helper.resize(47, 18); helper.start()
            await { (!helper.state.value.opening && helper.state.value.transcript.contains("❯")) || helper.state.value.error != null }
            check(helper.state.value.error == null) { helper.state.value.error.orEmpty() }
            helper.write("stty size\r")
            await { helper.state.value.transcript.lineSequence().any { it.trim() == "18 47" } }
            helper.write("cd /tmp; read -p 'JIULI_PROMPT>' answer; printf 'RESULT:%s\\n' \"${'$'}answer\"\r")
            await { helper.state.value.transcript.contains("JIULI_PROMPT>") }
            helper.write("interactive-ok\r")
            await { helper.state.value.transcript.contains("RESULT:interactive-ok") }
            helper.write("pwd\r")
            await { helper.state.value.transcript.contains("/tmp") }
            helper.write("sleep 30\r")
            Thread.sleep(300)
            helper.write("\u0003")
            helper.write("printf 'CTRL_OK\\n'\r")
            await { helper.state.value.transcript.lineSequence().any { it.trim() == "CTRL_OK" } }
        } finally { helper.stop(); await(timeoutSeconds = 90) { !helper.state.value.running && !helper.state.value.closing } }
    }
    private fun terminalRecovery(): Unit = runBlocking {
        val runtime = RuntimeManager.get(testContext)
        val terminal = InteractiveTerminal.get(testContext)
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        var holder: kotlinx.coroutines.Job? = null
        val field = runtime.javaClass.getDeclaredField("mutable").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val mutable = field.get(runtime) as kotlinx.coroutines.flow.MutableStateFlow<RuntimeState>
        check(!runtime.state.value.busy && !runtime.state.value.running)
        try {
            // Reproduce the reported UI flag after a cancelled service: there is no actual operation lock.
            mutable.value = mutable.value.copy(busy = true)
            terminal.start()
            await { !terminal.state.value.opening && terminal.state.value.transcript.contains("❯") }
            terminal.write("printf 'RECOVERED_BUSY\\n'\r")
            await { terminal.state.value.transcript.contains("RECOVERED_BUSY\r\n") }
            check(!runtime.state.value.busy)
            terminal.stop(); await(timeoutSeconds = 90) { !terminal.state.value.running && !terminal.state.value.closing }
            val locked = kotlinx.coroutines.CompletableDeferred<Unit>()
            holder = launch(kotlinx.coroutines.Dispatchers.IO) {
                runtime.withStoppedFiles { locked.complete(Unit); release.await() }
            }
            locked.await()
            terminal.start(); delay(200)
            check(terminal.state.value.opening) { "真实文件操作未完成时不应绕过锁" }
            terminal.stop(); await(timeoutSeconds = 90) { !terminal.state.value.running && !terminal.state.value.closing }
            release.complete(Unit); holder.join()
            repeat(3) {
                terminal.start()
                await { !terminal.state.value.opening && terminal.state.value.transcript.contains("❯") }
                terminal.stop(); await(timeoutSeconds = 90) { !terminal.state.value.running && !terminal.state.value.closing }
                delay(1100)
            }
        } finally {
            release.complete(Unit); holder?.cancelAndJoin()
            terminal.stop()
            await(timeoutSeconds = 90) { !terminal.state.value.running && !terminal.state.value.closing }
            if (mutable.value.busy) mutable.value = mutable.value.copy(busy = false)
        }
    }
    private fun cancelCommand(): Unit = runBlocking {
        val manager = RuntimeManager.get(testContext)
        withTimeout(10_000) {
            val task = launch(kotlinx.coroutines.Dispatchers.IO) { manager.command("sleep 30") }
            delay(600)
            task.cancelAndJoin()
            check(!manager.state.value.busy) { "取消后文件操作锁未释放" }
        }
    }
    private fun cancelGit(): Unit = runBlocking {
        val runtime = RuntimeManager.get(testContext)
        val local = LocalManagement(testContext)
        val name = "git-cancel-fixture-${System.nanoTime()}"
        val directory = RuntimeFiles(testContext).resolve(listOf("plugins", name)).apply { mkdirs() }
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            var socket: java.net.Socket? = null
            var job: kotlinx.coroutines.Job? = null
            val accepted = async(kotlinx.coroutines.Dispatchers.IO) { server.accept() }
            try {
                val path = "/root/jiuli/plugins/$name"
                val prepare = runtime.openShell("set -e; git -C $path init; git -C $path remote add origin https://127.0.0.1:${server.localPort}/fixture.git")
                val output = prepare.inputStream.bufferedReader().readText()
                check(prepare.waitFor() == 0) { output }
                val operation = launch(kotlinx.coroutines.Dispatchers.IO) { local.gitDetails(name, fetch = true) }
                job = operation
                withTimeout(8000) { socket = accepted.await() }
                // The peer intentionally never completes TLS; only cancelling the operation should unblock Git.
                withTimeout(8000) { operation.cancelAndJoin() }
                check(!runtime.state.value.busy) { "Git 取消后运行锁仍然忙碌" }
            } finally {
                socket?.close(); server.close()
                job?.cancelAndJoin(); accepted.cancelAndJoin()
                directory.deleteRecursively()
            }
        }
    }
    private fun background() {
        val file = File(testContext.cacheDir, "crop-reader-test.png")
        val bitmap = android.graphics.Bitmap.createBitmap(120, 80, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.MAGENTA)
        try {
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            val decoded = com.hlz7.jiuli.ui.decodeBackground(testContext, android.net.Uri.fromFile(file))
            check(decoded.width == 120 && decoded.height == 80)
            decoded.recycle()
        } finally { bitmap.recycle(); file.delete() }
    }
    private fun storage(): Unit = runBlocking {
        val denied = File(testContext.cacheDir, "storage-denied-fixture").apply { mkdirs() }
        File(denied, "fixture").writeText("test")
        try {
            android.system.Os.chmod(denied.path, 0)
            val storage = AppStorage(testContext)
            val snapshot = storage.inspect()
            check(snapshot.second.size >= 8 && snapshot.first > 0)
            check(snapshot.second.any { it.id == "media" })
            check(storage.skippedEntries > 0) { "未记录无权限目录" }
        } finally { android.system.Os.chmod(denied.path, 448); denied.deleteRecursively() }
    }
    private fun updateSettings() {
        val ncName = "fixture-nc-source"
        val updateName = "fixture-update-source"
        try {
            val nc = SourcePreferences(testContext, ncName, "test/nc")
            val update = SourcePreferences(testContext, updateName, "test/app")
            nc.save(ProtocolSource(repository = "test/nc", token = "fixture-nc-secret"))
            update.save(ProtocolSource(repository = "test/app", proxy = "https://proxy.invalid/{encodedUrl}", token = "fixture-update-secret"))
            check(nc.load().repository == "test/nc" && nc.load().token == "fixture-nc-secret")
            check(update.load().repository == "test/app" && update.load().token == "fixture-update-secret")
            check(!testContext.getSharedPreferences(updateName, 0).all.values.joinToString().contains("fixture-update-secret"))
        } finally {
            testContext.getSharedPreferences(ncName, 0).edit().clear().commit()
            testContext.getSharedPreferences(updateName, 0).edit().clear().commit()
        }
    }
    // Shared SAF export may outlive shell shutdown; match the App's 90-second close/sync budget.
    // Prompt, PTY IO and operation cancellation checks retain their short independent timeouts.
    private fun await(timeoutSeconds: Long = 20, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        while (!condition()) { check(System.nanoTime() < end) { "等待验证条件超时" }; Thread.sleep(100) }
    }
}
