package com.hlz7.jiuli.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.ai.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale

@Composable
internal fun ReasoningChoices(selected: AiReasoning, change: (AiReasoning) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AiReasoning.entries.forEach { item -> FilterChip(item == selected, { change(item) }, { Text(item.label) }) }
    }
}

@Composable
internal fun AiProviderLibrary(agent: AiAgent, dismiss: () -> Unit) {
    val state by agent.state.collectAsStateWithLifecycle()
    val archive = state.archive
    var editing by remember { mutableStateOf<AiProvider?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<AiProvider?>(null) }
    ManagementDocument("供应商", dismiss) {
        Text("切换立即生效，权限和工作区保持当前设置。密钥在设备内加密保存。", style = MaterialTheme.typography.bodySmall)
        FilledTonalButton({ adding = true }, enabled = !state.busy) { Icon(Icons.Rounded.Add, null); Text("添加供应商") }
        if (archive.providers.isEmpty()) Text("尚未保存供应商，添加后会显示在这里。")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(archive.providers, key = { it.id }) { provider ->
                Panel {
                    SectionHeading(provider.label, "${provider.settings.api.label} · ${provider.settings.model}")
                    Text(provider.settings.endpoint, style = MaterialTheme.typography.bodySmall)
                    Text(if (archive.activeProvider == provider.id) "当前使用" else "${provider.models.size} 个已缓存模型", color = MaterialTheme.colorScheme.primary)
                    Row {
                        TextButton({ agent.useProvider(provider.id) }, enabled = !state.busy) { Text("切换使用") }
                        TextButton({ editing = provider }, enabled = !state.busy) { Text("查看 / 编辑") }
                        IconButton({ removing = provider }, enabled = !state.busy) { Icon(Icons.Rounded.DeleteOutline, "删除供应商 ${provider.label}") }
                    }
                }
            }
        }
    }
    if (adding) AiSettingsDialog(AiSettings(), agent, { adding = false })
    editing?.let { selected -> AiSettingsDialog(selected.settings.copy(permission = archive.settings.permission), agent, { editing = null }, selected) }
    removing?.let { selected -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("删除供应商？") },
        text = { Text("删除 ${selected.label} 的保存配置。现有会话保留；当前连接可继续使用，直到重新配置。") },
        confirmButton = { TextButton({ agent.removeProvider(selected.id); removing = null }) { Text("删除") } },
        dismissButton = { TextButton({ removing = null }) { Text("取消") } }) }
}

@Composable
internal fun AiQuickModel(agent: AiAgent, dismiss: () -> Unit) {
    val state by agent.state.collectAsStateWithLifecycle()
    val settings = state.archive.settings
    var model by remember { mutableStateOf(settings.model) }
    var reasoning by remember { mutableStateOf(settings.reasoning) }
    var models by remember { mutableStateOf(state.archive.providers.firstOrNull { it.id == state.archive.activeProvider }?.models.orEmpty()) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    ManagementDocument("模型与思考", dismiss) {
        Text("当前供应商：${state.archive.providers.firstOrNull { it.id == state.archive.activeProvider }?.label ?: "自定义连接"}")
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("模型 ID，可直接填写") }, singleLine = true)
        ReasoningChoices(reasoning) { reasoning = it }
        Text("思考参数按三种接口转换。不支持该参数的服务请选择跟随模型。", style = MaterialTheme.typography.bodySmall)
        Row {
            TextButton({ scope.launch {
                busy = true; error = null
                try { models = agent.models(settings); agent.rememberModels(models) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message }
                finally { busy = false }
            } }, enabled = !busy && !state.busy) { Text("刷新模型列表") }
            Button({ agent.quickModel(model, reasoning); dismiss() }, enabled = model.isNotBlank() && !state.busy) { Text("使用所选模型") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { ErrorNotice(it) }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("搜索 ${models.size} 个模型") }, singleLine = true)
        LazyColumn(Modifier.weight(1f)) {
            items(models.filter { it.contains(query, true) }, key = { it }) { name ->
                ListItem(headlineContent = { Text(name) }, trailingContent = {
                    RadioButton(model == name, { model = name })
                })
            }
        }
    }
}

@Composable
internal fun AiUsagePanel(messages: JSONArray, budget: Int, requestPreview: String, dismiss: () -> Unit) {
    val summary = remember(messages.toString()) { AiUsage.summarize(messages) }
    val bounded = remember(messages.toString(), budget) { AiHistory.bounded(messages, budget) }
    var context by remember { mutableStateOf(false) }
    val chars = bounded.objects().sumOf { it.toString().length }
    ManagementDocument("上下文与用量", dismiss) {
        Row {
            FilterChip(!context, { context = false }, { Text("统计") })
            Spacer(Modifier.width(8.dp))
            FilterChip(context, { context = true }, { Text("查看历史上下文") })
        }
        if (!context) {
            Panel {
                SectionHeading("当前上下文", "历史按完整工具轮次裁剪；系统指令和工具定义额外加入请求")
                Text("保留 ${bounded.length()} 条 · $chars / $budget 字符预算")
                LinearProgressIndicator(progress = { (chars.toFloat() / budget).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text("最近请求输入：${if (summary.lastInput >= 0) "${summary.lastInput} Token（接口报告）" else "接口未提供 Token 用量"}")
            }
            Panel {
                SectionHeading("总会话", "${summary.turns} 轮用户输入 · ${summary.calls} 次模型回复 · ${summary.tools} 次工具结果")
                Text("正文 ${summary.characters} 字符 · ${summary.requests} 次请求有用量")
                Text("累计输入 ${summary.input} Token · 累计输出 ${summary.output} Token")
                Text("缓存命中：${summary.cacheRate?.let { String.format(Locale.ROOT, "%.1f%%", it) } ?: "接口未提供"}")
                Text("平均输出：${summary.tokensPerSecond?.let { String.format(Locale.ROOT, "%.1f Token/s", it) } ?: "暂无数据"}")
                Text("统计来自接口 usage，不伪造缓存率。输入累计包含每轮重复的历史；速度按报告的输出 Token / 请求总耗时计算，包含网络等待和思考。", style = MaterialTheme.typography.bodySmall)
            }
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (requestPreview.isNotBlank()) item {
                Panel {
                    SectionHeading("最近请求上下文", "系统指令、历史和工具定义；凭据已脱敏，不显示私有推理签名")
                    SelectionContainer { Text(requestPreview.take(200_000), style = MaterialTheme.typography.bodySmall) }
                    if (requestPreview.length > 200_000) Text("显示前200000字符")
                }
            } else item { Text("尚无本次运行的请求快照，下方显示按预算保留的历史。", style = MaterialTheme.typography.bodySmall) }
            items(bounded.length()) { index ->
                val row = bounded.getJSONObject(index)
                Panel {
                    Text("${index + 1} · ${row.optString("role")}", color = MaterialTheme.colorScheme.primary)
                    SelectionContainer { Text(com.hlz7.jiuli.runtime.LogRedactor.clean(row.optString("content")).take(40_000), style = MaterialTheme.typography.bodySmall) }
                    row.optJSONArray("tool_calls")?.let { Text("工具请求 ${it.length()} 个") }
                }
            }
        }
    }
}
