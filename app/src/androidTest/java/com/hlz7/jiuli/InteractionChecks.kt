package com.hlz7.jiuli

import android.app.Instrumentation
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.hlz7.jiuli.ui.OfflineBridge
import com.hlz7.jiuli.ui.offlineWeb
import com.hlz7.jiuli.runtime.TerminalOutputCursor
import com.hlz7.jiuli.runtime.TerminalState
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercise Android touch delivery to the real bundled surfaces, not only JS model APIs. */
class InteractionChecks(private val owner: Instrumentation) {
    private class Bridge(private val editor: Boolean) : OfflineBridge {
        val ready = CountDownLatch(1)
        val source = (0 until 5000).joinToString("\n") { "const entry$it = { value: $it, label: '双指缩放测试' };" }
        private val cursor = TerminalOutputCursor()
        private var output = TerminalState(sessionId = "fixture", transcript =
            (0 until 1000).joinToString("\r\n", postfix = "\r\n") { "终端历史 $it · 中文滚动与自由复制" } +
                "\u001b[31mERROR colored output\u001b[0m\r\n")
        @Volatile var resets = 0
        @Volatile var failure: String? = null
        var copied = ""
        @JavascriptInterface override fun initial(): String = JSONObject().put("dark", false).put("fontSize", 14)
            .put("name", "large-fixture.js").put("text", if (editor) source else "").toString()
        @JavascriptInterface fun ready(lines: Int, characters: Int) { ready.countDown() }
        @JavascriptInterface fun changed(text: String, lines: Int, characters: Int) {}
        @JavascriptInterface fun zoom(size: Int) {}
        @JavascriptInterface fun notice(text: String) {}
        @JavascriptInterface fun copy(text: String) { copied = text }
        @JavascriptInterface fun input(text: String) {}
        @JavascriptInterface fun resize(columns: Int, rows: Int) {}
        @JavascriptInterface override fun failure(message: String) { failure = message }
        @JavascriptInterface @Synchronized fun output(): String {
            val delta = cursor.read(output)
            if (delta.reset) resets++
            return JSONObject().put("reset", delta.reset).put("data", delta.data).put("more", delta.more).toString()
        }
        @Synchronized fun overflow() {
            val combined = output.transcript + ("high-volume-output-".repeat(4) + "\r\n").repeat(3000)
            val removed = (combined.length - 200_000).coerceAtLeast(0)
            output = output.copy(transcript = combined.takeLast(200_000), outputOffset = output.outputOffset + removed)
        }
    }
    fun run() {
        val host = owner.startActivitySync(android.content.Intent(owner.targetContext, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        var web: WebView? = null
        try {
            val bridge = Bridge(true)
            owner.runOnMainSync { web = offlineWeb(host, "editor", false, bridge); host.setContentView(web) }
            check(bridge.ready.await(25, TimeUnit.SECONDS))
            eval(web!!, "window.JiuLiEditor.command('search');'ok'")
            check(decoded(eval(web!!, "document.querySelector('.jl-search').textContent")).contains("全部替换"))
            check(eval(web!!, "document.querySelector('.jl-search').getBoundingClientRect().height").toDouble() < 200)
            eval(web!!, "document.querySelector('input[name=search]').value='entry';document.querySelector('input[name=search]').dispatchEvent(new Event('input',{bubbles:true}));window.JiuLiEditor.command('search');'ok'")
            eval(web!!, "document.querySelectorAll('.jl-search button')[2].click();'ok'")
            Thread.sleep(200)
            touch(web!!, pinch = true)
            Thread.sleep(250)
            check(eval(web!!, "window.JiuLiEditor.fontSize()").toInt() > 14) { "真实双指手势没有改变代码字号" }
            val editorScroll = "document.querySelector('.cm-scroller').scrollTop"
            eval(web!!, "$editorScroll=26000;'ok'")
            Thread.sleep(170)
            repeat(5) {
                touch(web!!, pinch = true, shrink = true)
                touch(web!!, pinch = true)
                val beforeScroll = eval(web!!, editorScroll).toDouble()
                touch(web!!, pinch = false)
                Thread.sleep(120)
                check(eval(web!!, editorScroll).toDouble() < beforeScroll) { "快速缩放后无法向上滚动" }
                check(eval(web!!, """
                    (() => {
                      const viewport = document.querySelector('.cm-scroller').getBoundingClientRect();
                      return [...document.querySelectorAll('.cm-line')].some(line => {
                        const rect = line.getBoundingClientRect();
                        return line.textContent.includes('const entry') && rect.bottom > viewport.top && rect.top < viewport.bottom;
                      }) && !document.querySelector('.cm-content').style.transform;
                    })()
                """.trimIndent()) == "true") { "快速缩放与滚动后当前视口没有代码正文" }
            }
            eval(web!!, """
                const editor = document.querySelector('.cm-scroller');
                const fingers = [40,120].map((x,i) => new Touch({identifier:i,target:editor,clientX:x,clientY:250}));
                editor.dispatchEvent(new TouchEvent('touchstart', {touches:fingers,bubbles:true,cancelable:false}));
                editor.dispatchEvent(new TouchEvent('touchmove', {touches:fingers,bubbles:true,cancelable:false}));
                editor.dispatchEvent(new TouchEvent('touchcancel', {touches:[],bubbles:true,cancelable:false}));
                'ok'
            """.trimIndent())
            check(bridge.failure == null) { "多次缩放后代码视图报错：${bridge.failure}" }
            check(decoded(eval(web!!, "window.JiuLiEditor.getText()")) == bridge.source) { "缩放修改了代码正文" }
            eval(web!!, "window.JiuLiEditor.command('undo');'ok'")
            check(decoded(eval(web!!, "window.JiuLiEditor.getText()")) == bridge.source) { "缩放污染了撤回记录" }
            val terminal = Bridge(false)
            owner.runOnMainSync { web!!.destroy(); web = offlineWeb(host, "terminal", false, terminal); host.setContentView(web) }
            val end = SystemClock.uptimeMillis() + 15_000
            while (eval(web!!, "window.JiuLiTerminal?window.JiuLiTerminal.viewport().bottom:0").toInt() < 800) {
                check(SystemClock.uptimeMillis() < end); Thread.sleep(100)
            }
            val before = JSONObject(decoded(eval(web!!, "JSON.stringify(window.JiuLiTerminal.viewport())")))
            touch(web!!, pinch = false)
            Thread.sleep(250)
            val after = JSONObject(decoded(eval(web!!, "JSON.stringify(window.JiuLiTerminal.viewport())")))
            check(after.getInt("top") < before.getInt("top")) { "手指下拉未滚到终端历史" }
            eval(web!!, "window.JiuLiTerminal.setFontSize(13);'ok'")
            Thread.sleep(100)
            val resized = JSONObject(decoded(eval(web!!, "JSON.stringify(window.JiuLiTerminal.viewport())")))
            check(resized.getInt("top") < resized.getInt("bottom")) { "调整字号跳回了最新输出" }
            terminal.overflow()
            val overflowDeadline = SystemClock.uptimeMillis() + 15_000
            while (JSONObject(decoded(eval(web!!, "JSON.stringify(window.JiuLiTerminal.viewport())"))).getInt("bottom") <
                resized.getInt("bottom") + 2000) {
                check(SystemClock.uptimeMillis() < overflowDeadline); Thread.sleep(100)
            }
            val overflowing = JSONObject(decoded(eval(web!!, "JSON.stringify(window.JiuLiTerminal.viewport())")))
            check(terminal.resets == 1) { "淘汰原生缓存前缀时重置了终端" }
            check(overflowing.getInt("top") == resized.getInt("top")) { "高输出把正在读取的终端视口拉回底部" }
            eval(web!!, "window.JiuLiTerminal.selectionMode(true);window.JiuLiTerminal.selectAll();window.JiuLiTerminal.copySelection();'ok'")
            check(terminal.copied.contains("终端历史 0") && terminal.copied.contains("终端历史 999")) { "选择复制没有包含完整缓冲区" }
        } finally { owner.runOnMainSync { web?.destroy(); host.finish() } }
    }
    private fun touch(web: WebView, pinch: Boolean, shrink: Boolean = false) {
        val origin = IntArray(2); var width = 0; var height = 0
        owner.runOnMainSync { web.getLocationOnScreen(origin); width = web.width; height = web.height }
        val cx = origin[0] + width / 2f; val cy = origin[1] + height / 2f
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, spread: Float, y: Float, count: Int) {
            val properties = Array(count) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coordinates = Array(count) { i -> MotionEvent.PointerCoords().apply {
                x = if (pinch) cx + if (i == 0) -spread else spread else cx
                this.y = y; pressure = 1f; size = .08f
            } }
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, properties, coordinates, 0, 0,
                1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(owner.uiAutomation.injectInputEvent(e, true)) } finally { e.recycle() }
        }
        val startY = if (pinch) cy else origin[1] + height * .24f
        fun spread(step: Int) = if (shrink) 165f - step * 10f else 45f + step * 10f
        event(MotionEvent.ACTION_DOWN, spread(0), startY, 1)
        if (pinch) event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), spread(0), cy, 2)
        for (i in 1..12) {
            event(MotionEvent.ACTION_MOVE, spread(i), if (pinch) cy else startY + height * .035f * i, if (pinch) 2 else 1)
            Thread.sleep(20)
        }
        if (pinch) event(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), spread(12), cy, 2)
        event(MotionEvent.ACTION_UP, spread(12), if (pinch) cy else startY + height * .42f, 1)
    }
    private fun eval(web: WebView, script: String): String {
        val done = CountDownLatch(1); var result = ""
        owner.runOnMainSync { web.evaluateJavascript(script) { result = it; done.countDown() } }
        check(done.await(15, TimeUnit.SECONDS)); return result
    }
    private fun decoded(value: String) = JSONArray("[$value]").getString(0)
}
