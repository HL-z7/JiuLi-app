package com.hlz7.jiuli.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.ai.AiCommandJobs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiJobsSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    val jobs = remember { AiCommandJobs.get(context) }
    val records by jobs.state.collectAsStateWithLifecycle()
    ModalBottomSheet(dismiss) {
        WorkspaceHeader("命令任务", "独立于当前 AI 回复 · 保留最近30条完成记录")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 600.dp), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (records.isEmpty()) item { Text("还没有命令任务。助手可启动后台命令，再检查结果。") }
            items(records, key = { it.id }) { record ->
                var expanded by remember { mutableStateOf(false) }
                Panel {
                    Text(record.command.take(120), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Row {
                        Text(when (record.state) { "running" -> "运行中"; "queued" -> "等待中"; "completed" -> "已完成"; "failed" -> "失败"; "cancelled" -> "已取消"; "timed_out" -> "已超时"; else -> "已中断" }, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                        if (record.state in setOf("running", "queued")) TextButton({ jobs.cancel(record.id, record.workspace) }) { Text("停止") }
                        TextButton({ expanded = !expanded }) { Text(if (expanded) "收起" else "查看输出") }
                    }
                    if (expanded) SelectionContainer { Text(record.output.ifBlank { "暂无输出" }, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}
