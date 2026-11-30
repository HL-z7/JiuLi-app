package com.hlz7.jiuli.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.protocol.SessionPreferences

@Composable
internal fun ChatSettingsDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val options = remember { SessionPreferences.get(context) }
    val revision by options.revision.collectAsStateWithLifecycle()
    AlertDialog(onDismissRequest = dismiss, title = { Text("聊天设置") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("repeat" to "显示 +1 复读按钮", "time" to "显示消息时间", "roles" to "显示群身份与头衔", "swipe" to "左右滑动引用").forEach { (key, label) ->
                Row { Text(label, Modifier.weight(1f)); Switch(remember(revision) { options.option(key) }, { options.setOption(key, it) }) }
            }
            Text("设置保存在本机并立即生效。会话备注、置顶、免打扰可在会话与群详情设置。", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(dismiss) { Text("完成") } })
}
