package com.hlz7.jiuli.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.launch
import org.json.JSONArray

@Composable
internal fun MessageButtons(part: MessagePart, message: MessageEnvelope, config: ProtocolConfig?, controller: ProtocolController,
    online: Boolean, inspect: () -> Unit) {
    val context = LocalContext.current
    val snapshot by controller.state.collectAsStateWithLifecycle()
    val buttons = remember(part.data.toString()) { ChatButtons.parse(part.data) }
    var pending by remember { mutableStateOf<ChatButton?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (buttons.isEmpty()) TextButton(inspect) { Text("查看交互卡片内容") }
        buttons.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { button ->
                    FilledTonalButton({ pending = button }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)) { Text(button.label, maxLines = 3) }
                }
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    pending?.let { button ->
        val session = snapshot.selected?.takeIf { it.id == message.sessionId }
        val profile = config?.let { MessageIdentity.profileKey(it) }
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(button.label) },
            text = { Text(when (button.type) {
                1 -> "在外部浏览器打开：\n${button.value}"
                2 -> "向当前会话发送以下文本？\n${button.value}"
                else -> "此按钮需要协议端回调支持，当前仅提供内容查看。"
            }) },
            confirmButton = { TextButton({
                pending = null
                if (button.type == 1) {
                    runCatching {
                        val uri = Uri.parse(button.value)
                        require(uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null) { "按钮地址不是有效网页" }
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    }.onFailure { error = it.message }
                } else if (button.type == 2) scope.launch {
                    if (online && session != null && profile == snapshot.historyProfileKey) {
                        if (!controller.sendSegments(JSONArray().put(MessageContent.segment("text", "text", button.value)), session, profile))
                            error = controller.state.value.error
                    } else error = "会话已变化或处于离线状态，请回到原会话后重试"
                } else inspect()
            }, enabled = button.type != 2 || online && session != null && button.value.isNotBlank()) { Text(if (button.type in setOf(1, 2)) "确认" else "查看内容") } },
            dismissButton = { TextButton({ pending = null }) { Text("取消") } })
    }
}
