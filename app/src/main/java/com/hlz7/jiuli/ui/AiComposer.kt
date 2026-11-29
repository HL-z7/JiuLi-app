package com.hlz7.jiuli.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.ai.AiPermission

@Composable
internal fun AiComposer(text: String, onText: (String) -> Unit, workspace: String, permission: AiPermission,
    busy: Boolean, enabled: Boolean, send: () -> Unit, stop: () -> Unit, chooseWorkspace: () -> Unit,
    choosePermission: () -> Unit, attach: () -> Unit, knowledge: () -> Unit, newSession: () -> Unit, jobs: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = LocalNavigationClearance.current).imePadding(),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .96f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shadowElevation = 2.dp) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(chooseWorkspace, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                    Text(workspace.take(12), style = MaterialTheme.typography.labelSmall)
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.size(14.dp))
                }
                Spacer(Modifier.weight(1f))
                TextButton(choosePermission, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Icon(if (permission == AiPermission.FULL) Icons.Rounded.VerifiedUser else Icons.Rounded.Shield, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp)); Text(permission.label, style = MaterialTheme.typography.labelSmall)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box {
                    IconButton({ menu = true }, Modifier.size(36.dp), enabled = !busy) { Icon(Icons.Rounded.Add, "助手输入工具", Modifier.size(21.dp)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("附加日志或文本") }, onClick = { menu = false; attach() }, leadingIcon = { Icon(Icons.Rounded.AttachFile, null) })
                        DropdownMenuItem(text = { Text("功能知识树") }, onClick = { menu = false; knowledge() }, leadingIcon = { Icon(Icons.Rounded.AccountTree, null) })
                        DropdownMenuItem(text = { Text("后台任务") }, onClick = { menu = false; jobs() }, leadingIcon = { Icon(Icons.Rounded.WorkHistory, null) })
                        DropdownMenuItem(text = { Text("新建会话") }, onClick = { menu = false; newSession() }, leadingIcon = { Icon(Icons.Rounded.AddComment, null) })
                    }
                }
                BasicTextField(text, onText, Modifier.weight(1f).heightIn(min = 36.dp, max = 132.dp).padding(vertical = 7.dp),
                    maxLines = 5, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorationBox = { inner ->
                        Box { if (text.isEmpty()) Text("提问，或描述要完成的任务…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); inner() }
                    })
                FilledIconButton(if (busy) stop else send, Modifier.size(36.dp), enabled = enabled && (busy || text.isNotBlank())) {
                    Icon(if (busy) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send, if (busy) "停止 AI 处理" else "发送给 AI", Modifier.size(18.dp))
                }
            }
        }
    }
}
