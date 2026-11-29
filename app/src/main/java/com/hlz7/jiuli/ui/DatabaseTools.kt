package com.hlz7.jiuli.ui

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.DatabasePage
import com.hlz7.jiuli.runtime.LocalManagement
import org.json.JSONObject

@Composable
internal fun DatabaseTools(local: LocalManagement, path: String, table: String, page: DatabasePage?, busy: Boolean,
    run: (String, suspend () -> Unit) -> Unit, confirm: (String, suspend () -> Unit) -> Unit,
    showPage: (DatabasePage) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var section by remember { mutableIntStateOf(0) }
    var output by remember { mutableStateOf("") }
    var backups by remember { mutableStateOf<List<String>>(emptyList()) }
    var keys by remember(path, table) { mutableStateOf("{}") }
    var values by remember(path, table) { mutableStateOf("{}") }
    var column by remember(path, table) { mutableStateOf("") }
    var needle by remember { mutableStateOf("") }
    var descending by remember { mutableStateOf(false) }
    var insert by remember { mutableStateOf(false) }
    Panel {
        SectionHeading("数据工具", "结构与索引 · 完整性 · 备份恢复 · 单行增删改 · CSV")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { open = true }, enabled = !busy) { Text("打开高级编辑") }
            TextButton(onClick = { run("导出 CSV") {
                val data = page ?: error("请先浏览表或执行查询")
                fun field(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
                val csv = (listOf(data.columns) + data.rows).joinToString("\r\n") { it.joinToString(",", transform = ::field) }
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_TEXT, csv), "导出当前结果（最多 200 行）"))
            } }, enabled = !busy && page != null) { Text("导出当前结果") }
        }
    }
    if (open) ManagementDocument("数据库工具 · ${path.substringAfterLast('/')}", { open = false }) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("结构检查", "备份恢复", "记录编辑", "搜索排序").forEachIndexed { index, label ->
                FilterChip(section == index, { section = index; output = "" }, { Text(label) })
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (section) {
            0 -> {
                TextButton(onClick = { run("读取结构与完整性") { output = local.databaseInfo(path) } }, enabled = !busy) { Text("检查数据库、外键和索引") }
                LazyColumn(Modifier.weight(1f)) { item { SelectionContainer { Text(output, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
            }
            1 -> {
                LaunchedEffect(section) { run("读取备份") { backups = local.databaseBackups(path) } }
                Text("恢复前会再次备份当前数据库；仅在框架和交互终端停止时可操作。", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { run("创建数据库备份") { output = local.backupDatabase(path); backups = local.databaseBackups(path) } }, enabled = !busy) { Text("立即备份") }
                LazyColumn(Modifier.weight(1f)) {
                    items(backups, key = { it }) { name ->
                        ListItem(headlineContent = { Text(name, style = MaterialTheme.typography.bodySmall) }, trailingContent = {
                            TextButton(onClick = { confirm("用 $name 恢复 $path？当前状态将另存备份。") {
                                local.restoreDatabase(path, name); output = "恢复成功"; backups = local.databaseBackups(path)
                            } }, enabled = !busy) { Text("恢复") }
                        })
                    }
                }
            }
            2 -> {
                Text("表：${table.ifBlank { "请先在数据库页选择表" }}", style = MaterialTheme.typography.titleMedium)
                Text("按主键填写定位 JSON，例如 {\"id\":1}；值 JSON 只填写需要修改的列。值支持字符串、数字、布尔值和 null。匹配多行会整笔回滚。", style = MaterialTheme.typography.bodySmall)
                Row {
                    FilterChip(!insert, { insert = false }, { Text("修改 / 删除") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(insert, { insert = true }, { Text("插入记录") })
                }
                if (!insert) OutlinedTextField(keys, { keys = it }, Modifier.fillMaxWidth(), label = { Text("定位键 JSON") }, minLines = 2, maxLines = 4)
                OutlinedTextField(values, { values = it }, Modifier.fillMaxWidth(), label = { Text("字段值 JSON") }, minLines = 3, maxLines = 6)
                Row {
                    TextButton(onClick = {
                        val keyJson = keys; val valueJson = values; val adding = insert; val selectedTable = table
                        confirm("${if (adding) "插入" else "修改"} $selectedTable 中一条记录？\n$keyJson\n$valueJson") {
                            output = local.editDatabaseRow(path, selectedTable, JSONObject(keyJson), JSONObject(valueJson), adding)
                        }
                    }, enabled = !busy && table.isNotBlank()) { Text(if (insert) "备份并插入" else "备份并修改") }
                    if (!insert) TextButton(onClick = {
                        val keyJson = keys; val selectedTable = table
                        confirm("删除 $selectedTable 中符合 $keyJson 的一条记录？") {
                            output = local.editDatabaseRow(path, selectedTable, JSONObject(keyJson), null)
                        }
                    }, enabled = !busy && table.isNotBlank()) { Text("备份并删除", color = MaterialTheme.colorScheme.error) }
                }
            }
            3 -> {
                Text("表：${table.ifBlank { "请先选择数据表" }} · 最多展示 200 行", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    page?.columns.orEmpty().forEach { name ->
                        FilterChip(column == name, { column = name }, { Text(name) })
                        Spacer(Modifier.width(6.dp))
                    }
                }
                OutlinedTextField(needle, { needle = it }, Modifier.fillMaxWidth(), label = { Text("该列包含的文本（空值查询全部）") })
                FilterChip(descending, { descending = !descending }, { Text(if (descending) "降序" else "升序") })
                TextButton(onClick = { run("搜索数据") {
                    require(column in page?.columns.orEmpty()) { "请先选择列" }
                    fun ident(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
                    val escaped = needle.replace("'", "''").replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                    val result = local.readDatabase(path, "SELECT * FROM ${ident(table)} WHERE CAST(${ident(column)} AS TEXT) LIKE '%$escaped%' ESCAPE '\\' ORDER BY ${ident(column)} ${if (descending) "DESC" else "ASC"} LIMIT 200")
                    showPage(result); output = "找到 ${result.rows.size} 行；返回数据库页查看。"
                } }, enabled = !busy && table.isNotBlank()) { Text("应用搜索与排序") }
            }
        }
        if (output.isNotBlank() && section != 0) Text(output, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
}
