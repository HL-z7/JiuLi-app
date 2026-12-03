package com.hlz7.jiuli.protocol

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class ProtocolUiState(
    val configs: List<ProtocolConfig> = emptyList(), val activeIndex: Int = -1,
    val sessions: List<ChatSession> = emptyList(), val selected: ChatSession? = null,
    val messages: List<MessageEnvelope> = emptyList(), val status: String = "未连接", val error: String? = null,
    val sending: Boolean = false, val historyProfileKey: String? = null,
    val reactions: Map<String, List<ChatReaction>> = emptyMap(),
)

class ProtocolController internal constructor(
    private val historyStore: MessageHistoryRepository,
    initialConfigs: List<ProtocolConfig>,
    private val persistConfigs: (List<ProtocolConfig>) -> Unit,
    private val adapterFactory: (ProtocolKind) -> ProtocolAdapter,
    private val scope: CoroutineScope,
    initialError: String? = null,
    private val incoming: (String, MessageEnvelope, ProtocolConfig?) -> Unit = { _, _, _ -> },
) {
    private class Link(val profile: String, val adapter: ProtocolAdapter)
    private data class ReadTicket(val link: Link?, val profile: String, val epoch: Long, val sessionIdentity: String, val sessionEpoch: Long, val selection: Long)
    private data class SendTicket(val read: ReadTicket, val session: ChatSession, val sequence: Long)

    private val mutable = MutableStateFlow(ProtocolUiState(configs = initialConfigs, error = initialError))
    val state: StateFlow<ProtocolUiState> = mutable
    // Storage and UI changes share one IO gate. Network requests never hold it.
    private val gate = Mutex()
    private val sending = Mutex()
    private var link: Link? = null
    private var connectionJob: Job? = null
    private val sessionEpochs = ConcurrentHashMap<String, Long>()
    @Volatile private var historyEpoch = 0L
    @Volatile private var selectionSequence = 0L
    private var sendSequence = 0L

    suspend fun save(config: ProtocolConfig): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            try {
                ProtocolSecurity.validate(config)
                val configs = mutable.value.configs + config
                persistConfigs(configs)
                mutable.value = mutable.value.copy(configs = configs, error = null)
                true
            } catch (failure: Exception) {
                fail(failure, "保存连接失败")
                false
            }
        }
    }

    suspend fun update(index: Int, config: ProtocolConfig): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            val previous = mutable.value.configs.getOrNull(index) ?: return@withLock false
            try {
                ProtocolSecurity.validate(config)
                val configs = mutable.value.configs.toMutableList().apply { this[index] = config }
                persistConfigs(configs)
                val profile = runCatching { MessageIdentity.profileKey(previous) }.getOrNull()
                if (mutable.value.activeIndex == index) detach()
                val clearView = profile != null && mutable.value.historyProfileKey == profile
                mutable.value = mutable.value.copy(configs = configs, error = null,
                    historyProfileKey = if (clearView) null else mutable.value.historyProfileKey,
                    sessions = if (clearView) emptyList() else mutable.value.sessions,
                    selected = if (clearView) null else mutable.value.selected,
                    messages = if (clearView) emptyList() else mutable.value.messages)
                if (clearView) selectionSequence++
                true
            } catch (failure: Exception) {
                fail(failure, "更新连接失败")
                false
            }
        }
    }

    suspend fun remove(index: Int) = withContext(Dispatchers.IO) {
        gate.withLock {
            val previous = mutable.value.configs.getOrNull(index) ?: return@withLock
            try {
                val configs = mutable.value.configs.toMutableList().apply { removeAt(index) }
                persistConfigs(configs)
                val profile = runCatching { MessageIdentity.profileKey(previous) }.getOrNull()
                if (mutable.value.activeIndex == index) detach()
                val active = mutable.value.activeIndex.let { if (it > index) it - 1 else it }
                val clearView = profile != null && mutable.value.historyProfileKey == profile
                mutable.value = mutable.value.copy(configs = configs, activeIndex = active, error = null,
                    historyProfileKey = if (clearView) null else mutable.value.historyProfileKey,
                    sessions = if (clearView) emptyList() else mutable.value.sessions,
                    selected = if (clearView) null else mutable.value.selected,
                    messages = if (clearView) emptyList() else mutable.value.messages)
                if (clearView) selectionSequence++
            } catch (failure: Exception) { fail(failure, "删除连接失败") }
        }
    }

    suspend fun connect(index: Int) = withContext(Dispatchers.IO) {
        val current = gate.withLock {
            val config = mutable.value.configs.getOrNull(index) ?: return@withLock null
            try {
                ProtocolSecurity.validate(config)
                val profile = MessageIdentity.profileKey(config)
                detach()
                val cached = historyStore.sessions(profile)
                val next = Link(profile, adapterFactory(config.kind))
                link = next
                mutable.value = mutable.value.copy(activeIndex = index, historyProfileKey = profile,
                    sessions = cached, selected = null, messages = emptyList(), sending = false, status = "正在连接", error = null)
                next.adapter.connect(config) { message -> enqueueMessage(next, message) }
                connectionJob = scope.launch {
                    next.adapter.connection.collect { status ->
                        gate.withLock { if (link === next) mutable.value = mutable.value.copy(status = status) }
                    }
                }
                next
            } catch (failure: Exception) {
                detach()
                mutable.value = mutable.value.copy(status = "连接失败")
                fail(failure, "无法连接协议端")
                null
            }
        }
        if (current != null) scope.launch { refreshFor(current) }
    }

    suspend fun loadOffline(index: Int) = withContext(Dispatchers.IO) {
        gate.withLock {
            val config = mutable.value.configs.getOrNull(index) ?: return@withLock
            try {
                val profile = MessageIdentity.profileKey(config)
                val cached = historyStore.sessions(profile)
                detach()
                mutable.value = mutable.value.copy(historyProfileKey = profile, sessions = cached,
                    selected = null, messages = emptyList(), status = "离线记录", error = null)
            } catch (failure: Exception) { fail(failure, "读取离线记录失败") }
        }
    }

    private fun enqueueMessage(current: Link, message: MessageEnvelope) {
        val identity = sessionIdentity(current.profile, message.sessionId)
        val versions = synchronized(sessionEpochs) { historyEpoch to (sessionEpochs[identity] ?: 0L) }
        scope.launch {
            gate.withLock {
                val stillCurrent = synchronized(sessionEpochs) {
                    link === current && historyEpoch == versions.first && (sessionEpochs[identity] ?: 0L) == versions.second
                }
                if (stillCurrent) {
                    ChatReactions.change(message)?.let {
                        updateReaction(it.key, it.reactions)
                        return@withLock
                    }
                    accept(current.profile, listOf(message))
                    val config = mutable.value.configs.firstOrNull { MessageIdentity.profileKey(it) == current.profile }
                    runCatching { incoming(current.profile, message, config) }
                }
            }
        }
    }

    private fun updateReaction(key: String, value: List<ChatReaction>) {
        val saved = LinkedHashMap(mutable.value.reactions)
        saved.remove(key)
        if (value.isNotEmpty()) saved[key] = value
        while (saved.size > 600) saved.remove(saved.keys.first())
        mutable.value = mutable.value.copy(reactions = saved)
    }

    private fun accept(profile: String, messages: List<MessageEnvelope>) {
        if (messages.isEmpty()) return
        var error: String? = null
        val recalled = messages.mapNotNull { message ->
            runCatching { org.json.JSONObject(message.rawJson).optString("_app_recall") }.getOrNull()
                ?.takeIf(String::isNotBlank)?.let { message.sessionId to it }
        }.toSet()
        try {
            recalled.forEach { (session, id) -> historyStore.redact(profile, session, id) }
            historyStore.append(profile, messages)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = failure.message ?: "加密保存消息失败"
        }
        val snapshot = mutable.value
        mutable.value = snapshot.copy(
            sessions = mergeSessions(snapshot.sessions, messages.map(::sessionOf)),
            messages = mergeMessages(snapshot.messages.map {
                if ((it.sessionId to it.id) in recalled) it.copy(text = "[消息已撤回]", rawJson = """{"recalled":true}""") else it
            }, messages.filter { it.sessionId == snapshot.selected?.id }),
            error = error ?: snapshot.error,
        )
    }

    suspend fun refreshSessions() = withContext(Dispatchers.IO) {
        val current = gate.withLock {
            val profile = mutable.value.historyProfileKey ?: return@withLock null
            if (link == null) {
                try { mutable.value = mutable.value.copy(sessions = historyStore.sessions(profile), error = null) }
                catch (failure: Exception) { fail(failure, "读取本地会话失败") }
            }
            link
        }
        if (current != null) refreshFor(current)
    }

    suspend fun searchSessions(query: String): List<ChatSession> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext gate.withLock { mutable.value.sessions }
        val ticket = gate.withLock {
            val profile = mutable.value.historyProfileKey ?: return@withLock null
            Triple(profile, historyEpoch, sessionEpochs.toMap())
        } ?: return@withContext emptyList()
        val cached = try {
            historyStore.searchSessions(ticket.first, needle)
        } catch (failure: Exception) {
            gate.withLock { if (mutable.value.historyProfileKey == ticket.first) fail(failure, "搜索本地消息失败") }
            return@withContext emptyList()
        }
        gate.withLock {
            if (mutable.value.historyProfileKey != ticket.first || historyEpoch != ticket.second) return@withLock emptyList()
            val cachedMatches = cached.filter { session ->
                val identity = sessionIdentity(ticket.first, session.id)
                (sessionEpochs[identity] ?: 0L) == (ticket.third[identity] ?: 0L)
            }
            val liveMatches = mutable.value.sessions.filter { session ->
                session.title.contains(needle, true) || session.id.contains(needle, true) || session.lastMessage.contains(needle, true)
            }
            mergeSessions(cachedMatches, liveMatches).take(500)
        }
    }

    private suspend fun refreshFor(current: Link) {
        val ticket = gate.withLock {
            if (link !== current) return
            historyEpoch to sessionEpochs.toMap()
        }
        val result = current.adapter.getSessions()
        gate.withLock {
            if (link !== current || historyEpoch != ticket.first) return@withLock
            result.onSuccess { remote ->
                val currentRemote = remote.filter { session ->
                    val identity = sessionIdentity(current.profile, session.id)
                    (sessionEpochs[identity] ?: 0L) == (ticket.second[identity] ?: 0L)
                }
                try {
                    historyStore.saveSessions(current.profile, currentRemote)
                    mutable.value = mutable.value.copy(sessions = mergeSessions(historyStore.sessions(current.profile),
                        mergeSessions(currentRemote, mutable.value.sessions)), error = null)
                } catch (failure: Exception) { fail(failure, "保存会话缓存失败") }
            }.onFailure { failure -> fail(failure, "读取服务端会话失败") }
        }
    }

    suspend fun select(session: ChatSession, expectedProfile: String? = null) = withContext(Dispatchers.IO) {
        val ticket = gate.withLock {
            val snapshot = mutable.value
            val profile = snapshot.historyProfileKey ?: return@withLock null
            if (expectedProfile != null && expectedProfile != profile) return@withLock null
            try {
                val selected = snapshot.sessions.firstOrNull { it.id == session.id }
                    ?: historyStore.session(profile, session.id)
                    ?: return@withLock null
                selectionSequence++
                val identity = sessionIdentity(profile, session.id)
                val sessionEpoch = sessionEpochs[identity] ?: 0L
                val cached = historyStore.messages(profile, session.id)
                mutable.value = snapshot.copy(selected = selected, messages = cached, error = null)
                link?.adapter?.select(selected)
                ReadTicket(link, profile, historyEpoch, identity, sessionEpoch, selectionSequence)
            } catch (failure: Exception) {
                mutable.value = snapshot.copy(selected = null, messages = emptyList())
                fail(failure, "读取本地消息失败")
                null
            }
        } ?: return@withContext
        val remoteLink = ticket.link ?: return@withContext
        val result = remoteLink.adapter.getHistory(session.id, session.isGroup)
        gate.withLock {
            if (!isCurrent(ticket) || mutable.value.selected?.id != session.id) return@withLock
            result.onSuccess { remote -> accept(ticket.profile, remote.filter { it.sessionId == session.id }) }
                .onFailure { failure -> fail(failure, "读取服务端消息失败") }
        }
        if (session.isGroup && remoteLink.adapter is IcqqWebAdapter) scope.launch {
            val data = remoteLink.adapter.action("reactions", session, org.json.JSONObject()).getOrNull()?.optJSONObject("reactions")
                ?: return@launch
            val history = data.keys().asSequence().take(500).mapNotNull { seq ->
                if (ChatReactions.sequence(seq).isEmpty()) return@mapNotNull null
                val rows = data.optJSONArray(seq) ?: return@mapNotNull null
                val reactions = ChatReactions.summary(rows).ifEmpty { return@mapNotNull null }
                ChatReactions.key(session.id, seq) to reactions
            }.toMap()
            if (history.isEmpty()) return@launch
            gate.withLock {
                if (!isCurrent(ticket) || mutable.value.selected?.id != session.id) return@withLock
                val saved = history + mutable.value.reactions
                mutable.value = mutable.value.copy(reactions = saved.entries.toList().takeLast(600).associate { it.toPair() })
            }
        }
    }

    suspend fun clearSelectedHistory(): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            val snapshot = mutable.value
            val profile = snapshot.historyProfileKey ?: return@withLock false
            val session = snapshot.selected ?: return@withLock false
            try {
                historyStore.clearSession(profile, session.id)
                link?.adapter?.clearHistory(session.id)
                sessionEpochs[sessionIdentity(profile, session.id)] = (sessionEpochs[sessionIdentity(profile, session.id)] ?: 0L) + 1L
                selectionSequence++
                mutable.value = snapshot.copy(sessions = snapshot.sessions.filterNot { it.id == session.id },
                    selected = null, messages = emptyList(), error = null)
                true
            } catch (failure: Exception) { fail(failure, "清空会话记录失败"); false }
        }
    }

    suspend fun clearAllHistory(): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            try {
                historyStore.clearAll()
                link?.adapter?.clearHistory(null)
                historyEpoch++
                selectionSequence++
                mutable.value = mutable.value.copy(sessions = emptyList(), selected = null, messages = emptyList(), error = null)
                true
            } catch (failure: Exception) { fail(failure, "清空全部记录失败"); false }
        }
    }

    suspend fun send(text: String): Boolean {
        if (text.isBlank()) return false
        return sendSegments(org.json.JSONArray().put(MessageContent.segment("text", "text", text)))
    }

    suspend fun sendSegments(segments: org.json.JSONArray, target: ChatSession? = null,
                             expectedProfile: String? = null): Boolean = withContext(Dispatchers.IO) {
        require(segments.length() in 1..1000) { "消息段数量无效" }
        if (!sending.tryLock()) return@withContext false
        var ticket: SendTicket? = null
        try {
            ticket = gate.withLock {
                val snapshot = mutable.value
                val current = link ?: return@withLock null
                val session = target ?: snapshot.selected ?: return@withLock null
                if (snapshot.activeIndex < 0 || (expectedProfile != null && current.profile != expectedProfile)) return@withLock null
                sendSequence++
                mutable.value = snapshot.copy(sending = true, error = null)
                SendTicket(ReadTicket(current, current.profile, historyEpoch,
                    sessionIdentity(current.profile, session.id), sessionEpochs[sessionIdentity(current.profile, session.id)] ?: 0L, selectionSequence), session, sendSequence)
            }
            val request = ticket ?: return@withContext false
            val result = request.read.link!!.adapter.sendSegments(request.session, segments)
            gate.withLock {
                if (link === request.read.link && isEpochCurrent(request.read)) {
                    result.onSuccess { message -> accept(request.read.profile, listOf(message)) }
                        .onFailure { failure -> fail(failure, "发送失败") }
                }
            }
            result.isSuccess
        } finally {
            try {
                withContext(NonCancellable) {
                    gate.withLock {
                        if (ticket != null && sendSequence == ticket.sequence && link === ticket.read.link) {
                            mutable.value = mutable.value.copy(sending = false)
                        }
                    }
                }
            } finally { sending.unlock() }
        }
    }

    suspend fun action(name: String, session: ChatSession? = state.value.selected,
                       params: org.json.JSONObject = org.json.JSONObject(),
                       expectedProfile: String? = null): Result<org.json.JSONObject> = withContext(Dispatchers.IO) {
        val current = gate.withLock {
            link?.takeIf { expectedProfile == null || it.profile == expectedProfile }
        } ?: return@withContext Result.failure(IllegalStateException("连接已切换或未连接，请重新打开此操作"))
        val result = current.adapter.action(name, session, params)
        gate.withLock {
            if (link === current) {
                result.onFailure { fail(it, "协议操作失败") }
                result.onSuccess { mutable.value = mutable.value.copy(error = null) }
                if (name == "reaction" && session != null) {
                    val seq = ChatReactions.sequence(params.optString("seq"))
                    val rows = result.getOrNull()?.optJSONArray("reactions")
                    if (seq.isNotBlank() && rows != null) updateReaction(ChatReactions.key(session.id, seq), ChatReactions.summary(rows))
                }
                if (name == "recall" && result.isSuccess && session != null) {
                    val id = params.optString("message_id")
                    historyStore.redact(current.profile, session.id, id)
                    mutable.value = mutable.value.copy(messages = mutable.value.messages.map {
                        if (it.id == id && it.sessionId == session.id) it.copy(text = "[消息已撤回]", rawJson = """{"recalled":true}""") else it
                    })
                }
            }
        }
        result
    }

    suspend fun openSession(qq: String, group: Boolean) = withContext(Dispatchers.IO) {
        require(qq.matches(Regex("[1-9][0-9]{0,18}"))) { "会话编号必须为数字" }
        val session = gate.withLock {
            val profile = mutable.value.historyProfileKey ?: error("请先选择协议连接或离线账号")
            val item = ChatSession("${if (group) "group" else "private"}:$qq", qq, group)
            historyStore.saveSessions(profile, listOf(item))
            mutable.value = mutable.value.copy(sessions = mergeSessions(mutable.value.sessions, listOf(item)))
            item
        }
        session
    }

    private fun isEpochCurrent(ticket: ReadTicket): Boolean =
        mutable.value.historyProfileKey == ticket.profile && historyEpoch == ticket.epoch &&
            (sessionEpochs[ticket.sessionIdentity] ?: 0L) == ticket.sessionEpoch

    private fun isCurrent(ticket: ReadTicket): Boolean = link === ticket.link && isEpochCurrent(ticket) &&
        selectionSequence == ticket.selection

    private fun sessionIdentity(profile: String, sessionId: String): String = "$profile:${MessageIdentity.sessionKey(sessionId)}"

    private fun fail(failure: Throwable, fallback: String) {
        if (failure is CancellationException) throw failure
        mutable.value = mutable.value.copy(error = failure.message ?: fallback)
    }

    private suspend fun detach() {
        val previous = link
        link = null
        selectionSequence++
        connectionJob?.cancel()
        connectionJob = null
        mutable.value = mutable.value.copy(activeIndex = -1, sending = false, status = "离线记录", reactions = emptyMap())
        previous?.adapter?.disconnect()
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) { gate.withLock { detach() } }

    companion object {
        @Volatile private var instance: ProtocolController? = null
        fun get(context: Context): ProtocolController = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val loaded = runCatching { ProtocolSecurity.load(app) }
                ProtocolController(MessageHistoryStore(app), loaded.getOrDefault(emptyList()),
                    { configs -> ProtocolSecurity.save(app, configs) }, { kind ->
                        when (kind) {
                            ProtocolKind.ONEBOT_V11, ProtocolKind.NAPCAT -> OneBotV11Adapter()
                            ProtocolKind.ICQQ_WEB -> IcqqWebAdapter()
                        }
                    }, CoroutineScope(SupervisorJob() + Dispatchers.IO), loaded.exceptionOrNull()?.message,
                    { profile, message, config ->
                        SessionPreferences.get(app).incoming(profile, message)
                        MessageNotifications.show(app, profile, message, config)
                    })
            }.also { instance = it }
        }
    }
}
