package com.hlz7.jiuli.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolControllerTest {
    private val firstConfig = ProtocolConfig(ProtocolKind.ONEBOT_V11, "https://one.example/api", selfId = "1001")
    private val secondConfig = firstConfig.copy(selfId = "2002")
    private val session = ChatSession("group:42", "room", true)

    @Test fun persistedHistoryIsSeparatedByBotAccountAndOfflineLoad() = runBlocking {
        val repository = MemoryHistory()
        val adapters = mutableListOf<FakeAdapter>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stored = message("first account")
        repository.append(MessageIdentity.profileKey(firstConfig), listOf(stored, message("newest unrelated message", stored.timestamp + 1_000)))
        repository.saveSessions(MessageIdentity.profileKey(firstConfig), listOf(session))
        val controller = controller(repository, listOf(firstConfig, secondConfig), adapters, scope)
        controller.loadOffline(1)
        assertTrue(controller.state.value.sessions.isEmpty())
        controller.loadOffline(0)
        assertEquals(2, repository.messages(MessageIdentity.profileKey(firstConfig), session.id).size)
        val matches = controller.searchSessions("first account")
        assertEquals(listOf(session.id), matches.map { it.id })
        assertEquals("newest unrelated message", matches.single().lastMessage)
        controller.disconnect()
        scope.coroutineContext[Job]?.cancel()
        Unit
    }

    @Test fun searchCanOpenCachedSessionOutsideVisibleSessionPage() = runBlocking {
        val repository = MemoryHistory().apply { visibleSessionLimit = 0 }
        val profile = MessageIdentity.profileKey(firstConfig)
        repository.append(profile, listOf(message("needle in an older cached message")))
        repository.saveSessions(profile, listOf(session))
        val adapters = mutableListOf<FakeAdapter>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = controller(repository, listOf(firstConfig), adapters, scope)
        controller.loadOffline(0)
        assertTrue(controller.state.value.sessions.isEmpty())
        val found = controller.searchSessions("needle").single()
        controller.select(found, profile)
        assertEquals(session.id, controller.state.value.selected?.id)
        assertEquals("needle in an older cached message", controller.state.value.messages.single().text)
        controller.disconnect()
        scope.coroutineContext[Job]?.cancel()
        Unit
    }

    @Test fun clearingSessionInvalidatesLateServerHistoryResponse() = runBlocking {
        val repository = MemoryHistory()
        val adapters = mutableListOf<FakeAdapter>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = controller(repository, listOf(firstConfig), adapters, scope)
        controller.connect(0)
        waitUntil { controller.state.value.sessions.any { it.id == session.id } }
        val adapter = adapters.single()
        val select = async { controller.select(session) }
        adapter.historyStarted.await()
        assertTrue(controller.clearSelectedHistory())
        adapter.historyResponse.complete(listOf(message("late server history")))
        select.await()
        assertTrue(repository.messages(MessageIdentity.profileKey(firstConfig), session.id).isEmpty())
        assertNull(controller.state.value.selected)
        assertTrue(controller.state.value.sessions.none { it.id == session.id })
        controller.disconnect()
        scope.coroutineContext[Job]?.cancel()
        Unit
    }

    @Test fun clearingHistoryInvalidatesLateSendAcknowledgement() = runBlocking {
        for (clearAll in listOf(false, true)) {
            val repository = MemoryHistory()
            val adapters = mutableListOf<FakeAdapter>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val controller = controller(repository, listOf(firstConfig), adapters, scope)
                controller.connect(0)
                waitUntil { controller.state.value.sessions.any { it.id == session.id } }
                val adapter = adapters.single()
                adapter.historyResponse.complete(emptyList())
                controller.select(session)
                adapter.delaySend = true
                val pending = async { controller.send("pending send") }
                adapter.sendStarted.await()
                assertTrue(if (clearAll) controller.clearAllHistory() else controller.clearSelectedHistory())
                adapter.sendResponse.complete(Result.success(message("pending send").copy(id = "ack-1", isOutgoing = true)))
                assertTrue(pending.await())
                assertTrue(repository.messages(MessageIdentity.profileKey(firstConfig), session.id).isEmpty())
                assertTrue(controller.state.value.messages.isEmpty())
                assertTrue(controller.state.value.sessions.isEmpty())
                assertFalse(controller.state.value.sending)
                controller.disconnect()
            } finally {
                scope.coroutineContext[Job]?.cancel()
            }
        }
        Unit
    }

    @Test fun callbacksFromPreviousAccountCannotEnterCurrentHistory() = runBlocking {
        val repository = MemoryHistory()
        val adapters = mutableListOf<FakeAdapter>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = controller(repository, listOf(firstConfig, secondConfig), adapters, scope)
        controller.connect(0)
        waitUntil { adapters.isNotEmpty() }
        val old = adapters.first()
        controller.connect(1)
        waitUntil { adapters.size == 2 }
        old.emitLate(message("stale callback"))
        delay(30)
        assertTrue(repository.messages(MessageIdentity.profileKey(firstConfig), session.id).isEmpty())
        assertTrue(repository.messages(MessageIdentity.profileKey(secondConfig), session.id).isEmpty())
        controller.disconnect()
        scope.coroutineContext[Job]?.cancel()
        Unit
    }

    private fun controller(repository: MemoryHistory, configs: List<ProtocolConfig>, adapters: MutableList<FakeAdapter>, scope: CoroutineScope) =
        ProtocolController(repository, configs, {}, { FakeAdapter().apply { sessions = listOf(session) }.also(adapters::add) }, scope)

    private suspend fun waitUntil(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            delay(10)
        }
        assertTrue("Timed out waiting for controller state", condition())
    }

    private fun message(text: String, timestamp: Long = System.currentTimeMillis()) = MessageEnvelope("", session.id, "9", "sender", text, false, timestamp)

    private class FakeAdapter : ProtocolAdapter {
        override val name = "fake"
        private val status = kotlinx.coroutines.flow.MutableStateFlow("已连接")
        override val connection = status
        private var callback: ((MessageEnvelope) -> Unit)? = null
        private var lastCallback: ((MessageEnvelope) -> Unit)? = null
        var sessions = emptyList<ChatSession>()
        var delaySend = false
        val sendStarted = CompletableDeferred<Unit>()
        val sendResponse = CompletableDeferred<Result<MessageEnvelope>>()
        val historyStarted = CompletableDeferred<Unit>()
        val historyResponse = CompletableDeferred<List<MessageEnvelope>>()

        override suspend fun connect(config: ProtocolConfig, onMessage: (MessageEnvelope) -> Unit) { callback = onMessage; lastCallback = onMessage }
        override suspend fun disconnect() { callback = null; status.value = "未连接" }
        override suspend fun sendMessage(sessionId: String, isGroup: Boolean, message: String): Result<MessageEnvelope> {
            if (!delaySend) return Result.success(MessageEnvelope("", sessionId, "1001", "me", message, true, System.currentTimeMillis()))
            sendStarted.complete(Unit)
            return sendResponse.await()
        }
        override suspend fun getSessions() = Result.success(sessions)
        override suspend fun getHistory(sessionId: String, isGroup: Boolean, limit: Int): Result<List<MessageEnvelope>> {
            historyStarted.complete(Unit)
            return Result.success(historyResponse.await())
        }
        fun emit(message: MessageEnvelope) { callback?.invoke(message) }
        fun emitLate(message: MessageEnvelope) { lastCallback?.invoke(message) }
    }

    private class MemoryHistory : MessageHistoryRepository {
        private val messages = mutableMapOf<Pair<String, String>, List<MessageEnvelope>>()
        private val sessions = mutableMapOf<String, List<ChatSession>>()
        var visibleSessionLimit = Int.MAX_VALUE
        override fun append(profile: String, messages: List<MessageEnvelope>) {
            messages.forEach { message ->
                val key = profile to message.sessionId
                this.messages[key] = mergeMessages(this.messages[key].orEmpty(), listOf(message))
                this.sessions[profile] = mergeSessions(this.sessions[profile].orEmpty(), listOf(ChatSession(message.sessionId, message.sessionId.substringAfter(':'), message.sessionId.startsWith("group:"), message.text, message.timestamp)))
            }
        }
        override fun saveSessions(profile: String, sessions: List<ChatSession>) { this.sessions[profile] = mergeSessions(this.sessions[profile].orEmpty(), sessions) }
        override fun sessions(profile: String) = this.sessions[profile].orEmpty().take(visibleSessionLimit)
        override fun session(profile: String, sessionId: String): ChatSession? =
            this.sessions[profile].orEmpty().firstOrNull { it.id == sessionId }?.let { stored ->
                stored.copy(lastMessage = messages[profile to sessionId].orEmpty().lastOrNull()?.text.orEmpty())
            }
        override fun searchSessions(profile: String, query: String): List<ChatSession> {
            val needle = query.trim()
            return this.sessions[profile].orEmpty().filter { session ->
                session.title.contains(needle, true) || session.id.contains(needle, true) || session.lastMessage.contains(needle, true) ||
                    this.messages[profile to session.id].orEmpty().any { it.text.contains(needle, true) || it.senderName.contains(needle, true) || it.senderId.contains(needle, true) }
            }
        }
        override fun messages(profile: String, sessionId: String, limit: Int) = messages[profile to sessionId].orEmpty().takeLast(limit)
        override fun clearSession(profile: String, sessionId: String) { messages.remove(profile to sessionId); sessions[profile] = sessions(profile).filterNot { it.id == sessionId } }
        override fun clearAll() { messages.clear(); sessions.clear() }
    }
}
