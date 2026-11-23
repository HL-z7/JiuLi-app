package com.hlz7.jiuli.protocol

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ProtocolUiState(
    val configs: List<ProtocolConfig> = emptyList(), val activeIndex: Int = -1,
    val sessions: List<ChatSession> = emptyList(), val selected: ChatSession? = null,
    val messages: List<MessageEnvelope> = emptyList(), val status: String = "未连接", val error: String? = null,
    val sending: Boolean = false,
)

class ProtocolController private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val loaded = runCatching { ProtocolSecurity.load(appContext) }
    private val mutable = MutableStateFlow(ProtocolUiState(configs = loaded.getOrDefault(emptyList()), error = loaded.exceptionOrNull()?.message))
    val state: StateFlow<ProtocolUiState> = mutable
    @Volatile private var adapter: ProtocolAdapter? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connectionJob: Job? = null
    private val connections = Mutex()
    private val configMutations = Mutex()
    private val sending = Mutex()

    suspend fun save(config: ProtocolConfig): Boolean = withContext(Dispatchers.IO) {
        configMutations.withLock {
            runCatching {
                ProtocolSecurity.validate(config)
                val configs = mutable.value.configs + config
                ProtocolSecurity.save(appContext, configs)
                mutable.update { it.copy(configs = configs, error = null) }
                true
            }.getOrElse { failure -> mutable.update { it.copy(error = failure.message ?: "保存连接失败") }; false }
        }
    }

    suspend fun remove(index: Int) = withContext(Dispatchers.IO) {
        configMutations.withLock {
            val configs = mutable.value.configs.toMutableList()
            if (index !in configs.indices) return@withLock
            configs.removeAt(index)
            try {
                ProtocolSecurity.save(appContext, configs)
            } catch (failure: Exception) {
                mutable.update { it.copy(error = failure.message ?: "删除连接失败") }
                return@withLock
            }
            connections.withLock {
                disconnectCurrent()
                mutable.update { it.copy(configs = configs, error = null) }
            }
        }
    }

    suspend fun connect(index: Int) = withContext(Dispatchers.IO) {
        connections.withLock {
            val cfg = mutable.value.configs.getOrNull(index) ?: return@withLock
            disconnectCurrent()
            val next = when (cfg.kind) {
                ProtocolKind.ONEBOT_V11, ProtocolKind.NAPCAT -> OneBotV11Adapter()
                ProtocolKind.ICQQ_WEB -> IcqqWebAdapter()
            }
            adapter = next
            mutable.update { it.copy(activeIndex = index, status = "正在连接", error = null) }
            try {
                next.connect(cfg) { message -> if (adapter === next) receive(message) }
                connectionJob = scope.launch {
                    next.connection.collect { status -> if (adapter === next) mutable.update { it.copy(status = status) } }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                next.disconnect()
                adapter = null
                throw cancelled
            } catch (failure: Exception) {
                next.disconnect()
                adapter = null
                mutable.update { it.copy(activeIndex = -1, status = "连接失败", error = failure.message ?: "无法连接") }
            }
        }
    }

    private fun receive(message: MessageEnvelope) {
        mutable.update { snapshot ->
            val sessions = if (snapshot.sessions.any { it.id == message.sessionId }) {
                snapshot.sessions.map { if (it.id == message.sessionId) it.copy(lastMessage = message.text, updatedAt = message.timestamp) else it }
            } else snapshot.sessions + ChatSession(message.sessionId, message.sessionId.substringAfter(':'), message.sessionId.startsWith("group:"), message.text, message.timestamp)
            val messages = if (snapshot.selected?.id == message.sessionId && snapshot.messages.none { message.id.isNotBlank() && it.id == message.id }) {
                (snapshot.messages + message).takeLast(500)
            } else snapshot.messages
            snapshot.copy(messages = messages, sessions = sessions)
        }
    }

    suspend fun refreshSessions() {
        val current = adapter ?: return
        current.getSessions().onSuccess { list ->
            if (adapter === current) mutable.update { state ->
                state.copy(sessions = (list.map { session -> state.sessions.find { it.id == session.id }?.copy(title = session.title) ?: session }
                    + state.sessions.filter { old -> list.none { it.id == old.id } }), error = null)
            }
        }.onFailure { error -> if (adapter === current) mutable.update { it.copy(error = error.message ?: "读取会话失败") } }
    }

    suspend fun select(session: ChatSession) {
        val current = adapter ?: return
        mutable.update { it.copy(selected = session, messages = emptyList(), error = null) }
        current.select(session)
        current.getHistory(session.id, session.isGroup).onSuccess { history ->
            if (adapter === current) mutable.update {
                if (it.selected?.id == session.id) it.copy(messages = (history + it.messages).distinctBy { m -> m.id.ifBlank { "${m.timestamp}:${m.senderId}:${m.text}" } }.takeLast(500)) else it
            }
        }.onFailure { error -> if (adapter === current) mutable.update { it.copy(error = error.message ?: "读取消息失败") } }
    }

    suspend fun send(text: String): Boolean {
        if (!sending.tryLock()) return false
        try {
            val current = adapter ?: return false
            val session = mutable.value.selected ?: return false
            mutable.update { it.copy(sending = true) }
            val result = current.sendMessage(session.id, session.isGroup, text)
            if (adapter !== current) return result.isSuccess
            result.onSuccess { receive(it); mutable.update { it.copy(error = null) } }
                .onFailure { error -> mutable.update { it.copy(error = error.message ?: "发送失败") } }
            return result.isSuccess
        } finally { mutable.update { it.copy(sending = false) }; sending.unlock() }
    }

    private suspend fun disconnectCurrent() {
        val previous = adapter
        adapter = null
        connectionJob?.cancel()
        previous?.disconnect()
        mutable.update { it.copy(activeIndex = -1, status = "未连接", sessions = emptyList(), selected = null, messages = emptyList()) }
    }

    suspend fun disconnect() = connections.withLock { disconnectCurrent() }

    companion object {
        @Volatile private var instance: ProtocolController? = null
        fun get(context: Context): ProtocolController = instance ?: synchronized(this) {
            instance ?: ProtocolController(context).also { instance = it }
        }
    }
}
