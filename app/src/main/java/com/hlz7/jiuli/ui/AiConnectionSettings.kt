package com.hlz7.jiuli.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.ai.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AiSettingsDialog(initial: AiSettings, agent: AiAgent, dismiss: () -> Unit, editing: AiProvider? = null) {
    var settings by remember { mutableStateOf(initial) }
    var section by remember { mutableIntStateOf(0) }
    var label by remember { mutableStateOf(editing?.label.orEmpty()) }
    var providerId by remember { mutableStateOf(editing?.id) }
    var models by remember { mutableStateOf(editing?.models.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var fullPermission by remember { mutableStateOf(false) }
    var saveAsProvider by remember { mutableStateOf(true) }
    var presetMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val agentState by agent.state.collectAsStateWithLifecycle()
    val archive = agentState.archive
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogSystemBars()
        Surface(Modifier.fillMaxSize().then(entranceMotion("assistant-settings", panel = true)), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                WorkspaceHeader("助手设置", "模型渠道、工具权限与回复体验") { IconButton(dismiss) { Icon(Icons.Rounded.Close, "关闭 AI 设置") } }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("接口与模型", "权限与工具", "回复与上下文").forEachIndexed { index, text ->
                        FilterChip(section == index, { section = index }, { Text(text) })
                    }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (section == 0) {
                        if (archive.providers.isNotEmpty()) Panel {
                            SectionHeading("我的渠道", "渠道密钥在本机加密保存")
                            archive.providers.forEach { provider ->
                                Row {
                                    TextButton(onClick = {
                                        val selected = provider.settings
                                        settings = settings.copy(endpoint = selected.endpoint, key = selected.key, model = selected.model, api = selected.api,
                                            headers = selected.headers, streaming = selected.streaming, allowLanHttp = selected.allowLanHttp,
                                            maxOutputTokens = selected.maxOutputTokens, auth = selected.auth)
                                        providerId = provider.id; label = provider.label; models = emptyList()
                                    }, modifier = Modifier.weight(1f)) { Text("${provider.label} · ${provider.settings.api.label}") }
                                    IconButton(onClick = { agent.removeProvider(provider.id); message = "已移除渠道，当前连接配置保留" }) { Icon(Icons.Rounded.DeleteOutline, "删除渠道 ${provider.label}") }
                                }
                            }
                        }
                        Panel {
                            SectionHeading("连接预设", "选择服务、填写密钥，再读取可用模型")
                            Box {
                                OutlinedButton({ presetMenu = true }, Modifier.fillMaxWidth()) {
                                    Text(label.ifBlank { "选择服务预设 · 7 个可用" })
                                }
                                DropdownMenu(presetMenu, { presetMenu = false }) {
                                    AiProviderPreset.all.forEach { preset ->
                                        DropdownMenuItem(text = { Text(preset.label) }, onClick = {
                                            settings = preset.apply(settings)
                                            label = preset.label; providerId = null; models = emptyList(); message = null
                                            presetMenu = false
                                        })
                                    }
                                }
                            }
                        }
                        Panel {
                            Text("接口格式", style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AiApi.entries.forEach { api ->
                                    val shortName = when (api) { AiApi.CHAT -> "Chat"; AiApi.RESPONSES -> "Responses"; AiApi.ANTHROPIC -> "Messages" }
                                    FilterChip(settings.api == api, { settings = settings.copy(api = api) }, { Text(shortName) })
                                }
                            }
                            Text(settings.api.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("认证方式", style = MaterialTheme.typography.labelMedium)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AiAuth.entries.forEach { auth -> FilterChip(settings.auth == auth, { settings = settings.copy(auth = auth) }, { Text(auth.label) }) }
                            }
                            OutlinedTextField(settings.endpoint, { settings = settings.copy(endpoint = it); models = emptyList() }, Modifier.fillMaxWidth(), label = { Text("API 地址") }, singleLine = true, placeholder = { Text("https://接口地址/v1") })
                            OutlinedTextField(settings.key, { settings = settings.copy(key = it); models = emptyList() }, Modifier.fillMaxWidth(), label = { Text("API 密钥（加密保存）") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                            OutlinedTextField(settings.model, { settings = settings.copy(model = it) }, Modifier.fillMaxWidth(), label = { Text("模型 ID") }, singleLine = true)
                            OutlinedButton(onClick = { scope.launch {
                                busy = true; message = null
                                try {
                                    models = agent.models(settings)
                                    if (settings.model.isBlank()) settings = settings.copy(model = suggestChatModel(models))
                                    message = "已读取 ${models.size} 个模型，可点选或手动填写"
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) { message = failure.message }
                                finally { busy = false }
                            } }, enabled = !busy) { Text(if (busy) "正在连接…" else "测试连接 / 读取模型") }
                            if (models.isNotEmpty()) Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                                models.forEach { model -> TextButton({ settings = settings.copy(model = model) }) { Text(model) } }
                            }
                            Text("支持根地址、/v1 前缀或完整请求路径。服务可能限制部分模型；列表不可用时可手动填写。", style = MaterialTheme.typography.bodySmall)
                            AiSettingsSwitch("允许本机／局域网 HTTP", settings.allowLanHttp) { settings = settings.copy(allowLanHttp = it) }
                            AiSettingsSwitch("保存为渠道", saveAsProvider) { saveAsProvider = it }
                            if (saveAsProvider) OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), label = { Text("渠道名称") }, singleLine = true)
                            OutlinedTextField(settings.headers, { settings = settings.copy(headers = it) }, Modifier.fillMaxWidth(), label = { Text("自定义请求头（JSON，可选）") }, maxLines = 5,
                                visualTransformation = PasswordVisualTransformation())
                        }
                    }
                    if (section == 1) {
                        Panel {
                            SectionHeading("默认权限", "工作区可以单独覆盖；完全控制会自动运行已启用工具")
                            PermissionChoices(settings.permission) {
                                if (it == AiPermission.FULL) fullPermission = true else settings = settings.copy(permission = it)
                            }
                        }
                        Panel {
                            AiSettingsSwitch("启用工具链", settings.tools) { settings = settings.copy(tools = it) }
                            AiSettingsSwitch("限制处理轮数", settings.rounds > 0) { settings = settings.copy(rounds = if (it) 32 else 0) }
                            if (settings.rounds > 0) NumberSetting("最多处理轮数", settings.rounds, 1..10_000) { settings = settings.copy(rounds = it) }
                            else Text("不设轮数上限。助手会持续处理到任务完成、接口报错、重复失败保护触发或你点停止。", style = MaterialTheme.typography.bodySmall)
                            AiSettingsSwitch("重复失败保护", settings.repeatedErrorLimit > 0) { settings = settings.copy(repeatedErrorLimit = if (it) 3 else 0) }
                            if (settings.repeatedErrorLimit > 0) NumberSetting("相同错误连续次数", settings.repeatedErrorLimit, 1..20) { settings = settings.copy(repeatedErrorLimit = it) }
                            Text("仅对连续相同工具错误暂停，不限制正常任务的工具次数。", style = MaterialTheme.typography.bodySmall)
                        }
                        Panel {
                            SectionHeading("工作方式")
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton({ settings = settings.copy(instructions = "先收集证据并解释原因，只提供诊断和修复方案。", permission = AiPermission.READ_ONLY) }) { Text("只读排障") }
                                OutlinedButton({ settings = settings.copy(instructions = "先阅读项目说明和相关代码，用最小改动修复，并验证结果。", permission = AiPermission.WORKSPACE) }) { Text("开发维护") }
                            }
                            OutlinedTextField(settings.instructions, { settings = settings.copy(instructions = it) }, Modifier.fillMaxWidth(), label = { Text("全局提示与工作约定") }, minLines = 4, maxLines = 10)
                        }
                    }
                    if (section == 2) Panel {
                        Text("思考强度", style = MaterialTheme.typography.titleSmall)
                        ReasoningChoices(settings.reasoning) { settings = settings.copy(reasoning = it) }
                        Text("跟随模型不会额外发送思考参数；第三方服务不支持时请保持默认。", style = MaterialTheme.typography.bodySmall)
                        AiSettingsSwitch("流式回复", settings.streaming) { settings = settings.copy(streaming = it) }
                        NumberSetting("回复字号", settings.responseFontSize, 12..24) { settings = settings.copy(responseFontSize = it) }
                        NumberSetting("最大输出 Token", settings.maxOutputTokens, 256..65_536) { settings = settings.copy(maxOutputTokens = it) }
                        NumberSetting("上下文字符预算", settings.contextCharacters, 16_000..500_000) { settings = settings.copy(contextCharacters = it) }
                        Text("模型有自己的上下文与输出上限。超长历史按完整对话轮次裁剪，工具请求和结果保持配对。", style = MaterialTheme.typography.bodySmall)
                    }
                    message?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                }
                Button(onClick = {
                    scope.launch {
                        busy = true; message = null
                        try {
                            if (settings.model.isBlank()) settings = settings.copy(model = suggestChatModel(agent.models(settings)))
                            if (saveAsProvider) agent.saveProvider(label, settings, providerId, models) else agent.configure(settings)
                            dismiss()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { message = failure.message }
                        finally { busy = false }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("保存并使用") }
            }
        }
    }
    if (fullPermission) AlertDialog(onDismissRequest = { fullPermission = false }, title = { Text("开启完全控制？") },
        text = { Text("助手将自动编辑当前工作区、修改框架配置并执行命令，不再逐项弹窗。执行记录仍保留，可随时停止；不能超出 Android 已授权的文件范围。") },
        confirmButton = { TextButton({ settings = settings.copy(permission = AiPermission.FULL); fullPermission = false }) { Text("开启完全控制") } },
        dismissButton = { TextButton({ fullPermission = false }) { Text("取消") } })
}

@Composable
internal fun PermissionChoices(selected: AiPermission, change: (AiPermission) -> Unit) {
    AiPermission.entries.forEach { permission ->
        Surface(onClick = { change(permission) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
            color = if (selected == permission) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, if (selected == permission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) { Text(permission.label, style = MaterialTheme.typography.titleSmall); Text(permission.description, style = MaterialTheme.typography.bodySmall) }
                if (selected == permission) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
@Composable
private fun AiSettingsSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(checked, change) }
}
@Composable
private fun NumberSetting(label: String, value: Int, range: IntRange, change: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { text = it; it.toIntOrNull()?.takeIf { number -> number in range }?.let(change) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, supportingText = { Text("${range.first} – ${range.last}") },
        isError = text.toIntOrNull()?.let { it !in range } ?: true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
}
