package com.hlz7.jiuli.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QqAvatar(id: String, name: String, config: ProtocolConfig?, group: Boolean = false,
    provided: String = "", online: Boolean = true, modifier: Modifier = Modifier.size(40.dp),
    click: (() -> Unit)? = null, doubleTap: (() -> Unit)? = null, hold: (() -> Unit)? = null) {
    val context = LocalContext.current
    val media = remember { ChatMedia.get(context) }
    var file by remember(id, provided, config?.baseUrl) { mutableStateOf<File?>(null) }
    val address = provided.takeIf { it.startsWith("https://") || it.startsWith("http://") || it.startsWith('/') }.orEmpty().ifBlank {
        if (!id.matches(Regex("[1-9][0-9]{0,19}"))) ""
        else if (group) "https://p.qlogo.cn/gh/$id/$id/100" else "https://q1.qlogo.cn/g?b=qq&nk=$id&s=100"
    }
    LaunchedEffect(id, address, config, online) {
        if (config != null && address.isNotBlank()) {
            try { file = media.load(MessagePart("image", JSONObject().put("url", address)), config, cacheOnly = !online, directImage = true) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { file = null }
        }
    }
    Surface(modifier.clip(CircleShape).then(if (click != null || hold != null || doubleTap != null) Modifier.combinedClickable(
        onClick = { click?.invoke() }, onLongClick = hold, onDoubleClick = doubleTap) else Modifier), shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            if (group) Icon(Icons.Rounded.Group, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            else Text(name.firstOrNull()?.toString() ?: id.takeLast(1), style = MaterialTheme.typography.titleSmall)
            if (file != null) AsyncImage(model = file, contentDescription = "$name 的头像", modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, imageLoader = media.imageLoader)
        }
    }
}

@Composable
internal fun UserProfileDialog(id: String, name: String, config: ProtocolConfig?, session: ChatSession?,
    controller: ProtocolController, profile: String?, dismiss: () -> Unit, mention: (() -> Unit)? = null) {
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        controller.action("profile", session, JSONObject().put("user_id", id.toLongOrNull() ?: 0), profile)
            .onSuccess { info = it }.onFailure { error = it.message }
    }
    ManagementDocument("用户资料", dismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            QqAvatar(id, name, config, modifier = Modifier.size(64.dp))
            Column { Text(name, style = MaterialTheme.typography.titleLarge); Text("QQ $id", style = MaterialTheme.typography.bodyMedium) }
        }
        error?.let { ErrorNotice(it) }
        if (info == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        val fields = listOf("nickname" to "昵称", "qid" to "QID", "sex" to "性别", "gender" to "性别",
            "age" to "年龄", "level" to "等级", "country" to "国家", "province" to "省份", "city" to "城市",
            "school" to "学校", "sign" to "签名", "remark" to "备注")
        LazyColumn(Modifier.weight(1f)) {
            items(fields.filter { info?.optString(it.first).orEmpty().let { value -> value.isNotBlank() && value != "null" } }) { (key, label) ->
                ListItem(headlineContent = { Text(info?.optString(key).orEmpty()) }, overlineContent = { Text(label) })
            }
        }
        if (mention != null) FilledTonalButton(onClick = { mention(); dismiss() }, Modifier.fillMaxWidth()) { Text("@ 提及此成员") }
    }
}
