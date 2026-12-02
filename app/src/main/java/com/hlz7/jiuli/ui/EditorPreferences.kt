package com.hlz7.jiuli.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.WorkspaceMirror
import org.json.JSONArray
import org.json.JSONObject

internal data class RecentFile(val path: List<String>, val shared: Boolean, val tree: String = "")

internal enum class LineNumberMode(val label: String) {
    RAINBOW("彩色"), SINGLE("单色"), DEFAULT("跟随主题")
}

internal data class EditorStyle(
    val dark: Boolean? = null,
    val mode: LineNumberMode = LineNumberMode.RAINBOW,
    val colors: List<String> = emptyList(),
    val single: String = "#5263BF",
) {
    fun palette(dark: Boolean): List<String> = when (mode) {
        LineNumberMode.DEFAULT -> emptyList()
        LineNumberMode.SINGLE -> listOf(single)
        LineNumberMode.RAINBOW -> colors.ifEmpty { defaults(dark) }
    }

    companion object {
        fun defaults(dark: Boolean) = if (dark) listOf("#FF9690", "#F7B974", "#E6CB75", "#93D7A3", "#92CFFF", "#C6A7FF")
            else listOf("#A52B35", "#94490F", "#765D00", "#216B43", "#215FA1", "#7546A7")
        val hex = Regex("#[0-9a-fA-F]{6}")
    }
}

internal class EditorPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("editor-display", Context.MODE_PRIVATE)

    fun loadStyle() = EditorStyle(
        dark = if (prefs.contains("dark")) prefs.getBoolean("dark", false) else null,
        mode = LineNumberMode.entries.firstOrNull { it.name == prefs.getString("lineMode", null) } ?: LineNumberMode.RAINBOW,
        colors = prefs.getString("lineColors", "").orEmpty().split(",")
            .takeIf { it.size == 6 && it.all(EditorStyle.hex::matches) }.orEmpty(),
        single = prefs.getString("singleColor", null)?.takeIf(EditorStyle.hex::matches) ?: "#5263BF",
    )

    fun saveStyle(style: EditorStyle) {
        prefs.edit().apply {
            if (style.dark == null) remove("dark") else putBoolean("dark", style.dark)
            putString("lineMode", style.mode.name)
            putString("lineColors", style.colors.joinToString(","))
            putString("singleColor", style.single)
        }.apply()
    }

    private fun allRecent(): List<RecentFile> {
        val array = runCatching { JSONArray(prefs.getString("recent", "[]")) }.getOrElse { JSONArray() }
        return (0 until minOf(array.length(), 100)).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val parts = item.optJSONArray("path") ?: return@mapNotNull null
            if (parts.length() !in 1..64) return@mapNotNull null
            val path = (0 until parts.length()).map { parts.optString(it) }
            if (!path.all(WorkspaceMirror::isSafeName)) return@mapNotNull null
            RecentFile(path, item.optBoolean("shared"), item.optString("tree"))
        }
    }

    fun recent(tree: String?) = allRecent().filter { !it.shared || it.tree == tree }

    fun record(file: RecentFile) = synchronized(historyLock) { writeRecent(listOf(file) + allRecent().filterNot { it == file }) }
    fun remove(file: RecentFile) = synchronized(historyLock) { writeRecent(allRecent().filterNot { it == file }) }

    private fun writeRecent(files: List<RecentFile>) {
        val array = JSONArray()
        files.take(100).forEach { file ->
            array.put(JSONObject().put("path", JSONArray(file.path)).put("shared", file.shared).put("tree", file.tree))
        }
        prefs.edit().putString("recent", array.toString()).apply()
    }

    companion object { private val historyLock = Any() }
}

@Composable
internal fun EditorRecentPanel(files: List<RecentFile>, current: RecentFile, open: (RecentFile) -> Unit,
                               remove: (RecentFile) -> Unit, dismiss: () -> Unit) {
    ManagementDocument("最近打开的文件", dismiss) {
        if (files.isEmpty()) Text("打开文件后会显示在这里。")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(files, key = { Triple(it.path, it.shared, it.tree).toString() }) { file ->
                Surface(onClick = { open(file) }, shape = MaterialTheme.shapes.large, border = surfaceOutline()) {
                    ListItem(
                        headlineContent = { Text(file.path.last(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text((if (file.shared) "共享目录 / " else "运行目录 / ") +
                            file.path.dropLast(1).joinToString("/"), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Icon(Icons.AutoMirrored.Rounded.InsertDriveFile, null) },
                        trailingContent = {
                            if (file == current) Text("当前文件", color = MaterialTheme.colorScheme.primary)
                            else TextButton({ remove(file) }) { Text("移除") }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
    }
}

@Composable
internal fun EditorLineColors(style: EditorStyle, dark: Boolean, save: (EditorStyle) -> Unit, dismiss: () -> Unit) {
    var mode by remember { mutableStateOf(style.mode) }
    var colors by remember { mutableStateOf(style.colors.ifEmpty { EditorStyle.defaults(dark) }) }
    var single by remember { mutableStateOf(style.single) }
    var index by remember { mutableIntStateOf(0) }
    val selected = if (mode == LineNumberMode.SINGLE) single else colors[index]
    fun setColor(color: String) {
        if (mode == LineNumberMode.SINGLE) single = color
        else colors = colors.toMutableList().apply { this[index] = color }
    }
    fun swatch(hex: String) = if (EditorStyle.hex.matches(hex)) Color(android.graphics.Color.parseColor(hex))
        else Color.Transparent
    AlertDialog(onDismissRequest = dismiss, title = { Text("行号颜色") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LineNumberMode.entries.forEach { item -> FilterChip(mode == item, { mode = item }, { Text(item.label) }) }
            }
            if (mode == LineNumberMode.RAINBOW) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                colors.forEachIndexed { slot, hex ->
                    Surface(onClick = { index = slot }, shape = CircleShape, color = swatch(hex),
                        modifier = Modifier.size(34.dp).semantics { contentDescription = "选择第 ${slot + 1} 个颜色" },
                        border = BorderStroke(if (slot == index) 3.dp else 1.dp, MaterialTheme.colorScheme.outline)) {}
                }
            }
            if (mode != LineNumberMode.DEFAULT) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    EditorStyle.defaults(dark).forEachIndexed { slot, hex ->
                        Surface(onClick = { setColor(hex) }, shape = CircleShape, color = swatch(hex),
                            modifier = Modifier.size(30.dp).semantics { contentDescription = "预设颜色 ${slot + 1}" }) {}
                    }
                }
                OutlinedTextField(selected, { setColor(it.take(7)) }, singleLine = true, label = { Text("自定义颜色 #RRGGBB") },
                    isError = !EditorStyle.hex.matches(selected), modifier = Modifier.fillMaxWidth())
                TextButton({ colors = EditorStyle.defaults(dark); single = EditorStyle().single }) { Text("恢复默认颜色") }
            }
        }
    }, confirmButton = {
        val valid = mode == LineNumberMode.DEFAULT || (mode == LineNumberMode.SINGLE && EditorStyle.hex.matches(single)) ||
            (mode == LineNumberMode.RAINBOW && colors.all(EditorStyle.hex::matches))
        TextButton({
            save(style.copy(mode = mode, colors = if (colors == EditorStyle.defaults(dark)) emptyList()
                else colors.takeIf { it.all(EditorStyle.hex::matches) } ?: style.colors,
                single = single.takeIf(EditorStyle.hex::matches) ?: style.single))
            dismiss()
        }, enabled = valid) { Text("应用") }
    }, dismissButton = { TextButton(dismiss) { Text("取消") } })
}
