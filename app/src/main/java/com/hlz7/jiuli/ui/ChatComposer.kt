package com.hlz7.jiuli.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

@Composable
internal fun ChatComposer(draft: String, change: (String) -> Unit, raw: String, changeRaw: (String) -> Unit,
    online: Boolean, sending: Boolean, hasAttachments: Boolean, group: Boolean, send: () -> Unit, sendRaw: () -> Unit,
    image: () -> Unit, mention: () -> Unit, faces: () -> Unit, stickers: () -> Unit, camera: () -> Unit,
    voice: () -> Unit, search: () -> Unit, files: () -> Unit, expand: () -> Unit, expandRaw: () -> Unit, more: () -> Unit) {
    var rawMode by rememberSaveable { mutableStateOf(false) }
    val foreground = MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ rawMode = false }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text("消息", color = if (!rawMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            TextButton({ rawMode = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text("消息段", color = if (rawMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.weight(1f))
            IconButton(if (rawMode) expandRaw else expand, Modifier.size(30.dp)) { Icon(Icons.Rounded.OpenInFull, "展开消息编辑器", Modifier.size(16.dp)) }
            IconButton(more, Modifier.size(30.dp), enabled = online) { Icon(Icons.Rounded.MoreHoriz, "更多聊天工具", Modifier.size(20.dp)) }
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!rawMode) {
                    IconButton(image, Modifier.size(34.dp), enabled = online) { Icon(Icons.Rounded.Image, "选择图片", Modifier.size(21.dp)) }
                    if (group) IconButton(mention, Modifier.size(32.dp), enabled = online) { Icon(Icons.Rounded.AlternateEmail, "提及群成员", Modifier.size(20.dp)) }
                }
                BasicTextField(if (rawMode) raw else draft, if (rawMode) changeRaw else change,
                    Modifier.weight(1f).heightIn(min = if (rawMode) 70.dp else 36.dp, max = 164.dp).padding(vertical = 8.dp)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && !event.isShiftPressed && online && !sending) {
                                if (rawMode) sendRaw() else send(); true
                            } else false
                        }, maxLines = if (rawMode) 8 else 6,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = foreground, fontFamily = if (rawMode) FontFamily.Monospace else null),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (online && !sending) { if (rawMode) sendRaw() else send() } }),
                    decorationBox = { inner -> Box {
                        if ((if (rawMode) raw else draft).isEmpty()) Text(if (rawMode) "输入标准消息段 JSON 数组" else "输入消息…",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    } })
                FilledIconButton(if (rawMode) sendRaw else send, Modifier.size(34.dp),
                    enabled = online && !sending && (if (rawMode) raw.isNotBlank() else draft.isNotBlank() || hasAttachments)) {
                    if (sending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Rounded.Send, "发送消息", Modifier.size(18.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ComposerAction("QQ 表情", Icons.Rounded.EmojiEmotions, faces)
            ComposerAction("本地表情库", Icons.Rounded.AddReaction, stickers)
            ComposerAction("拍照发送", Icons.Rounded.PhotoCamera, camera, online)
            ComposerAction("语音消息", Icons.Rounded.Mic, voice, online)
            ComposerAction("搜索聊天记录", Icons.Rounded.Search, search)
            if (group) ComposerAction("群文件", Icons.Rounded.FolderOpen, files, online)
            ComposerAction("会话更多功能", Icons.Rounded.AddCircleOutline, more, online)
        }
    }
}
@Composable
private fun ComposerAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, click: () -> Unit, enabled: Boolean = true) {
    IconButton(click, Modifier.size(32.dp), enabled = enabled) { Icon(icon, label, Modifier.size(20.dp)) }
}
