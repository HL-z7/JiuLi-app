package com.hlz7.jiuli.runtime

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.hlz7.jiuli.protocol.ProtocolConfig
import com.hlz7.jiuli.protocol.ProtocolKind
import com.hlz7.jiuli.protocol.ProtocolSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** The existing panel's authenticated API; redirects never carry a panel credential elsewhere. */
class PanelApi(private val config: ProtocolConfig) {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(90, TimeUnit.SECONDS).build()

    suspend fun call(path: String, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        ProtocolSecurity.validate(config)
        require(config.kind == ProtocolKind.ICQQ_WEB && path.startsWith("/api/")) { "请选择 icqq-web 管理连接" }
        val request = Request.Builder().url(config.baseUrl.trimEnd('/') + path)
        if (config.accessToken.isNotEmpty()) request.header("Authorization", "Bearer ${config.accessToken}")
        if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(request.build()).execute().use { response ->
            val source = response.body?.source() ?: error("面板返回空响应")
            require(!source.request(8L * 1024 * 1024 + 1)) { "面板响应超过 8 MiB" }
            val text = source.readUtf8()
            val result = runCatching { JSONObject(text) }.getOrNull()
            check(response.isSuccessful && result != null && !result.has("error") &&
                result.optBoolean("ok", result.optBoolean("success", true))) {
                LogRedactor.clean((result?.optString("error") ?: "HTTP ${response.code}").replace(config.accessToken.takeIf { it.isNotEmpty() } ?: "\u0000", "[已隐藏]"))
            }
            result
        }
    }
}

data class ManagedPlugin(val name: String, val git: Boolean, val recycled: Boolean = false, val storageId: String = name)
data class DatabasePage(val columns: List<String>, val rows: List<List<String>>, val total: Long = 0)
data class VersionEntry(val id: String, val name: String, val branch: String, val revision: String, val dirty: Boolean)

class LocalManagement(context: Context) {
    private val app = context.applicationContext
    private val runtime = RuntimeManager.get(app)
    private val files = RuntimeFiles(app)
    private val preferences = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
    private val trash get() = WorkspaceMirror.safePrivateDirectory(app.filesDir, File(app.filesDir, "plugin-trash"))
    private val checkpoints get() = File(app.filesDir, "version-checkpoints").apply { mkdirs() }

    private fun requireIdle() {
        check(!runtime.state.value.running && !runtime.state.value.busy &&
            !InteractiveTerminal.get(app).state.value.running) { "请先停止框架与交互终端" }
    }

    suspend fun plugins(): List<ManagedPlugin> = withContext(Dispatchers.IO) {
        val directory = files.resolve(listOf("plugins"))
        directory.listFiles().orEmpty().filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }.map {
            ManagedPlugin(it.name, File(it, ".git").exists())
        } + trash.listFiles().orEmpty().filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }.map {
            ManagedPlugin(it.name, File(it, ".git").exists(), true)
        }
    }

    suspend fun recycle(name: String, restore: Boolean) = withContext(Dispatchers.IO) {
        requireIdle()
        runtime.withStoppedFiles {
            require(WorkspaceMirror.isSafeName(name))
            val disabled = preferences.getStringSet("disabledSharedPlugins", emptySet()).orEmpty().toMutableSet()
            val local = files.resolve(listOf("plugins", name))
            val removed = File(trash, name)
            require(!Files.isSymbolicLink(removed.toPath()))
            val source = if (restore) removed else local
            val target = if (restore) local else removed
            check(source.isDirectory && !target.exists()) { "原目录不存在或目标同名目录已存在" }
            target.parentFile?.mkdirs()
            // Persist the tombstone first so an interrupted operation cannot resurrect a removed plugin.
            if (!restore) {
                disabled.add(name)
                check(preferences.edit().putStringSet("disabledSharedPlugins", disabled).commit())
            }
            Files.move(source.toPath(), target.toPath())
            if (restore) {
                disabled.remove(name)
                check(preferences.edit().putStringSet("disabledSharedPlugins", disabled).commit())
            }
        }
    }

    suspend fun installPlugin(url: String, name: String): String = withContext(Dispatchers.IO) {
        requireIdle()
        val parsed = URI(url)
        require(parsed.scheme == "https" && !parsed.host.isNullOrBlank() && parsed.userInfo == null &&
            parsed.query == null && parsed.fragment == null) { "仓库须使用不含凭据的 HTTPS 地址" }
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}"))) { "插件目录名只支持字母、数字、点、横线和下划线" }
        runtime.withStoppedFiles {
            val target = files.resolve(listOf("plugins", name))
            check(!target.exists()) { "插件目录已经存在" }
            val staging = ".jiuli-plugin-${java.util.UUID.randomUUID()}"
            val guestTemp = "/root/jiuli/plugins/$staging"
            val output = shell("set -e; mkdir -p /root/jiuli/plugins; git -c credential.helper= clone -- ${quote(url)} ${quote(guestTemp)}; " +
                "git -C ${quote(guestTemp)} fsck --no-dangling; git -C ${quote(guestTemp)} rev-parse HEAD; " +
                "mv -- ${quote(guestTemp)} ${quote("/root/jiuli/plugins/$name")}", 300)
            val disabled = preferences.getStringSet("disabledSharedPlugins", emptySet()).orEmpty() - name
            preferences.edit().putStringSet("disabledSharedPlugins", disabled).commit()
            output
        }
    }

    suspend fun versions(): List<VersionEntry> = withContext(Dispatchers.IO) {
        if (!runtime.state.value.installed) return@withContext emptyList()
        val roots = listOf("framework" to "JiuLi 框架") + plugins().filter { it.git && !it.recycled }.map { it.name to it.name }
        roots.map { (id, name) ->
            val path = guestPath(id)
            val output = shell("set -e; cd ${quote(path)}; git symbolic-ref --short HEAD 2>/dev/null || true; git rev-parse --short HEAD; git status --porcelain --untracked-files=no", 20)
            val lines = output.trim().lines()
            val detached = lines.firstOrNull()?.matches(Regex("[0-9a-f]{7,40}")) == true
            VersionEntry(id, name, if (detached) "detached" else lines.firstOrNull().orEmpty(),
                lines.getOrNull(if (detached) 0 else 1).orEmpty(), lines.size > if (detached) 1 else 2)
        }
    }

    suspend fun changeVersion(id: String, rollback: Boolean): String = withContext(Dispatchers.IO) {
        requireIdle()
        val path = guestPath(id)
        runtime.withStoppedFiles {
            val record = File(checkpoints, RuntimeFiles.hash(id) + ".txt")
            val clean = "test -z \"${'$'}(git status --porcelain --untracked-files=no)\" || { echo '有未提交的跟踪文件修改，已中止'; exit 1; }; "
            if (rollback) {
                check(record.isFile) { "尚无本机更新检查点" }
                val revision = record.readText().trim()
                require(revision.matches(Regex("[a-f0-9]{40,64}")))
                shell("set -e; cd ${quote(path)}; $clean git checkout --detach ${quote(revision)}", 120)
            } else {
                val previous = shell("cd ${quote(path)}; $clean git rev-parse HEAD", 30).trim()
                require(previous.matches(Regex("[a-f0-9]{40,64}"))) { previous }
                record.writeText(previous)
                val branch = if (id == "framework") "release" else shell("cd ${quote(path)}; git symbolic-ref --short HEAD 2>/dev/null || git symbolic-ref --short refs/remotes/origin/HEAD | sed 's@^origin/@@'", 20).trim()
                require(branch.matches(Regex("[A-Za-z0-9_./-]+")) && !branch.startsWith("-") && !branch.contains(".."))
                shell("set -e; cd ${quote(path)}; $clean git fetch origin ${quote(branch)}; git merge --ff-only FETCH_HEAD", 180)
            }.let { result ->
                // Installed packages belong to the chosen revision. No plugin install scripts run implicitly.
                if (id == "framework") shell("cd /root/jiuli && pnpm install --prod --ignore-scripts", 300)
                "$result\n完成。更新前提交保留，可从本机检查点回退。"
            }
        }
    }

    suspend fun databaseFiles(): List<String> = withContext(Dispatchers.IO) {
        val result = mutableListOf<String>()
        fun walk(file: File, path: List<String>, depth: Int) {
            if (depth > 12 || result.size >= 500 || Files.isSymbolicLink(file.toPath())) return
            if (file.isDirectory) {
                if (file.name !in setOf(".git", "node_modules")) file.listFiles().orEmpty().forEach { walk(it, path + it.name, depth + 1) }
            } else if (file.extension.lowercase() in setOf("db", "sqlite", "sqlite3")) result.add(path.joinToString("/"))
        }
        walk(files.resolve(emptyList()), emptyList(), 0)
        result.sorted()
    }

    suspend fun tables(path: String): List<String> = readDatabase(path, "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")
        .rows.map { it.first() }

    suspend fun browse(path: String, table: String, offset: Int): DatabasePage {
        require(table.isNotBlank() && table.length <= 255 && !table.contains('\u0000'))
        val quoted = "\"" + table.replace("\"", "\"\"") + "\""
        val count = readDatabase(path, "SELECT count(*) FROM $quoted").rows.firstOrNull()?.firstOrNull()?.toLongOrNull() ?: 0
        return readDatabase(path, "SELECT * FROM $quoted LIMIT 50 OFFSET ${offset.coerceIn(0, 1_000_000)}").copy(total = count)
    }

    suspend fun readDatabase(path: String, sql: String): DatabasePage = withContext(Dispatchers.IO) {
        requireIdle()
        require(Regex("(?is)^(SELECT|WITH|EXPLAIN)\\b").containsMatchIn(sql.trimStart())) { "只读查询仅允许 SELECT / WITH / EXPLAIN" }
        runtime.withStoppedFiles {
            SQLiteDatabase.openDatabase(database(path).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.execSQL("PRAGMA query_only=ON")
                db.rawQuery(sql, null).use { cursor ->
                    val rows = mutableListOf<List<String>>()
                    while (rows.size < 200 && cursor.moveToNext()) rows.add((0 until cursor.columnCount).map {
                        if (cursor.isNull(it)) "NULL" else if (cursor.getType(it) == android.database.Cursor.FIELD_TYPE_BLOB)
                            "[BLOB ${cursor.getBlob(it).size} B]" else cursor.getString(it).take(8192)
                    })
                    DatabasePage(cursor.columnNames.toList(), rows)
                }
            }
        }
    }

    suspend fun writeDatabase(path: String, sql: String): String = withContext(Dispatchers.IO) {
        requireIdle()
        require(sql.trimStart().substringBefore(' ').substringBefore('\n').uppercase() in setOf("INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "REPLACE")) {
            "写入仅允许 INSERT / UPDATE / DELETE / CREATE / DROP / ALTER / REPLACE 单条语句"
        }
        runtime.withStoppedFiles {
            val source = database(path)
            SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { cursor ->
                    if (cursor.moveToFirst()) check(cursor.getInt(0) == 0) { "数据库正被其他进程写入" }
                }
                val backup = File(app.filesDir, "database-backups/${RuntimeFiles.hash(path)}/${System.currentTimeMillis()}.db")
                backup.parentFile?.mkdirs()
                source.copyTo(backup)
                db.beginTransaction()
                try {
                    db.execSQL(sql)
                    val changed = db.rawQuery("SELECT changes()", null).use { it.moveToFirst(); it.getLong(0) }
                    db.setTransactionSuccessful()
                    "已提交，影响 $changed 行。写入前备份：${backup.name}"
                } finally { db.endTransaction() }
            }
        }
    }

    private fun database(path: String): File {
        val result = files.resolve(path.split('/'))
        require(result.isFile && result.extension.lowercase() in setOf("db", "sqlite", "sqlite3")) { "数据库文件无效" }
        return result
    }

    private fun guestPath(id: String): String {
        if (id == "framework") return "/root/jiuli"
        require(WorkspaceMirror.isSafeName(id))
        files.resolve(listOf("plugins", id))
        return "/root/jiuli/plugins/$id"
    }

    private suspend fun shell(script: String, seconds: Long): String = withContext(Dispatchers.IO) {
        val process = runtime.openShell("export GIT_TERMINAL_PROMPT=0; $script")
        val timer = java.util.Timer(true)
        timer.schedule(object : java.util.TimerTask() { override fun run() { process.destroy() } }, seconds * 1000)
        try {
            val text = StringBuilder()
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line ->
                if (text.length < 128 * 1024) text.appendLine(LogRedactor.clean(line))
            } }
            check(process.waitFor() == 0) { text.toString().takeLast(4000).ifBlank { "命令失败或超时" } }
            text.toString().takeLast(8000)
        } finally { timer.cancel(); if (process.isAlive) process.destroy() }
    }

    companion object {
        internal fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
    }
}
