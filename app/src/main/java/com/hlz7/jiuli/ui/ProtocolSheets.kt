package com.hlz7.jiuli.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.hlz7.jiuli.protocol.ProtocolConfig
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.protocol.ProtocolKind
import com.hlz7.jiuli.protocol.ProtocolUiState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtocolManagerSheet(state: ProtocolUiState, controller: ProtocolController, onDismiss: () -> Unit,
                         onEdit: (Int) -> Unit, onAdd: () -> Unit) {
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Int?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().heightIn(max = 650.dp).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("协议连接", style = MaterialTheme.typography.headlineSmall)
                    Text("OneBot 11 / NapCat / icqq-web", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (working) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            state.error?.let { ErrorNotice(it) }
            if (state.configs.isEmpty()) EmptyPanel(Icons.Rounded.Cable, "添加第一个连接",
                "填入已运行的协议端地址与账号，即可收发消息。")
            state.configs.forEachIndexed { index, config ->
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconTile(Icons.Rounded.Hub)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(config.kind.label, style = MaterialTheme.typography.titleMedium)
                            Text("机器人 ${config.selfId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.activeIndex == index) StatusPill("当前连接", active = true)
                    }
                    Text(config.baseUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(onClick = {
                            working = true
                            scope.launch {
                                try { controller.connect(index); onDismiss() } finally { working = false }
                            }
                        }, enabled = !working, shape = RoundedCornerShape(13.dp), modifier = Modifier.weight(1f).semantics {
                            contentDescription = "连接机器人 ${config.selfId}"
                        }) { Text("连接") }
                        OutlinedButton(onClick = {
                            working = true
                            scope.launch {
                                try { controller.loadOffline(index); onDismiss() } finally { working = false }
                            }
                        }, enabled = !working, shape = RoundedCornerShape(13.dp), modifier = Modifier.weight(1f)) { Text("离线记录") }
                        IconButton(onClick = { onEdit(index) }, enabled = !working) { Icon(Icons.Rounded.Edit, "编辑 ${config.kind.label} 连接") }
                        IconButton(onClick = { remove = index }, enabled = !working) { Icon(Icons.Rounded.DeleteOutline, "删除 ${config.kind.label} 连接") }
                    }
                }
            }
            ActionButton("添加协议连接", Icons.Rounded.Add, onAdd, Modifier.fillMaxWidth(), enabled = !working)
            if (state.activeIndex >= 0) OutlinedButton(onClick = {
                scope.launch { controller.disconnect() }
            }, enabled = !working, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) {
                Icon(Icons.Rounded.LinkOff, null, Modifier.size(18.dp)); Spacer(Modifier.width(7.dp)); Text("断开当前连接")
            }
            Text("NapCat 通过 OneBot 11 标准接口接入。账号登录和协议服务由你配置的协议端提供。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    remove?.let { index ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("删除这个连接？") },
            text = { Text("会移除已保存的连接配置。本机加密消息缓存保留，可用同一账号重新连接后查看。") },
            confirmButton = { TextButton(onClick = {
                remove = null
                scope.launch { controller.remove(index) }
            }) { Text("删除连接") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } })
    }
}

@Composable
fun ProtocolEditor(initial: ProtocolConfig?, controller: ProtocolController, index: Int?, onDismiss: () -> Unit) {
    var kind by rememberSaveable(index) { mutableStateOf(initial?.kind ?: ProtocolKind.ONEBOT_V11) }
    var base by rememberSaveable(index) { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var ws by rememberSaveable(index) { mutableStateOf(initial?.eventWebSocketUrl.orEmpty()) }
    var selfId by rememberSaveable(index) { mutableStateOf(initial?.selfId.orEmpty()) }
    // Tokens stay in memory until encrypted by the controller; never put them in saved UI state.
    var token by remember(index) { mutableStateOf("") }
    var allowHttp by rememberSaveable(index) { mutableStateOf(initial?.allowLanHttp ?: false) }
    var allowPublic by rememberSaveable(index) { mutableStateOf(initial?.allowPublicHttp ?: false) }
    var confirmPublic by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf<List<com.hlz7.jiuli.protocol.DiscoveredAccount>>(emptyList()) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!saving) onDismiss() }, containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, icon = { Icon(Icons.Rounded.Cable, null) },
        title = { Text(if (initial == null) "添加协议连接" else "编辑协议连接") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box {
                    OutlinedButton(onClick = { menu = true }, enabled = !saving, shape = RoundedCornerShape(12.dp)) {
                        Text(kind.label); Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.ExpandMore, null)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        ProtocolKind.entries.forEach { candidate ->
                            DropdownMenuItem(text = { Text(candidate.label) }, onClick = { kind = candidate; menu = false })
                        }
                    }
                }
                OutlinedTextField(base, { base = it; allowPublic = false }, Modifier.fillMaxWidth(), enabled = !saving,
                    label = { Text("HTTP 服务地址") }, placeholder = { Text("https://example.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true,
                    shape = RoundedCornerShape(13.dp))
                if (kind != ProtocolKind.ICQQ_WEB) OutlinedTextField(ws, { ws = it; allowPublic = false }, Modifier.fillMaxWidth(), enabled = !saving,
                    label = { Text("事件 WebSocket 地址") }, placeholder = { Text("wss://example.com/events") },
                    supportingText = { Text("可选；接收实时事件时需要填写") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), shape = RoundedCornerShape(13.dp))
                OutlinedTextField(selfId, { selfId = it }, Modifier.fillMaxWidth(), enabled = !saving,
                    label = { Text("机器人 QQ 号") }, supportingText = { Text(if (kind == ProtocolKind.ICQQ_WEB) "请读取服务端实际账号后选择，勿填写示例号码" else "用于按账号隔离本机消息记录") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(13.dp))
                if (kind != ProtocolKind.ICQQ_WEB) TextButton(onClick = { base = "http://127.0.0.1:3000"; ws = "ws://127.0.0.1:3001"; allowHttp = true; allowPublic = false }) { Text("填入本机 OneBot 常用地址（端口可修改）") }
                run {
                    OutlinedButton(onClick = { scope.launch {
                        discovering = true; error = null
                        try {
                            accounts = com.hlz7.jiuli.protocol.ProtocolDiscovery.accounts(ProtocolConfig(kind, base.trim(),
                                accessToken = token.ifBlank { initial?.accessToken.orEmpty() }, allowLanHttp = allowHttp, selfId = selfId,
                                allowPublicHttp = allowPublic))
                            if (accounts.isEmpty()) error = "当前未发现账号，请先在协议端登录机器人"
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = failure.message }
                        finally { discovering = false }
                    } }, enabled = !discovering && !saving && base.isNotBlank()) { Text(if (discovering) "正在读取…" else "读取在线账号") }
                    accounts.forEach { account ->
                        FilterChip(selfId == account.id, { selfId = account.id; error = null }, { Text("${account.name} · ${account.id}${if (account.online) "" else "（离线）"}") })
                    }
                    Text("localhost 指当前手机；连接其他设备时填写其局域网 IP 或域名。", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), enabled = !saving,
                    label = { Text(if (initial == null) "访问令牌" else "新令牌（留空保持不变）") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(13.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowHttp, { allowHttp = it }, enabled = !saving)
                    Text("允许本机 / 局域网 HTTP", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowPublic, { if (it) confirmPublic = true else allowPublic = false }, enabled = !saving)
                    Text("允许此公网地址使用明文 HTTP / WS", style = MaterialTheme.typography.bodySmall)
                }
                error?.let { ErrorNotice(it) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                saving = true
                scope.launch {
                    try {
                        val normalized = com.hlz7.jiuli.protocol.ProtocolSecurity.normalizeBase(base, kind)
                        val websocket = if (kind == ProtocolKind.ICQQ_WEB) (normalized + "-ws")
                            .replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") else ws.trim()
                        val config = ProtocolConfig(kind, normalized, websocket,
                            token.ifBlank { initial?.accessToken.orEmpty() }, allowHttp, selfId.trim(), allowPublic)
                        val saved = if (index == null) controller.save(config) else controller.update(index, config)
                        if (saved) { token = ""; onDismiss() } else error = controller.state.value.error ?: "保存失败"
                    } catch (failure: Exception) {
                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                        error = failure.message ?: "连接配置无效"
                    } finally { saving = false }
                }
            }, enabled = !saving && base.isNotBlank() && selfId.isNotBlank()) { Text(if (saving) "保存中…" else "保存连接") }
        }, dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } })
    if (confirmPublic) AlertDialog(onDismissRequest = { confirmPublic = false },
        title = { Text("允许这个连接使用明文传输？") },
        text = { Text("HTTP / WS 不加密访问令牌、消息和管理操作。此授权只对当前连接保存；更改服务地址后需要重新确认。") },
        confirmButton = { TextButton(onClick = { allowPublic = true; confirmPublic = false }) { Text("确认允许此连接") } },
        dismissButton = { TextButton(onClick = { confirmPublic = false }) { Text("使用 HTTPS") } })
}
