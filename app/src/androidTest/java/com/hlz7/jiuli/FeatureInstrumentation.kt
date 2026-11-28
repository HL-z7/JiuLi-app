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
            backups.deleteRecursively()
        } finally { listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() } }
    }

    private fun terminal() {
        val helper = InteractiveTerminal.get(testContext)
        check(RuntimeManager.get(testContext).state.value.installed) { "此验证需要已安装的模拟器环境" }
        try {
            helper.clear(); helper.start()
            await { helper.state.value.transcript.contains("#") || helper.state.value.error != null }
            check(helper.state.value.error == null) { helper.state.value.error.orEmpty() }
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
        } finally { helper.stop(); await { !helper.state.value.running } }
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
    private fun await(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) { check(System.nanoTime() < end) { "等待验证条件超时" }; Thread.sleep(100) }
    }
}
