package com.hlz7.jiuli

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.ai.AiPermission
import com.hlz7.jiuli.ui.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AdvancedChecks(private val owner: Instrumentation) {
    fun run() {
        val results = mutableListOf<String>()
        val checks = listOf<Pair<String, () -> Unit>>(
            "日志终端显示持久化与更新已读标记" to { DisplayUpdateChecks(owner).run() },
            "未读计数、去重、账号隔离与sq3数据库" to { UnreadChecks(owner).run() },
            "文件新建、重命名、移动、复制、置顶与回收站安全" to { FileManagerChecks(owner).run() },
            "独立AI文件、搜索替换、命令任务、备份及加密持久化" to { AiChecks(owner).run(useFramework = false) },
            "超过16轮工具处理、完全控制、只读与渠道权限隔离" to { AiPowerChecks(owner).run() },
            "暖纸主题、原生Markdown表格与紧凑输入框" to ::preview,
            "终端滚动复制与编辑器真实双指缩放回归" to {
                val preferences = AppearancePreferences(owner.targetContext)
                val previous = preferences.state.value
                preferences.update(previous.copy(design = ThemeDesign.WARM, theme = ThemeMode.LIGHT, glassEnabled = false, splashEnabled = false))
                try { InteractionChecks(owner).run() } finally { preferences.update(previous) }
            },
        )
        checks.forEach { (name, action) ->
            try { action(); results.add("PASS $name") }
            catch (failure: Throwable) { results.add("FAIL $name: ${failure.stackTraceToString().take(5000)}") }
            owner.sendStatus(1, Bundle().apply { putString("stream", results.last()) })
        }
        owner.finish(if (results.all { it.startsWith("PASS") }) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putInt("passed", results.count { it.startsWith("PASS") }); putString("stream", results.joinToString("\n")) })
    }
    private fun preview() {
        val preferences = AppearancePreferences(owner.targetContext)
        val previous = preferences.state.value
        val appearance = Appearance(theme = ThemeMode.LIGHT, design = ThemeDesign.WARM, accentArgb = 0xFF0878C1, glassEnabled = false, reduceMotion = true, splashEnabled = false)
        preferences.update(appearance)
        val activity = owner.startActivitySync(Intent(owner.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            val ready = CountDownLatch(1)
            owner.runOnMainSync {
                activity.setContent {
                    JiuLiTheme(appearance) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                                WorkspaceHeader("Markdown 渲染验证", "暖纸主题 · 独立助手")
                                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                                    MarkdownContent("# 运行状态\n\n| 项 | 当前值 |\n|---|---|\n| running | `false` |\n| busy | **true** |\n\n## 建议\n\n- [x] 读取日志\n- 检查共享目录\n\n> 写入前确认版本，原内容会备份。\n\n```kotlin\nval answer = 42\nprintln(answer)\n```", {}, 14)
                                }
                                Box(Modifier.semantics { contentDescription = "compact-composer" }) {
                                    AiComposer("", {}, "独立工作区", AiPermission.FULL, false, true, {}, {}, {}, {}, {}, {}, {}, {})
                                }
                            }
                        }
                    }
                    LaunchedEffect(Unit) { ready.countDown() }
                }
            }
            check(ready.await(8, TimeUnit.SECONDS))
            owner.waitForIdleSync()
            val rootDeadline = android.os.SystemClock.uptimeMillis() + 8000
            var root = owner.uiAutomation.rootInActiveWindow
            while (root == null || root.packageName?.toString() != owner.targetContext.packageName) {
                check(android.os.SystemClock.uptimeMillis() < rootDeadline) { "界面尚未进入前台或设备已锁屏" }
                Thread.sleep(100)
                root = owner.uiAutomation.rootInActiveWindow
            }
            val texts = mutableListOf<String>()
            var composer: android.view.accessibility.AccessibilityNodeInfo? = null
            fun walk(node: android.view.accessibility.AccessibilityNodeInfo) {
                node.text?.toString()?.let(texts::add)
                if (node.contentDescription?.toString() == "compact-composer") composer = node
                repeat(node.childCount) { node.getChild(it)?.let(::walk) }
            }
            walk(root)
            check(texts.any { it == "running" } && texts.any { it == "false" } && texts.none { it.contains("|---|") }) { "表格或行内代码仍按原始MD显示：$texts" }
            val bounds = android.graphics.Rect()
            composer?.getBoundsInScreen(bounds)
            check(bounds.height() in 1..(110 * owner.targetContext.resources.displayMetrics.density).toInt()) { "输入框仍然过高：$bounds" }
            val screenshot = owner.uiAutomation.takeScreenshot() ?: error("截图失败")
            File(owner.targetContext.filesDir, "v10-markdown-warm.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            screenshot.recycle()
        } finally { owner.runOnMainSync { activity.finish() }; preferences.update(previous) }
    }
}
