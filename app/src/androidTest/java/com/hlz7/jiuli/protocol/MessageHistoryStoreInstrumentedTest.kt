package com.hlz7.jiuli.protocol

import android.app.Activity
import android.app.Instrumentation
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.util.Base64
import android.util.Log
import java.io.File

class MessageHistoryStoreInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        Log.i("JiuLiHistoryTest", "instrumentation created")
        start()
    }

    override fun onStart() {
        Log.i("JiuLiHistoryTest", "instrumentation started")
        val results = Bundle()
        try {
            Log.i("JiuLiHistoryTest", "store verification started")
            verifyStore(targetContext)
            Log.i("JiuLiHistoryTest", "store verification passed")
            results.putString("result", "AES-GCM SQLite persistence, isolation, dedupe, clear, tamper checks passed")
            finish(Activity.RESULT_OK, results)
        } catch (failure: Throwable) {
            results.putString("error", failure.stackTraceToString().take(8000))
            finish(Activity.RESULT_CANCELED, results)
        }
    }

    private fun verifyStore(context: android.content.Context) {
        val name = "history-instrumented-${System.nanoTime()}.db"
        val first = ProtocolConfig(ProtocolKind.ONEBOT_V11, "https://one.example/api", selfId = "1001")
        val second = first.copy(selfId = "2002")
        val profile1 = MessageIdentity.profileKey(first)
        val profile2 = MessageIdentity.profileKey(second)
        val sessionId = "group:4242"
        val marker = "plaintext-must-not-appear-${System.nanoTime()}"
        val message = MessageEnvelope("server-1", sessionId, "9", marker, marker, false, 1_700_000_000_000, "{\"private\":\"$marker\"}")
        val session = ChatSession(sessionId, marker, true, marker, message.timestamp)
        var store: MessageHistoryStore? = null
        context.deleteDatabase(name)
        try {
            store = MessageHistoryStore(context, name)
            store.append(profile1, listOf(message, message.copy(text = "duplicate echo with same server id")))
            store.saveSessions(profile1, listOf(session))
            store.append(profile2, listOf(message.copy(id = "server-2", senderName = "other account")))
            val searchSession = "private:9001"
            store.saveSessions(profile1, listOf(ChatSession(searchSession, "history search fixture", false)))
            store.append(profile1, listOf(
                MessageEnvelope("old-search", searchSession, "77", "sender", "needle-only-in-old-message", false, 1_700_000_000_000),
                MessageEnvelope("new-search", searchSession, "77", "sender", "latest message", false, 1_700_000_001_000),
            ))
            store.close()
            store = null

            val dbFile = context.getDatabasePath(name)
            val databaseText = File(dbFile.path).readBytes().toString(Charsets.ISO_8859_1)
            check(!databaseText.contains(marker)) { "SQLite must not contain plaintext payload or session title" }

            store = MessageHistoryStore(context, name)
            check(store.messages(profile1, sessionId).size == 1) { "Protocol message IDs must deduplicate" }
            val restored = store.messages(profile1, sessionId).single()
            check(restored.text == marker) { "Message text must survive database reopen" }
            check(org.json.JSONObject(restored.rawJson).getString("private") == marker) { "Raw event must survive reopen" }
            check(store.sessions(profile1).single { it.id == sessionId }.title == marker) { "Session metadata must survive database reopen" }
            val historicalHit = store.searchSessions(profile1, "needle-only-in-old-message")
            check(historicalHit.any { it.id == searchSession && it.lastMessage == "latest message" }) {
                "Search must match older cached messages while retaining the session's latest preview"
            }
            check(store.messages(profile2, sessionId).size == 1) { "Profiles must remain isolated" }
            store.clearSession(profile1, sessionId)
            check(store.messages(profile1, sessionId).isEmpty()) { "Cleared profile session must be empty" }
            check(store.messages(profile2, sessionId).size == 1) { "Clearing one profile must preserve another" }
            store.close()
            store = null

            store = MessageHistoryStore(context, name)
            check(store.messages(profile2, sessionId).size == 1) { "Other account must persist across reopen" }
            store.clearAll()
            check(store.sessions(profile1).isEmpty() && store.sessions(profile2).isEmpty()) { "Clear-all must remove all profiles" }
            store.close()
            store = null

            store = MessageHistoryStore(context, name)
            store.append(profile1, listOf(message))
            store.close()
            store = null
            val raw = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
            val identity = arrayOf(profile1, MessageIdentity.sessionKey(sessionId))
            val encoded = raw.rawQuery("SELECT payload FROM messages WHERE profile_key=? AND session_key=?", identity).use { cursor ->
                check(cursor.moveToFirst()) { "Expected a stored ciphertext before tampering" }
                cursor.getString(0)
            }
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            raw.execSQL("UPDATE messages SET payload=? WHERE profile_key=? AND session_key=?",
                arrayOf(Base64.encodeToString(bytes, Base64.NO_WRAP), *identity))
            raw.close()
            store = MessageHistoryStore(context, name)
            check(runCatching { store.messages(profile1, sessionId) }.isFailure) { "Tampered ciphertext must fail authentication" }
        } finally {
            store?.close()
            context.deleteDatabase(name)
        }
    }
}
