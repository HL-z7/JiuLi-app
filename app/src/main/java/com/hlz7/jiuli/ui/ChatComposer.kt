package com.hlz7.jiuli.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

@Composable
internal fun ChatComposer(draft: String, change: (String) -> Unit, online: Boolean, sending: Boolean, hasAttachments: Boolean,
    group: Boolean, send: () -> Unit, image: () -> Unit, attachImages: (List<android.net.Uri>) -> Unit,
    mention: () -> Unit, faces: () -> Unit, stickers: () -> Unit, camera: () -> Unit, voice: () -> Unit,
    audio: () -> Unit, attachment: () -> Unit, clear: () -> Unit, forward: () -> Unit,
    search: () -> Unit, files: () -> Unit, expand: () -> Unit, expandRaw: () -> Unit, more: () -> Unit) {
    var panel by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth()) {
        AnimatedVisibility(panel == "album", enter = expandingPanelEnter(), exit = expandingPanelExit()) { ChatAlbumPanel(online, image, attachImages) { panel = "" } }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = surfaceOutline(.65f)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.Bottom) {
                    BasicTextField(draft, change, Modifier.weight(1f).heightIn(min = 24.dp, max = 130.dp), maxLines = 6,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (online && !sending) send() }),
                        decorationBox = { inner -> Box { if (draft.isEmpty()) Text("说点什么…", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() } })
                    IconButton(expand, Modifier.size(26.dp)) { Icon(Icons.Rounded.OpenInFull, "展开消息编辑器", Modifier.size(15.dp)) }
                }
            }
            FilledTonalButton(send, Modifier.height(48.dp), enabled = online && !sending && (draft.isNotBlank() || hasAttachments), contentPadding = PaddingValues(horizontal = 18.dp)) {
                if (sending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("发送")
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            ComposerAction("语音", "语音消息", Icons.Rounded.Mic, voice, online)
            ComposerAction("相册", "选择图片", Icons.Rounded.PhotoLibrary, { panel = if (panel == "album") "" else "album" }, online)
            ComposerAction("拍摄", "拍照发送", Icons.Rounded.PhotoCamera, camera, online)
            ComposerAction("文件", "选择文件附件", Icons.Rounded.AttachFile, attachment, online)
            ComposerAction("表情", "QQ 表情", Icons.Rounded.EmojiEmotions, faces)
            ComposerAction("更多", "会话更多功能", if (panel == "more") Icons.Rounded.Cancel else Icons.Rounded.AddCircleOutline,
                { panel = if (panel == "more") "" else "more" })
        }
        AnimatedVisibility(panel == "more", enter = expandingPanelEnter(), exit = expandingPanelExit()) {
            Surface(Modifier.fillMaxWidth().padding(8.dp), shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow, border = surfaceOutline()) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val actions = listOf(
                    Triple("发送 raw", Icons.Rounded.DataObject, expandRaw),
                    Triple("本地音频", Icons.Rounded.AudioFile, audio),
                    Triple("表情包", Icons.Rounded.AddReaction, stickers),
                    Triple(if (group) "@群成员" else "聊天记录", if (group) Icons.Rounded.AlternateEmail else Icons.Rounded.Search, if (group) mention else search),
                    Triple("清空待发", Icons.Rounded.DeleteSweep, clear),
                    Triple("合并转发", Icons.Rounded.ForwardToInbox, forward),
                    Triple(if (group) "群文件" else "记录搜索", Icons.Rounded.FolderOpen, if (group) files else search),
                    Triple("其他操作", Icons.Rounded.Tune, more),
                )
                actions.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                        row.forEach { (label, icon, action) -> ComposerAction(label, label, icon, { panel = ""; action() }) }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun ComposerAction(label: String, description: String, icon: ImageVector, click: () -> Unit, enabled: Boolean = true) {
    Surface(onClick = click, enabled = enabled, shape = RoundedCornerShape(13.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow, border = surfaceOutline(.30f)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(min = 44.dp).heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            Icon(icon, description, Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outline)
        }
    }
}
