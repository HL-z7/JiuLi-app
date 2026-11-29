package com.hlz7.jiuli

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import com.hlz7.jiuli.runtime.RuntimeFiles
import com.hlz7.jiuli.ui.EditorActivity
import org.json.JSONArray
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Capture the production editor activity with an isolated long document. */
class EditorPreviewChecks(private val owner: Instrumentation) {
    fun run() {
        val parts = listOf("data", "ui-preview-${UUID.randomUUID()}", "交互验证.js")
        val file = RuntimeFiles(owner.targetContext).resolve(parts)
        var activity: Activity? = null
        var problem: Throwable? = null
        try {
            file.parentFile!!.mkdirs()
            file.writeText((0 until 4800).joinToString("\n") { "const entry$it = { value: $it, text: '中文查找与双指缩放' };" })
            activity = owner.startActivitySync(Intent(owner.targetContext, EditorActivity::class.java)
                .putStringArrayListExtra("path", ArrayList(parts)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val field = EditorActivity::class.java.getDeclaredField("web").apply { isAccessible = true }
            var web: WebView? = null
            val deadline = System.currentTimeMillis() + 20_000
            while (web == null) {
                owner.runOnMainSync { web = field.get(activity) as? WebView }
                check(System.currentTimeMillis() < deadline)
                Thread.sleep(100)
            }
            val selected = web!!
            fun eval(code: String): String {
                val done = CountDownLatch(1); var value = ""
                owner.runOnMainSync { selected.evaluateJavascript(code) { value = it; done.countDown() } }
                check(done.await(10, TimeUnit.SECONDS)); return value
            }
            while (eval("typeof window.JiuLiEditor") != "\"object\"") {
                check(System.currentTimeMillis() < deadline); Thread.sleep(100)
            }
            eval("window.JiuLiEditor.command('search');'ok'")
            Thread.sleep(400)
            owner.runOnMainSync {
                owner.targetContext.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .hideSoftInputFromWindow(selected.windowToken, 0)
            }
            Thread.sleep(400)
            val text = JSONArray("[${eval("document.querySelector('.jl-search').textContent")}]").getString(0)
            check(text.contains("全部替换"))
            val bitmap = owner.uiAutomation.takeScreenshot() ?: error("没有取得编辑器窗口")
            File(owner.targetContext.filesDir, "editor-chinese-v08.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        } catch (failure: Throwable) {
            problem = failure
        } finally {
            owner.runOnMainSync { activity?.finish() }
            file.parentFile?.deleteRecursively()
        }
        owner.finish(if (problem == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", problem?.stackTraceToString()?.take(3000) ?: "Production editor 4800-line Chinese search panel screenshot passed")
        })
    }
}
