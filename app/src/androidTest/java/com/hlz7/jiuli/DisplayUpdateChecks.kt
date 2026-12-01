package com.hlz7.jiuli

import android.app.Instrumentation
import android.content.Context
import com.hlz7.jiuli.runtime.*
import com.hlz7.jiuli.ui.ConsolePreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DisplayUpdateChecks(private val owner: Instrumentation) {
    fun run() = runBlocking {
        val context = owner.targetContext
        val console = ConsolePreferences.get(context)
        val settings = context.getSharedPreferences("console-display", Context.MODE_PRIVATE)
        val old = console.style.value
        try {
            console.logSize(19)
            console.terminalSize(23)
            console.logColor(0xFF17212F)
            console.terminalColor(0xFF251942)
            check(settings.getInt("logSize", 0) == 19 && settings.getInt("terminalSize", 0) == 23)
            check(settings.getLong("logColor", 0) == 0xFF17212F && settings.getLong("terminalColor", 0) == 0xFF251942)
        } finally {
            console.logSize(old.logSize)
            console.terminalSize(old.terminalSize ?: 14)
            console.logColor(old.logColor)
            console.terminalColor(old.terminalColor)
        }

        val noticeName = "update-notice-test"
        val notices = context.getSharedPreferences(noticeName, Context.MODE_PRIVATE)
        notices.edit().clear().commit()
        try {
            var available = "v900.1.0"
            val lookup: suspend (ProtocolSource) -> List<SourceRelease> = {
                listOf(SourceRelease(available, "", "", false,
                    listOf(ReleaseAsset(10, "JiuLi.apk", 1, "", "", ""))))
            }
            val updates = AppUpdates(context, lookup, noticeName, noticeName)
            updates.setAutoInstall(true)
            updates.reset()
            check(updates.state.value.autoInstall && updates.claimInstaller() == null)
            val restored = AppUpdates(context, lookup, noticeName, noticeName)
            check(restored.state.value.autoInstall)
            restored.setAutoInstall(false)
            check(!AppUpdates(context, lookup, noticeName, noticeName).state.value.autoInstall)
            suspend fun checkVersion(agent: AppUpdates): AppUpdateState {
                agent.check()
                return withTimeout(5000) { agent.state.first { !it.busy } }
            }
            check(checkVersion(updates).unread)
            updates.onUpdatePage(true)
            updates.onUpdatePage(false)
            check(!updates.state.value.unread)
            check(!checkVersion(AppUpdates(context, lookup, noticeName)).unread)
            available = "v900.2.0"
            check(checkVersion(updates).unread)
            available = "v900.3.0"
            updates.onUpdatePage(true)
            check(!checkVersion(updates).unread)
            updates.onUpdatePage(false)
            check(!checkVersion(AppUpdates(context, lookup, noticeName)).unread)
        } finally { notices.edit().clear().commit() }
    }
}
