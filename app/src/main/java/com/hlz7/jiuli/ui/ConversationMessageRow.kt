package com.hlz7.jiuli.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.protocol.*
import org.json.JSONObject
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.json.JSONArray

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationMessageRow(message: MessageEnvelope, previous: MessageEnvelope?, all: List<MessageEnvelope>,
    config: ProtocolConfig?, session: ChatSession?, controller: ProtocolController, online: Boolean, selecting: Boolean,
    checked: Boolean, toggle: () -> Unit, menu: () -> Unit, reply: () -> Unit,
    profile: () -> Unit, mention: () -> Unit, jump: (String) -> Unit, modifier: Modifier = Modifier,
    pokeAvatar: (() -> Unit)? = null, reactions: List<ChatReaction> = emptyList()) {
    val raw = remember(message.rawJson) { runCatching { JSONObject(message.rawJson) }.getOrDefault(JSONObject()) }
    val context = LocalContext.current
    val options = remember { SessionPreferences.get(context) }
    val revision by options.revision.collectAsStateWithLifecycle()
    val repeatEnabled = remember(revision) { options.option("repeat") }
    val timeEnabled = remember(revision) { options.option("time") }
    val badges = remember(revision) { options.option("roles") }
    val swipeEnabled = remember(revision) { options.option("swipe") }
    val scope = rememberCoroutineScope()
    var repeatBusy by remember { mutableStateOf(false) }
    var repeatError by remember { mutableStateOf<String?>(null) }
    val sender = raw.optJSONObject("sender")
    val role = raw.optString("role").ifBlank { sender?.optString("role").orEmpty() }
    val title = raw.optString("title").ifBlank { sender?.optString("title").orEmpty() }
    val avatar = raw.optString("avatar").ifBlank { sender?.optString("avatar").orEmpty() }
    val roleLabel = when (role) { "owner" -> "群主"; "admin" -> "管理员"; else -> "" }
    val quoteId = remember(message.rawJson) { MessageContent.parts(message).firstOrNull { it.type == "reply" }?.value("id")
        .orEmpty().ifBlank { raw.optString("ref_msg_idx") } }
    val quoted = all.firstOrNull { it.id == quoteId }
    val summary = raw.optJSONObject("ref_summary")
    val quoteText = quoted?.let { "${it.senderName}：${it.text}" }
        ?: summary?.let { "${it.optString("nickname")}: ${it.optString("summary")}".trimStart(':', ' ') }
        ?: raw.optString("ref_text").ifBlank { raw.opt("ref_summary") as? String ?: "" }
    val density = LocalDensity.current
    val limit = with(density) { 68.dp.toPx() }
    var swipe by remember(message.id) { mutableFloatStateOf(0f) }
    var dragging by remember(message.id) { mutableStateOf(false) }
    val swipeReturn by animateFloatAsState(swipe, tween(if (dragging) 0 else motionDuration(180)), label = "reply-return")
    val mine = message.isOutgoing
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (timeEnabled && (previous == null || message.timestamp - previous.timestamp > 300_000 ||
            formatTime(previous.timestamp, "yyyy-MM-dd") != formatTime(message.timestamp, "yyyy-MM-dd"))) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .8f)) {
                    Text(formatTime(message.timestamp, "MM-dd HH:mm"), Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (raw.optBoolean("_app_notice") || raw.optBoolean("is_notice") || MessageContent.isPokeNotice(raw)) {
            val poke = MessageContent.isPokeNotice(raw)
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, border = surfaceOutline(.45f),
                    modifier = Modifier.combinedClickable(onClick = {}, onLongClick = menu)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (poke) Icon(Icons.Rounded.TouchApp, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(if (poke) MessageContent.pokeLabel(raw, config?.selfId.orEmpty().ifBlank { raw.optString("self_id") }) else message.text,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else Box(Modifier.fillMaxWidth()) {
            if (kotlin.math.abs(swipe) > limit * .22f) Surface(
                modifier = Modifier.align(if (swipe > 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 6.dp),
                shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer, border = surfaceOutline(.4f)) {
                Icon(Icons.AutoMirrored.Rounded.Reply, "滑动引用", Modifier.padding(8.dp).size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Row(Modifier.fillMaxWidth().offset { IntOffset(swipeReturn.roundToInt(), 0) }.then(
            if (online && !selecting && swipeEnabled) Modifier.draggable(rememberDraggableState { swipe = (swipe + it).coerceIn(-limit, limit) },
                Orientation.Horizontal, onDragStarted = { dragging = true }, onDragStopped = {
                    if (kotlin.math.abs(swipe) > limit * .65f) reply()
                    dragging = false
                    swipe = 0f
                }) else Modifier),
            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Top) {
            if (selecting) Checkbox(checked, { toggle() })
            if (!mine) {
                QqAvatar(message.senderId, message.senderName, config, provided = avatar, online = online, click = profile,
                    doubleTap = if (selecting) null else pokeAvatar,
                    hold = if (session?.isGroup == true && online) mention else null)
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.widthIn(max = 360.dp).weight(1f, fill = false),
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!mine) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(message.senderName.ifBlank { message.senderId }, Modifier.weight(1f, fill = false).combinedClickable(onClick = profile),
                        maxLines = 1, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (badges && roleLabel.isNotBlank()) IdentityBadge(roleLabel)
                    if (badges && title.isNotBlank()) IdentityBadge(title.take(16))
                }
                Surface(color = when { checked -> MaterialTheme.colorScheme.secondaryContainer
                    mine -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = .96f)
                    else -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = .96f) },
                    shape = if (mine) RoundedCornerShape(19.dp, 9.dp, 19.dp, 19.dp) else RoundedCornerShape(9.dp, 19.dp, 19.dp, 19.dp),
                    border = surfaceOutline(if (checked) .9f else .62f),
                    modifier = Modifier.combinedClickable(onClick = { if (selecting) toggle() }, onLongClick = menu)) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (quoteId.isNotBlank() || quoteText.isNotBlank()) Surface(
                            onClick = { if (quoteId.isNotBlank()) jump(quoteId) },
                            color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(12.dp),
                            border = surfaceOutline(.78f)) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.Reply, "引用消息", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(quoteText.ifBlank { "引用消息 #$quoteId" }, maxLines = 3,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        RichMessageContent(message, config, controller, online, hideReply = true)
                    }
                }
                if (reactions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    reactions.take(5).forEach { item ->
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer,
                            border = surfaceOutline(.4f)) {
                            Text("${faceEmoji(item.emojiId)} ${item.count}", Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (online && !selecting && repeatEnabled) TextButton(onClick = {
                    val expected = config?.let(MessageIdentity::profileKey)
                    scope.launch {
                        repeatBusy = true
                        try {
                            val media = ChatMedia.get(context)
                            val content = JSONArray()
                            MessageContent.parts(message).filter { it.type != "reply" }.forEach { part ->
                                content.put(if (part.type == "image" && part.value("_app_local").isNotBlank()) media.imageSegment(part.value("_app_local"))
                                    else JSONObject().put("type", part.type).put("data", part.data))
                            }
                            controller.sendSegments(content, session, expected)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (failure: Exception) { repeatError = failure.message }
                        finally { repeatBusy = false }
                    }
                }, enabled = !repeatBusy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(26.dp)) { Text("+1", style = MaterialTheme.typography.labelSmall) }
                repeatError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                if (mine && timeEnabled) Text(formatTime(message.timestamp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (mine) {
                Spacer(Modifier.width(8.dp))
                QqAvatar(message.senderId.ifBlank { config?.selfId.orEmpty() }, "我", config, provided = avatar, online = online, click = profile)
            }
        }
        }
    }
}

@Composable
private fun IdentityBadge(text: String) {
    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = .12f), shape = RoundedCornerShape(4.dp)) {
        Text(text, Modifier.padding(horizontal = 4.dp, vertical = 1.dp), maxLines = 1,
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}
