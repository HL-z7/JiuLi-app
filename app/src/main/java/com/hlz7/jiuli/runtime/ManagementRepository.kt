package com.hlz7.jiuli.runtime

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.hlz7.jiuli.protocol.ProtocolConfig
import com.hlz7.jiuli.protocol.ProtocolKind
import com.hlz7.jiuli.protocol.ProtocolSecurity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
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
class PanelApi private constructor(private val config: ProtocolConfig?, private val local: LocalFrameworkBridge?) {
    constructor(config: ProtocolConfig) : this(config, null)
    companion object { fun local(context: Context) = PanelApi(null, LocalFrameworkBridge(context)) }
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(90, TimeUnit.SECONDS).build()

    suspend fun call(path: String, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        if (local != null) return@withContext local.call(path, body)
        val config = config ?: error("连接不存在")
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
            val metadata = File(trash, "${it.name}.metadata.json")
            val name = if (metadata.isFile && !Files.isSymbolicLink(metadata.toPath()) && metadata.length() <= 4096) runCatching {
                JSONObject(metadata.readText()).getString("name").also { name -> require(WorkspaceMirror.isSafeName(name)) }
            }.getOrDefault(it.name) else it.name
            ManagedPlugin(name, File(it, ".git").exists(), true, it.name)
        }
    }

    suspend fun recycle(name: String, restore: Boolean, storageId: String? = null) = withContext(Dispatchers.IO) {
        requireIdle()
        runtime.withStoppedFiles {
            require(WorkspaceMirror.isSafeName(name))
            val disabled = preferences.getStringSet("disabledSharedPlugins", emptySet()).orEmpty().toMutableSet()
            val local = files.resolve(listOf("plugins", name))
            val id = if (restore) storageId ?: name else "$name--${System.currentTimeMillis()}-${java.util.UUID.randomUUID()}"
            require(WorkspaceMirror.isSafeName(id))
            val removed = File(trash, id)
            val metadata = File(trash, "$id.metadata.json")
            require(!Files.isSymbolicLink(metadata.toPath()))
            if (restore && metadata.isFile) {
                require(metadata.length() <= 4096 && JSONObject(metadata.readText()).optString("name") == name) { "回收站元数据不匹配" }
            } else if (restore) require(id == name) { "回收站元数据缺失" }
            require(!Files.isSymbolicLink(removed.toPath()))
            val source = if (restore) removed else local
            val target = if (restore) local else removed
            check(source.isDirectory && !target.exists()) { "原目录不存在或目标同名目录已存在" }
            target.parentFile?.mkdirs()
            // Persist the tombstone first so an interrupted operation cannot resurrect a removed plugin.
            if (!restore) {
                disabled.add(name)
                check(preferences.edit().putStringSet("disabledSharedPlugins", disabled).commit())
                metadata.writeText(JSONObject().put("name", name).put("removedAt", System.currentTimeMillis()).toString())
            }
            Files.move(source.toPath(), target.toPath())
            if (restore) {
                metadata.delete()
                disabled.remove(name)
                check(preferences.edit().putStringSet("disabledSharedPlugins", disabled).commit())
            }
        }
    }

    suspend fun installPlugin(url: String, name: String, ref: String = "", replaceExisting: Boolean = false,
                              credentials: PluginGitCredentials? = null, proxy: String? = null): String = withContext(Dispatchers.IO) {
        check(runtime.state.value.installed) { "尚未安装本机运行环境，请先前往环境页完成安装；安装插件无需启动框架。" }
        requireIdle()
        val parsed = URI(url)
        require(parsed.scheme == "https" && !parsed.host.isNullOrBlank() && parsed.userInfo == null &&
            parsed.query == null && parsed.fragment == null) { "仓库须使用不含凭据的 HTTPS 地址" }
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}"))) { "插件目录名只支持字母、数字、点、横线和下划线" }
        val proxyUrl = when {
            credentials != null -> {
                require(proxy.isNullOrBlank()) { "私库安装请选择直连" }
                null
            }
            proxy == null -> GitHubDownloadProxy(app).route(url, git = true)
            proxy.isBlank() -> null
            else -> requireNotNull(githubProxyRoute(url, proxy, git = true)) {
                "Git 克隆代理须支持 GitHub HTTPS 仓库，并使用无查询参数的代理地址"
            }
        }
        runtime.withStoppedFiles {
            val target = files.resolve(listOf("plugins", name))
            check(!target.exists() || replaceExisting) {
                "plugins/$name 已存在。Git 仓库请使用版本管理更新；共享副本可能没有 .git，可勾选「保留旧目录并重新安装」。"
            }
            val staging = ".jiuli-plugin-${java.util.UUID.randomUUID()}"
            val guestTemp = "/root/jiuli/plugins/$staging"
            if (ref.isNotBlank()) validateRef(ref)
            val checkout = if (ref.isBlank()) "" else "git -C ${quote(guestTemp)} checkout --detach \"${'$'}(git -C ${quote(guestTemp)} rev-parse --verify --end-of-options ${quote("$ref^{commit}")})\"; "
            files.resolve(listOf("plugins", staging))
            val clone = "git -c credential.helper= -c http.followRedirects=false clone"
            val create = "set -e; mkdir -p /root/jiuli/plugins; "
            try {
                val result = if (proxyUrl != null) {
                    val fastClone = "git -c credential.helper= -c http.followRedirects=false " +
                        "-c http.lowSpeedLimit=1024 -c http.lowSpeedTime=15 clone"
                    try {
                        shell("$create echo 'GitHub 仓库使用下载加速'; $fastClone -- ${quote(proxyUrl)} ${quote(guestTemp)}",
                            if (proxy == null) 45 else 300)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) {
                        if (proxy != null) throw failure
                        removePluginStaging(staging)
                        shell("$create echo '代理连接失败，改用 GitHub 直连'; $clone -- ${quote(url)} ${quote(guestTemp)}", 300)
                    }
                } else shell("set -e; ${credentials?.script(url).orEmpty()}mkdir -p /root/jiuli/plugins; " +
                    "$clone -- ${quote(url)} ${quote(guestTemp)}", 300, credentials?.input(),
                    credentials?.let { secret -> { value: String -> secret.redact(value) } })
                val output = result + "\n" + shell(
                    "set -e; git -C ${quote(guestTemp)} remote set-url origin ${quote(url)}; " +
                    checkout + "git -C ${quote(guestTemp)} fsck --no-dangling; git -C ${quote(guestTemp)} rev-parse HEAD", 60)
                val archived = finishPluginInstall(name, staging, replaceExisting)
                val disabled = preferences.getStringSet("disabledSharedPlugins", emptySet()).orEmpty() - name
                preferences.edit().putStringSet("disabledSharedPlugins", disabled).commit()
                output + if (archived == null) "\n插件安装完成。" else "\n插件安装完成。原目录完整保留在回收站：$archived；config、data 和顶层配置已保留。"
            } finally { removePluginStaging(staging) }
        }
    }

    /** Called under the runtime operation lock. Do not move the current installation before a clone succeeds. */
    internal fun finishPluginInstall(name: String, staging: String, replace: Boolean): String? {
        require(WorkspaceMirror.isSafeName(name) && staging.matches(Regex("\\.jiuli-plugin-[a-f0-9-]{36}")))
        val current = files.resolve(listOf("plugins", name))
        val candidate = files.resolve(listOf("plugins", staging))
        check(candidate.isDirectory && File(candidate, ".git").exists()) { "新下载的插件不是完整 Git 仓库" }
        var archive: File? = null
        var metadata: File? = null
        if (current.exists()) {
            check(replace && current.isDirectory) { "目标目录已存在，请先确认是否重新安装" }
            for (entryName in listOf("config", "data", ".env", "config.yaml", "config.yml", "config.json")) {
                val source = File(current, entryName)
                if (!source.exists() || Files.isSymbolicLink(source.toPath())) continue
                Files.walkFileTree(source.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    private fun destination(path: java.nio.file.Path) = files.resolve(listOf("plugins", staging, entryName) +
                        source.toPath().relativize(path).map { it.toString() }.filter { it.isNotEmpty() })
                    override fun preVisitDirectory(dir: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        destination(dir).mkdirs(); return java.nio.file.FileVisitResult.CONTINUE
                    }
                    override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        if (!attrs.isSymbolicLink) {
                            val to = destination(file); to.parentFile?.mkdirs()
                            Files.copy(file, to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                        }
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                })
            }
            archive = File(trash, "$name--${System.currentTimeMillis()}-${java.util.UUID.randomUUID()}")
            metadata = File(trash, "${archive.name}.metadata.json")
            metadata.writeText(JSONObject().put("name", name).put("removedAt", System.currentTimeMillis()).toString())
            Files.move(current.toPath(), archive.toPath())
        }
        try { Files.move(candidate.toPath(), current.toPath()) }
        catch (failure: Exception) {
            if (archive != null && !current.exists()) { Files.move(archive.toPath(), current.toPath()); metadata?.delete() }
            throw failure
        }
        return archive?.name
    }

    private fun removePluginStaging(staging: String) {
        require(staging.matches(Regex("\\.jiuli-plugin-[a-f0-9-]{36}")))
        val directory = files.resolve(listOf("plugins", staging))
        if (!directory.exists()) return
        Files.walkFileTree(directory.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                Files.delete(file); return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: java.nio.file.Path, failure: java.io.IOException?): java.nio.file.FileVisitResult {
                if (failure != null) throw failure
                Files.delete(dir); return java.nio.file.FileVisitResult.CONTINUE
            }
        })
    }

    suspend fun pluginDocuments(name: String): List<String> = withContext(Dispatchers.IO) {
        val directory = pluginDirectory(name)
        val result = mutableListOf<String>()
        fun walk(entry: File, prefix: String, depth: Int) {
            if (depth > 5 || result.size >= 100 || Files.isSymbolicLink(entry.toPath())) return
            if (entry.isDirectory) {
                if (entry.name !in setOf(".git", "node_modules")) entry.listFiles().orEmpty().sortedBy { it.name }
                    .forEach { walk(it, if (prefix.isBlank()) it.name else "$prefix/${it.name}", depth + 1) }
            } else if (entry.extension.lowercase() == "md") result.add(prefix)
        }
        directory.listFiles().orEmpty().forEach { walk(it, it.name, 0) }
        result.sortedWith(compareBy<String> { !it.equals("README.md", true) }.thenBy { it })
    }

    suspend fun configurationFiles(): List<String> = withContext(Dispatchers.IO) {
        val root = files.resolve(emptyList())
        val found = mutableListOf<String>()
        fun scan(current: File, depth: Int) {
            if (depth > 7 || found.size >= 2000 || Files.isSymbolicLink(current.toPath())) return
            if (current.isDirectory) {
                if (current.name !in setOf(".git", "node_modules", "logs", "temp")) current.listFiles().orEmpty().forEach { scan(it, depth + 1) }
            } else if (current.extension.lowercase() in setOf("json", "yaml", "yml", "toml", "ini", "conf") || current.name == ".env")
                found.add(current.relativeTo(root).invariantSeparatorsPath)
        }
        listOf("config", "plugins").forEach { scan(files.resolve(listOf(it)), 0) }
        found.sorted()
    }

    suspend fun readPluginDocument(name: String, path: String): String = withContext(Dispatchers.IO) {
        require(path in pluginDocuments(name)) { "文档不存在或路径不允许" }
        val document = files.resolve(listOf("plugins", name) + path.split('/'))
        require(document.length() <= 2 * 1024 * 1024) { "文档超过 2 MiB，请在文件编辑器查看" }
        document.readText()
    }

    suspend fun purgePlugins(names: Set<String>) = withContext(Dispatchers.IO) {
        require(names.isNotEmpty())
        runtime.withStoppedFiles {
            val root = trash.toPath().toAbsolutePath().normalize()
            val targets = names.map { name ->
                require(WorkspaceMirror.isSafeName(name))
                root.resolve(name).normalize().also { require(it.parent == root && !Files.isSymbolicLink(it) && Files.isDirectory(it)) }
            }
            targets.forEach { target ->
                // Walk without FOLLOW_LINKS: a plugin cannot use a symlink to delete files outside the bin.
                Files.walkFileTree(target, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        Files.delete(file); return java.nio.file.FileVisitResult.CONTINUE
                    }
                    override fun postVisitDirectory(dir: java.nio.file.Path, error: java.io.IOException?): java.nio.file.FileVisitResult {
                        if (error != null) throw error
                        Files.delete(dir); return java.nio.file.FileVisitResult.CONTINUE
                    }
                })
                Files.deleteIfExists(root.resolve("${target.fileName}.metadata.json"))
            }
            // Keep tombstones: old shared copies must never resurrect a permanently removed plugin.
        }
    }

    private fun pluginDirectory(name: String): File {
        require(WorkspaceMirror.isSafeName(name))
        return files.resolve(listOf("plugins", name)).also { require(it.isDirectory) }
    }

    suspend fun gitDetails(id: String, fetch: Boolean = false): String = withContext(Dispatchers.IO) {
        val script = "set -e; cd ${quote(guestPath(id))}; " +
            (if (fetch) "git fetch --tags origin; " else "") +
            "printf '\\n=== 分支与标签 ===\\n'; git for-each-ref --sort=-creatordate --count=80 --format='%(refname:short) %(objectname:short) %(subject)' refs/heads refs/remotes refs/tags; " +
            "printf '\\n=== 最近 50 条提交 ===\\n'; git log -50 --date=short --format='%h %ad %s'; " +
            "printf '\\n=== 本地修改 ===\\n'; git status --short; git diff --stat; git diff --no-ext-diff --unified=2 -- . ':!pnpm-lock.yaml'"
        if (fetch) runtime.withStoppedFiles { shell(script, 120) } else shell(script, 30)
    }
    suspend fun versionReferences(id: String): List<String> = withContext(Dispatchers.IO) {
        shell("set -e; cd ${quote(guestPath(id))}; git for-each-ref --sort=-creatordate --count=80 --format='%(refname:short)' refs/heads refs/remotes refs/tags", 30)
            .lineSequence().map(String::trim).filter(String::isNotBlank).toList()
    }
    suspend fun repositoryHistory(id: String, fetch: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        if (fetch) runtime.withStoppedFiles { shell("cd ${quote(guestPath(id))}; git fetch --tags origin", 120) }
        val output = shell("set -e; cd ${quote(guestPath(id))}; git symbolic-ref --short HEAD 2>/dev/null || true; printf '\\036'; git log -60 --date=iso-strict --format='%H%x09%an%x09%ad%x09%s'; printf '\\036'; git status --short; printf '\\036'; git diff --no-ext-diff --stat; git diff --no-ext-diff --unified=2", 40, outputLimit = 128 * 1024)
        val sections = output.split('\u001e')
        JSONObject().put("branch", sections.first().trim()).put("tags", JSONArray(versionReferences(id)))
            .put("status", sections.getOrNull(2).orEmpty()).put("diff", sections.getOrNull(3).orEmpty())
            .put("logs", JSONArray().apply { sections.getOrNull(1).orEmpty().lineSequence().filter(String::isNotBlank).forEach { line ->
                val parts = line.split('\t', limit = 4)
                if (parts.size == 4) put(JSONObject().put("hash", parts[0]).put("author", parts[1]).put("date", parts[2]).put("subject", parts[3]))
            } })
    }

    suspend fun checkoutVersion(id: String, ref: String): String = withContext(Dispatchers.IO) {
        validateRef(ref)
        runtime.withStoppedFiles {
            val path = quote(guestPath(id))
            val previous = shell("set -e; cd $path; test -z \"${'$'}(git status --porcelain --untracked-files=no)\" || { echo '存在本地修改，请先在终端提交或暂存'; exit 1; }; git rev-parse HEAD", 20).trim()
            require(previous.matches(Regex("[a-f0-9]{40,64}")))
            val resolved = shell("cd $path; git rev-parse --verify --end-of-options ${quote("$ref^{commit}")}", 20).trim()
            require(resolved.matches(Regex("[a-f0-9]{40,64}")))
            File(checkpoints, RuntimeFiles.hash(id) + ".txt").writeText(previous)
            val branch = ref.removePrefix("origin/")
            val output = shell("set -e; cd $path; if git show-ref --verify --quiet ${quote("refs/heads/$branch")}; then git checkout ${quote(branch)}; elif git show-ref --verify --quiet ${quote("refs/remotes/origin/$branch")}; then git checkout --track ${quote("origin/$branch")}; else git checkout --detach ${quote(resolved)}; fi", 60)
            if (id == "framework") shell("cd /root/jiuli && pnpm install --prod --ignore-scripts", 300)
            "$output\n已切换到 $resolved；原提交已保存为检查点。"
        }
    }

    private fun validateRef(ref: String) {
        require(ref.length in 1..200 && !ref.startsWith('-') && !ref.contains("..") &&
            ref.matches(Regex("[A-Za-z0-9_./-]+"))) { "请输入有效的分支、标签或提交哈希" }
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
                if (id == "framework") updateFrameworkBranch(path, clean, branch)
                else shell("set -e; cd ${quote(path)}; $clean git fetch origin ${quote(branch)}; git merge --ff-only FETCH_HEAD", 180)
            }.let { result ->
                // Installed packages belong to the chosen revision. No plugin install scripts run implicitly.
                if (id == "framework") shell("cd /root/jiuli && pnpm install --prod --ignore-scripts", 300)
                "$result\n完成。更新前提交保留，可从本机检查点回退。"
            }
        }
    }

    private suspend fun updateFrameworkBranch(path: String, clean: String, branch: String): String {
        val prefix = "set -e; cd ${quote(path)}; $clean"
        val ref = "refs/heads/$branch"
        val origin = shell("${prefix}git remote get-url origin", 15).trim()
        val route = runCatching { FrameworkUpdateProxy(app).route(origin) }.getOrNull()
        var proxyUsed = false
        if (route != null) {
            try {
                // A proxy can speed up the pack download, but GitHub's direct HTTPS ref
                // provides the expected commit. Never merge a ref chosen by the proxy.
                val expected = try { GitHubSources.frameworkReleaseHead() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    shell("${prefix}GIT_TERMINAL_PROMPT=0 git ls-remote --exit-code origin ${quote(ref)}", 18)
                        .trim().substringBefore('\t')
                }
                require(expected.matches(Regex("[a-f0-9]{40,64}"))) { "无法验证 GitHub release 提交" }
                shell("${prefix}GIT_TERMINAL_PROMPT=0 GIT_ASKPASS=/bin/false git -c credential.helper= -c http.extraHeader= " +
                    "-c http.followRedirects=false -c fetch.fsckObjects=true fetch --no-tags ${quote(route)} ${quote(ref)}", 120)
                val actual = shell("${prefix}git rev-parse FETCH_HEAD", 15).trim()
                check(actual == expected) { "代理返回的提交与 GitHub 不一致" }
                proxyUsed = true
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* Re-fetch from the original remote before merging. */ }
        }
        if (!proxyUsed) shell("${prefix}git fetch origin ${quote(branch)}", 180)
        val result = shell("${prefix}git merge --ff-only FETCH_HEAD", 60)
        return (if (proxyUsed) "已通过代理下载并核对 GitHub 提交。\n"
            else if (route != null) "代理不可用或提交校验失败，已通过源站更新。\n" else "") + result
    }

    suspend fun databaseFiles(): List<String> = withContext(Dispatchers.IO) {
        val result = mutableListOf<String>()
        fun walk(file: File, path: List<String>, depth: Int) {
            if (depth > 12 || result.size >= 500 || Files.isSymbolicLink(file.toPath())) return
            if (file.isDirectory) {
                if (file.name !in setOf(".git", "node_modules")) file.listFiles().orEmpty().forEach { walk(it, path + it.name, depth + 1) }
            } else if (file.extension.lowercase() in setOf("db", "sqlite", "sqlite3", "sq3")) result.add(path.joinToString("/"))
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
                val backup = backupFile(path)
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

    private fun backupFile(path: String): File = File(app.filesDir,
        "database-backups/${RuntimeFiles.hash(path)}/${System.currentTimeMillis()}-${java.util.UUID.randomUUID()}.db")
        .also { it.parentFile?.mkdirs() }

    suspend fun databaseInfo(path: String): String = withContext(Dispatchers.IO) {
        runtime.withStoppedFiles {
            SQLiteDatabase.openDatabase(database(path).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                buildString {
                    listOf("完整性检查" to "PRAGMA quick_check", "外键问题" to "PRAGMA foreign_key_check",
                        "表、索引与视图" to "SELECT type,name,tbl_name,sql FROM sqlite_master ORDER BY type,name",
                        "用户版本" to "PRAGMA user_version", "日志模式" to "PRAGMA journal_mode").forEach { (name, sql) ->
                        appendLine("=== $name ===")
                        db.rawQuery(sql, null).use { cursor ->
                            var count = 0
                            while (count++ < 500 && cursor.moveToNext()) appendLine((0 until cursor.columnCount)
                                .joinToString(" | ") { cursor.getString(it).orEmpty() }.take(8192))
                        }
                    }
                }
            }
        }
    }

    suspend fun databaseBackups(path: String): List<String> = withContext(Dispatchers.IO) {
        database(path)
        File(app.filesDir, "database-backups/${RuntimeFiles.hash(path)}").listFiles().orEmpty()
            .filter { it.isFile && it.extension == "db" && !Files.isSymbolicLink(it.toPath()) }
            .sortedByDescending { it.lastModified() }.map { it.name }
    }

    suspend fun backupDatabase(path: String): String = withContext(Dispatchers.IO) {
        runtime.withStoppedFiles {
            val source = database(path)
            SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                checkpoint(db)
                val destination = backupFile(path)
                source.copyTo(destination)
                destination.name
            }
        }
    }

    suspend fun restoreDatabase(path: String, name: String) = withContext(Dispatchers.IO) {
        runtime.withStoppedFiles {
            require(WorkspaceMirror.isSafeName(name))
            val source = database(path)
            val saved = File(app.filesDir, "database-backups/${RuntimeFiles.hash(path)}/$name")
            require(saved.isFile && !Files.isSymbolicLink(saved.toPath()))
            SQLiteDatabase.openDatabase(saved.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("PRAGMA quick_check", null).use { check(it.moveToFirst() && it.getString(0) == "ok") { "备份完整性检查失败" } }
            }
            SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                checkpoint(db)
                // Switch out of WAL before replacing the main file; never replay old WAL on a restored database.
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use {
                    check(it.moveToFirst() && it.getString(0).equals("delete", true)) { "数据库仍被其他连接占用" }
                }
                source.copyTo(backupFile(path))
            }
            val temporary = File(source.parentFile, ".${source.name}.${java.util.UUID.randomUUID()}.restore")
            try {
                saved.copyTo(temporary)
                Files.move(temporary.toPath(), source.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally { temporary.delete() }
        }
    }

    private fun checkpoint(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { cursor ->
            if (cursor.moveToFirst()) check(cursor.getInt(0) == 0) { "数据库正被其他进程使用" }
        }
    }

    /** Keys and values are separately bound. A mistaken non-unique key rolls the whole transaction back. */
    suspend fun editDatabaseRow(path: String, table: String, keys: JSONObject, values: JSONObject?, insert: Boolean = false): String =
        withContext(Dispatchers.IO) {
            runtime.withStoppedFiles {
                SQLiteDatabase.openDatabase(database(path).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    val columns = db.rawQuery("SELECT * FROM ${identifier(table)} LIMIT 0", null).use { it.columnNames.toSet() }
                    fun fields(json: JSONObject) = json.keys().asSequence().toList().also { fields ->
                        require(fields.isNotEmpty() && fields.all { it in columns }) { "列名不存在或字段为空" }
                    }
                    fun value(json: JSONObject, key: String): Any? = json.get(key).let {
                        require(it !is JSONObject && it !is JSONArray) { "字段值须为文本、数字、布尔值或 null" }
                        when (it) { JSONObject.NULL -> null; is Boolean -> if (it) 1 else 0; else -> it }
                    }
                    val changedFields = values?.let(::fields)
                    val keyFields = if (insert) emptyList() else fields(keys)
                    checkpoint(db)
                    val backup = backupFile(path); database(path).copyTo(backup)
                    db.beginTransaction()
                    try {
                        val where = keyFields.joinToString(" AND ") { "${identifier(it)} IS ?" }
                        val bindings = mutableListOf<Any?>()
                        val sql = when {
                            insert -> {
                                require(values != null && changedFields != null)
                                bindings.addAll(changedFields.map { value(values, it) })
                                "INSERT INTO ${identifier(table)} (${changedFields.joinToString(",") { identifier(it) }}) VALUES (${changedFields.joinToString(",") { "?" }})"
                            }
                            values != null && changedFields != null -> {
                                bindings.addAll(changedFields.map { value(values, it) })
                                bindings.addAll(keyFields.map { value(keys, it) })
                                "UPDATE ${identifier(table)} SET ${changedFields.joinToString(",") { "${identifier(it)}=?" }} WHERE $where"
                            }
                            else -> {
                                bindings.addAll(keyFields.map { value(keys, it) })
                                "DELETE FROM ${identifier(table)} WHERE $where"
                            }
                        }
                        db.execSQL(sql, bindings.toTypedArray())
                        val count = db.rawQuery("SELECT changes()", null).use { it.moveToFirst(); it.getInt(0) }
                        check(count == 1) { "匹配 $count 行，已回滚。请用主键唯一定位一条记录。" }
                        db.setTransactionSuccessful()
                        "已修改 1 行，备份：${backup.name}"
                    } finally { db.endTransaction() }
                }
            }
        }

    private fun identifier(value: String): String {
        require(value.isNotBlank() && value.length <= 255 && !value.contains('\u0000'))
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    private fun database(path: String): File {
        val result = files.resolve(path.split('/'))
        require(result.isFile && result.extension.lowercase() in setOf("db", "sqlite", "sqlite3", "sq3")) { "数据库文件无效" }
        return result
    }

    private fun guestPath(id: String): String {
        if (id == "framework") return "/root/jiuli"
        require(WorkspaceMirror.isSafeName(id))
        files.resolve(listOf("plugins", id))
        return "/root/jiuli/plugins/$id"
    }

    private suspend fun shell(script: String, seconds: Long, input: String? = null, redact: ((String) -> String)? = null, outputLimit: Int = 8000): String = withContext(Dispatchers.IO) {
        val process = runtime.openShell("export GIT_TERMINAL_PROMPT=0; $script")
        val owner = currentCoroutineContext().job
        // Closing a workbench must also cancel a Git TLS/read operation blocked
        // in native IO, otherwise it holds the runtime lock until its long timeout.
        val cancellation = launch {
            try { awaitCancellation() } finally { if (process.isAlive) process.destroy() }
        }
        val timer = java.util.Timer(true)
        timer.schedule(object : java.util.TimerTask() { override fun run() { process.destroy() } }, seconds * 1000)
        try {
            process.outputStream.use { stream -> if (input != null) { stream.write(input.toByteArray()); stream.flush() } }
            val text = StringBuilder()
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line ->
                owner.ensureActive()
                if (text.length < 128 * 1024) text.appendLine(LogRedactor.clean(redact?.invoke(line) ?: line))
            } }
            owner.ensureActive()
            check(process.waitFor() == 0) { text.toString().takeLast(4000).ifBlank { "命令失败或超时" } }
            text.toString().takeLast(outputLimit)
        } catch (failure: java.io.IOException) {
            // Android reports closing a blocked process pipe as IOException.
            // Preserve coroutine cancellation instead of surfacing a spurious IO error.
            owner.ensureActive()
            throw failure
        } finally { cancellation.cancel(); timer.cancel(); if (process.isAlive) process.destroy() }
    }

    companion object {
        internal fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
    }
}
