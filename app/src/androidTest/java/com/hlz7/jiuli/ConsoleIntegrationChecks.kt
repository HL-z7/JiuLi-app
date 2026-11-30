package com.hlz7.jiuli

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.hlz7.jiuli.ai.*
import com.hlz7.jiuli.protocol.*
import com.hlz7.jiuli.runtime.*
import com.hlz7.jiuli.ui.*
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class ConsoleIntegrationChecks(private val owner: Instrumentation) {
    fun run() {
        try {
            runBlocking {
                val context = owner.targetContext
                val bootstrap = OkHttpClient().newCall(Request.Builder().url("http://10.0.2.2:18110/_fixture/config").build()).execute().use {
                    check(it.isSuccessful); JSONObject(it.body!!.string())
                }
                check(bootstrap.getString("selfId") == "900001")
                val connection = ProtocolConfig(ProtocolKind.ICQQ_WEB, bootstrap.getString("baseUrl"), accessToken = bootstrap.getString("token"),
                    allowLanHttp = true, selfId = "900001")
                val panel = PanelApi(connection)
                val plugins = panel.call("/api/plugins-config/list").getJSONArray("plugins")
                check((0 until plugins.length()).any { plugins.getJSONObject(it).getString("name") == "fixture-config" })
                val original = panel.call("/api/plugins-config/fixture-config").getJSONObject("data")
                try {
                    panel.call("/api/plugins-config/fixture-config", JSONObject().put("nested.count", 7))
                    check(panel.call("/api/plugins-config/fixture-config").getJSONObject("data").getJSONObject("nested").getInt("count") == 7)
                } finally { panel.call("/api/plugins-config/fixture-config", flattenConfig(original)) }
                check(panel.call("/api/bot-config/files").getJSONArray("files").length() > 0)
                check(panel.call("/api/sandbox/rules").getJSONArray("plugins").length() > 0)
                check(panel.call("/api/sandbox/match", JSONObject().put("text", "#fixture hello")).getJSONArray("matches").length() > 0)
                val result = panel.call("/api/sandbox/run", JSONObject().put("chatType", "group").put("groupId", "10000000").put("userId", "80000000")
                    .put("nickname", "隔离验证").put("groupName", "隔离验证群").put("message", "#fixture hello").put("segments", JSONArray()))
                check(result.getJSONArray("captured").length() > 0)
                val settings = AiSettings(endpoint = "http://10.0.2.2:18110/fixture-ai/v1", model = "fixture-chat", auth = AiAuth.NONE, allowLanHttp = true)
                val request = JSONArray().put(JSONObject().put("role", "user").put("content", "请展示本机验证状态"))
                val transport = AiTransport()
                val response = transport.complete(settings, request, JSONArray(), onText = {})
                val messages = JSONArray(request.toString()).put(response)
                val summary = AiUsage.summarize(messages)
                check(summary.input == 2000L && summary.output == 160L && summary.cacheRate == 90.0 && summary.tokensPerSecond != null)
                val providers = listOf(AiProvider("fixture-main", "本机验证接口", settings, transport.models(settings)),
                    AiProvider("fixture-second", "备用验证接口", settings.copy(model = "fixture-reasoning"), listOf("fixture-chat", "fixture-reasoning")))
                val session = AiSession(id = "console-fixture", workspace = "independent", title = "隔离验证会话", messages = messages.toString())
                AiStore(context).save(AiArchive(settings = settings, sessions = listOf(session), selected = session.id, providers = providers, activeProvider = providers.first().id))
                ProtocolSecurity.save(context, listOf(connection))
                val repository = RuntimeFiles(context)
                repository.resolve(listOf("plugins")).mkdirs()
                repository.resolve(listOf("plugins", "fixture-doc")).mkdirs()
                repository.resolve(listOf("plugins", "fixture-doc", "README.md")).writeText("# 验证插件\n\n| 能力 | 状态 |\n|---|---|\n| Markdown 表格 | **正常** |\n\n> 原内容保留备份\n\n```kotlin\nval enabled = true\n```")
                repository.resolve(listOf("plugins", "fixture-doc", "config.json")).writeText("""{"enabled":true,"message":"隔离验证"}""")
                repository.resolve(listOf("data")).mkdirs()
                val database = repository.resolve(listOf("data", "fixture.sqlite"))
                android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use {
                    it.execSQL("CREATE TABLE IF NOT EXISTS notes(id INTEGER PRIMARY KEY, content TEXT)")
                    it.execSQL("INSERT OR REPLACE INTO notes(id,content) VALUES(1,'isolated fixture')")
                }
                AppearancePreferences(context).update(Appearance(design = ThemeDesign.WARM, theme = ThemeMode.LIGHT, splashEnabled = false, reduceMotion = true))
            }
            owner.finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "PASS actual panel config read/write, file tree, sandbox rule/match/captured routes; fake AI SSE cached usage and encrypted provider state. Seeded isolated UI fixtures only.") })
        } catch (failure: Throwable) {
            owner.finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", failure.stackTraceToString().take(6000)) })
        }
    }
}
