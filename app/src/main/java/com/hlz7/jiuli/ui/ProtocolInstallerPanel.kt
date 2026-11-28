package com.hlz7.jiuli.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.protocol.*
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom

@Composable
fun ProtocolInstallerPanel() {
    val context = LocalContext.current
    val manager = remember { ProtocolRuntime.get(context) }
    val state by manager.state.collectAsStateWithLifecycle()
    val prefs = remember { SourcePreferences(context) }
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(runCatching { prefs.load() }.getOrDefault(ProtocolSource())) }
    var repository by remember { mutableStateOf(source.repository) }
    var proxy by remember { mutableStateOf(source.proxy) }
    var key by remember { mutableStateOf("") }
    var clearKey by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf(source.launchCommand) }
    var qqUrl by remember { mutableStateOf(source.qqPackageUrl) }
    var qqHash by remember { mutableStateOf(source.qqPackageSha256) }
    var advanced by remember { mutableStateOf(false) }
    var releases by remember { mutableStateOf(emptyList<SourceRelease>()) }
    var version by remember { mutableIntStateOf(0) }
    var assetIndex by remember { mutableIntStateOf(0) }
    var hash by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var onebot by remember { mutableStateOf(false) }
    val release = releases.getOrNull(version)
    val assets = release?.assets?.filter { it.name.endsWith(".zip", true) && !it.name.contains("windows", true) }.orEmpty()
    val asset = assets.getOrNull(assetIndex)
    LaunchedEffect(asset?.id) { hash = asset?.sha256.orEmpty() }
    fun saved(): ProtocolSource = ProtocolSource(repository, proxy, command,
        if (clearKey) "" else key.ifBlank { source.token }, qqUrl, qqHash).also { prefs.save(it); source = it; key = ""; clearKey = false }
    Panel {
        SectionHeading("NC / OneBot 快捷部署", "自定义仓库 · 私库密钥 · 下载代理", action = {
            TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起来源" else "安装来源") }
        })
        Text("${state.phase}${state.version.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        if (advanced || !state.installed) {
            OutlinedTextField(repository, { repository = it; releases = emptyList() }, Modifier.fillMaxWidth(),
                label = { Text("NC GitHub 仓库") }, placeholder = { Text("hl-oo/NapCatQQ-backup") }, singleLine = true)
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(),
                label = { Text(if (source.token.isBlank()) "GitHub 密钥（私库选填）" else "新密钥（留空保留已保存密钥）") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true)
            if (source.token.isNotBlank()) {
                Row { Checkbox(clearKey, { clearKey = it }); Text("移除已保存的 GitHub 密钥", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall) }
            }
            OutlinedTextField(proxy, { proxy = it }, Modifier.fillMaxWidth(), label = { Text("GitHub 文件下载代理（选填）") },
                placeholder = { Text("https://proxy.example/{url}") }, singleLine = true)
            Text("支持地址前缀、{url} 或 {encodedUrl}。密钥仅发给 GitHub API；代理会接触所下载的附件与临时下载地址。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(command, { command = it }, Modifier.fillMaxWidth(), label = { Text("NC 启动命令") }, minLines = 2)
            OutlinedTextField(qqUrl, { qqUrl = it }, Modifier.fillMaxWidth(), label = { Text("Linux QQ DEB 地址（已安装可留空）") }, singleLine = true)
            OutlinedTextField(qqHash, { qqHash = it }, Modifier.fillMaxWidth(), label = { Text("Linux QQ 包 SHA-256") }, singleLine = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                error = null
                scope.launch {
                    busy = true
                    try {
                        val next = saved()
                        releases = GitHubSources(context).releases(next)
                        version = 0; assetIndex = releases.firstOrNull()?.assets?.filter { it.name.endsWith(".zip", true) && !it.name.contains("windows", true) }
                            ?.indexOfFirst { it.name.equals("NapCat.Shell.zip", true) }?.coerceAtLeast(0) ?: 0
                        if (releases.isEmpty()) error = "此仓库没有 Release，请选择带安装附件的备份仓库"
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = failure.message ?: "读取版本失败" }
                    finally { busy = false }
                }
            }, enabled = !busy && !state.busy) { Text(if (busy) "读取中…" else "保存并读取版本") }
            if (state.installed) FilledTonalButton(onClick = { onebot = true }, enabled = !state.running && !state.busy) { Text("配置 OneBot") }
        }
        if (releases.isNotEmpty()) {
            ChoiceMenu("版本：${release?.tag}", releases.map { it.tag }, version) { version = it; assetIndex = 0 }
            ChoiceMenu("附件：${asset?.name ?: "无兼容 ZIP"}", assets.map { "${it.name} · ${formatBytes(it.size)}" }, assetIndex) { assetIndex = it }
            OutlinedTextField(hash, { hash = it }, Modifier.fillMaxWidth(), label = { Text("附件 SHA-256") },
                supportingText = { Text(if (asset?.sha256?.isNotBlank() == true) "已从 GitHub Release 元数据读取" else "附件缺少校验值时需手动填写") })
            ActionButton("下载、校验并安装", Icons.Rounded.Download, {
                try {
                    val selectedRelease = release ?: error("请选择版本")
                    val selectedAsset = asset ?: error("请选择 ZIP 附件")
                    manager.install(saved(), selectedRelease, selectedAsset, hash.trim())
                } catch (failure: Exception) { error = failure.message }
            }, Modifier.fillMaxWidth(), enabled = !state.busy && !state.running && !busy && asset != null && hash.matches(Regex("[a-fA-F0-9]{64}")))
        }
        if (state.busy) {
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = manager::cancelInstall) { Text("取消安装") }
        }
        if (state.installed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                try { if (state.running) manager.stop() else manager.start(saved()) }
                catch (failure: Exception) { error = failure.message }
            }, enabled = !state.busy) { Text(if (state.running) "停止 NC" else "启动 NC") }
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:6099/webui"))) }
                    .onFailure { error = "没有可打开 NC WebUI 的浏览器" }
            }) { Text("NC 登录面板") }
        }
        if (state.logs.isNotEmpty()) Text(state.logs.takeLast(2000).replace(Regex("\\u001B\\[[;\\d]*[ -/]*[@-~]"), ""),
            style = MaterialTheme.typography.bodySmall, maxLines = 12)
        (error ?: state.error)?.let { ErrorNotice(it) }
    }
    if (onebot) OneBotSetup(manager, onDismiss = { onebot = false })
}

@Composable
private fun ChoiceMenu(label: String, choices: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(label, maxLines = 2); Icon(Icons.Rounded.ExpandMore, null) }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEachIndexed { index, title ->
                DropdownMenuItem(text = { Text(title) }, onClick = { onSelect(index); expanded = false },
                    trailingIcon = { if (index == selected) Icon(Icons.Rounded.Check, null) })
            }
        }
    }
}

@Composable
private fun OneBotSetup(manager: ProtocolRuntime, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var qq by remember { mutableStateOf("") }
    var http by remember { mutableStateOf("3000") }
    var ws by remember { mutableStateOf("3001") }
    var token by remember { mutableStateOf(android.util.Base64.encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) }, android.util.Base64.NO_WRAP)) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text("本机 OneBot 11 接口") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("接口仅监听 127.0.0.1。保存后会添加消息连接；启动 NC 并登录相同账号后即可连接。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(qq, { qq = it }, label = { Text("机器人 QQ") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(http, { http = it }, label = { Text("HTTP 端口") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(ws, { ws = it }, label = { Text("WebSocket 端口") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(token, { token = it }, label = { Text("接口访问令牌") }, visualTransformation = PasswordVisualTransformation())
            error?.let { ErrorNotice(it) }
        }
    }, confirmButton = { TextButton(onClick = {
        saving = true
        scope.launch {
            try {
                val hp = http.toInt(); val wp = ws.toInt()
                withContext(Dispatchers.IO) { manager.configureOneBot(qq, hp, wp, token) }
                val controller = ProtocolController.get(context)
                val config = ProtocolConfig(ProtocolKind.NAPCAT, "http://127.0.0.1:$hp", "ws://127.0.0.1:$wp", token, true, qq)
                val existing = controller.state.value.configs.indexOfFirst { it.kind == ProtocolKind.NAPCAT && it.selfId == qq }
                val ok = if (existing < 0) controller.save(config) else controller.update(existing, config)
                check(ok) { controller.state.value.error ?: "消息连接保存失败" }
                onDismiss()
            } catch (failure: Exception) { error = failure.message ?: "配置失败" }
            finally { saving = false }
        }
    }, enabled = !saving && qq.isNotBlank() && token.isNotBlank()) { Text("保存接口与连接") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } })
}
