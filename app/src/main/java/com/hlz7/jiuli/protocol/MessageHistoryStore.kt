package com.hlz7.jiuli.protocol

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.Closeable
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MessageHistoryStore(context: Context, databaseName: String = "message_history_v2.db") : MessageHistoryRepository, Closeable {
    private val helper = StoreDb(context.applicationContext, databaseName)
    private val lock = Any()

    override fun append(profile: String, messages: List<MessageEnvelope>) = synchronized(lock) {
        validateProfile(profile)
        if (messages.isEmpty()) return@synchronized
        val db = helper.writableDatabase
        transaction(db) {
            messages.forEach { message ->
                require(message.sessionId.matches(SESSION_ID)) { "消息会话编号无效" }
                val sessionKey = MessageIdentity.sessionKey(message.sessionId)
                val key = MessageIdentity.messageKey(message)
                val exists = db.rawQuery("SELECT 1 FROM messages WHERE profile_key=? AND session_key=? AND message_key=?",
                    arrayOf(profile, sessionKey, key)).use { it.moveToFirst() }
                if (!exists) {
                    val plain = message.toJson().toString()
                    require(plain.toByteArray(Charsets.UTF_8).size <= MAX_MESSAGE_BYTES) { "消息过大，无法保存到本机缓存" }
                    db.insertOrThrow("messages", null, ContentValues().apply {
                        put("profile_key", profile); put("session_key", sessionKey); put("message_key", key)
                        put("timestamp", message.timestamp)
                        put("payload", MessageCipher.encrypt(profile, sessionKey, key, plain))
                    })
                    val previous = readSession(db, profile, sessionKey)
                    writeSession(db, profile, previous?.copy(updatedAt = maxOf(previous.updatedAt, message.timestamp)) ?: sessionOf(message))
                }
            }
            trim(db, profile)
        }
    }

    override fun saveSessions(profile: String, sessions: List<ChatSession>) = synchronized(lock) {
        validateProfile(profile)
        val db = helper.writableDatabase
        transaction(db) {
            sessions.take(5000).forEach { session ->
                require(session.id.matches(SESSION_ID)) { "会话编号无效" }
                val previous = readSession(db, profile, MessageIdentity.sessionKey(session.id))
                writeSession(db, profile, mergeSessions(listOfNotNull(previous), listOf(session)).single())
            }
            trim(db, profile)
        }
    }

    override fun sessions(profile: String): List<ChatSession> = synchronized(lock) {
        validateProfile(profile)
        val db = helper.readableDatabase
        db.query("sessions", arrayOf("session_key"), "profile_key=?", arrayOf(profile), null, null,
            "updated_at DESC,session_key", "500").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val session = readSession(db, profile, cursor.getString(0)) ?: continue
                    val last = messages(profile, session.id, 1).lastOrNull()
                    add(session.copy(lastMessage = last?.text.orEmpty(), updatedAt = last?.timestamp ?: session.updatedAt))
                }
            }.sortedWith(compareByDescending<ChatSession> { it.updatedAt }.thenBy { it.id })
        }
    }

    override fun session(profile: String, sessionId: String): ChatSession? = synchronized(lock) {
        validateProfile(profile)
        require(sessionId.matches(SESSION_ID)) { "会话编号无效" }
        val key = MessageIdentity.sessionKey(sessionId)
        val stored = readSession(helper.readableDatabase, profile, key) ?: return@synchronized null
        val latest = messages(profile, sessionId, 1).lastOrNull()
        stored.copy(lastMessage = latest?.text.orEmpty(), updatedAt = latest?.timestamp ?: stored.updatedAt)
    }

    override fun searchSessions(profile: String, query: String): List<ChatSession> = synchronized(lock) {
        validateProfile(profile)
        val needle = query.trim().lowercase(java.util.Locale.ROOT)
        if (needle.isEmpty()) return@synchronized sessions(profile)
        val db = helper.readableDatabase
        val values = LinkedHashMap<String, ChatSession>()
        db.query("sessions", arrayOf("session_key"), "profile_key=?", arrayOf(profile), null, null,
            "updated_at DESC,session_key", "5000").use { cursor ->
            while (cursor.moveToNext()) {
                val key = cursor.getString(0)
                readSession(db, profile, key)?.let { values[key] = it }
            }
        }
        val matched = HashSet<String>()
        val latestBySession = HashMap<String, MessageEnvelope>()
        db.query("messages", arrayOf("session_key", "message_key", "payload"), "profile_key=?", arrayOf(profile),
            null, null, "timestamp DESC,rowid DESC", "5000").use { cursor ->
            while (cursor.moveToNext()) {
                val sessionKey = cursor.getString(0)
                val needsPreview = sessionKey !in latestBySession
                val needsMatch = sessionKey !in matched
                if (!needsPreview && !needsMatch) continue
                val message = messageEnvelopeFromJson(JSONObject(MessageCipher.decrypt(profile, sessionKey,
                    cursor.getString(1), cursor.getString(2))))
                check(message.sessionId.matches(SESSION_ID) && MessageIdentity.sessionKey(message.sessionId) == sessionKey) {
                    "本地消息身份校验失败"
                }
                if (needsPreview) latestBySession[sessionKey] = message
                if (needsMatch && ((values[sessionKey]?.let { contains(it, needle) } == true) || contains(message, needle))) {
                    matched += sessionKey
                }
            }
        }
        values.filter { (key, session) -> key in matched || contains(session, needle) }
            .map { (key, session) ->
                val latest = latestBySession[key]
                session.copy(lastMessage = latest?.text.orEmpty(), updatedAt = latest?.timestamp ?: session.updatedAt)
            }
            .take(500)
    }

    private fun contains(session: ChatSession, needle: String): Boolean =
        session.title.contains(needle, ignoreCase = true) || session.id.contains(needle, ignoreCase = true)

    private fun contains(message: MessageEnvelope, needle: String): Boolean =
        message.text.contains(needle, ignoreCase = true) || message.senderName.contains(needle, ignoreCase = true) ||
            message.senderId.contains(needle, ignoreCase = true)

    override fun messages(profile: String, sessionId: String, limit: Int): List<MessageEnvelope> = synchronized(lock) {
        validateProfile(profile)
        require(sessionId.matches(SESSION_ID)) { "会话编号无效" }
        val sessionKey = MessageIdentity.sessionKey(sessionId)
        helper.readableDatabase.query("messages", arrayOf("message_key", "payload"), "profile_key=? AND session_key=?",
            arrayOf(profile, sessionKey), null, null, "timestamp DESC,rowid DESC", limit.coerceIn(1, 500).toString()).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val key = cursor.getString(0)
                    val message = messageEnvelopeFromJson(JSONObject(MessageCipher.decrypt(profile, sessionKey, key, cursor.getString(1))))
                    check(message.sessionId == sessionId && MessageIdentity.messageKey(message) == key) { "本地消息身份校验失败" }
                    add(message)
                }
            }.asReversed()
        }
    }

    override fun clearSession(profile: String, sessionId: String) = synchronized(lock) {
        validateProfile(profile)
        require(sessionId.matches(SESSION_ID)) { "会话编号无效" }
        val db = helper.writableDatabase
        val args = arrayOf(profile, MessageIdentity.sessionKey(sessionId))
        transaction(db) {
            db.delete("messages", "profile_key=? AND session_key=?", args)
            db.delete("sessions", "profile_key=? AND session_key=?", args)
        }
    }

    override fun clearAll() = synchronized(lock) {
        val db = helper.writableDatabase
        transaction(db) { db.delete("messages", null, null); db.delete("sessions", null, null) }
    }

    override fun redact(profile: String, sessionId: String, messageId: String) = synchronized(lock) {
        validateProfile(profile)
        require(sessionId.matches(SESSION_ID))
        val sessionKey = MessageIdentity.sessionKey(sessionId)
        val key = MessageIdentity.messageKey(MessageEnvelope(messageId, sessionId, "", "", "", false, 0))
        val database = helper.writableDatabase
        val args = arrayOf(profile, sessionKey, key)
        database.query("messages", arrayOf("payload"), "profile_key=? AND session_key=? AND message_key=?", args, null, null, null).use { row ->
            if (row.moveToFirst()) {
                val old = messageEnvelopeFromJson(JSONObject(MessageCipher.decrypt(profile, sessionKey, key, row.getString(0))))
                val message = old.copy(text = "[消息已撤回]", rawJson = """{"recalled":true}""")
                database.update("messages", ContentValues().apply {
                    put("payload", MessageCipher.encrypt(profile, sessionKey, key, message.toJson().toString()))
                }, "profile_key=? AND session_key=? AND message_key=?", args)
            }
        }
        Unit
    }

    override fun close() = synchronized(lock) { helper.close() }

    private fun readSession(db: SQLiteDatabase, profile: String, sessionKey: String): ChatSession? =
        db.query("sessions", arrayOf("payload", "updated_at"), "profile_key=? AND session_key=?", arrayOf(profile, sessionKey), null, null, null).use { row ->
            if (!row.moveToFirst()) return@use null
            val obj = JSONObject(MessageCipher.decrypt(profile, sessionKey, "session", row.getString(0)))
            val id = obj.getString("sessionId")
            check(id.matches(SESSION_ID) && MessageIdentity.sessionKey(id) == sessionKey) { "本地会话身份校验失败" }
            ChatSession(id, obj.getString("title"), obj.getBoolean("isGroup"), updatedAt = row.getLong(1), avatar = obj.optString("avatar"))
        }

    private fun writeSession(db: SQLiteDatabase, profile: String, session: ChatSession) {
        val key = MessageIdentity.sessionKey(session.id)
        val plain = JSONObject().put("sessionId", session.id).put("title", session.title.take(512))
            .put("isGroup", session.isGroup).put("avatar", session.avatar.take(4096)).toString()
        db.insertOrThrow("sessions", null, ContentValues().apply {
            put("profile_key", profile); put("session_key", key); put("updated_at", session.updatedAt)
            put("payload", MessageCipher.encrypt(profile, key, "session", plain))
        })
    }

    private fun trim(db: SQLiteDatabase, profile: String) {
        db.execSQL("DELETE FROM sessions WHERE profile_key=? AND rowid NOT IN (SELECT rowid FROM sessions WHERE profile_key=? ORDER BY updated_at DESC,rowid DESC LIMIT 5000)", arrayOf(profile, profile))
        db.execSQL("DELETE FROM messages WHERE profile_key=? AND session_key NOT IN (SELECT session_key FROM sessions WHERE profile_key=?)", arrayOf(profile, profile))
        db.execSQL("DELETE FROM messages WHERE profile_key=? AND rowid NOT IN (SELECT rowid FROM messages WHERE profile_key=? ORDER BY timestamp DESC,rowid DESC LIMIT 5000)", arrayOf(profile, profile))
        while (payloadBytes(db, profile) > MAX_PROFILE_BYTES) {
            val removed = db.delete("messages", "rowid IN (SELECT rowid FROM messages WHERE profile_key=? ORDER BY timestamp,rowid LIMIT 100)", arrayOf(profile))
            check(removed > 0) { "本地会话缓存超过容量限制" }
        }
    }

    private fun payloadBytes(db: SQLiteDatabase, profile: String): Long = db.rawQuery(
        "SELECT COALESCE(SUM(size),0) FROM (SELECT LENGTH(payload) AS size FROM messages WHERE profile_key=? UNION ALL SELECT LENGTH(payload) AS size FROM sessions WHERE profile_key=?)",
        arrayOf(profile, profile)
    ).use { it.moveToFirst(); it.getLong(0) }

    private fun validateProfile(profile: String) = require(profile.matches(Regex("[0-9a-f]{64}"))) { "本地消息账号标识无效" }

    private fun transaction(db: SQLiteDatabase, block: () -> Unit) {
        db.beginTransaction()
        try { block(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    private class StoreDb(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.rawQuery("PRAGMA secure_delete=ON", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 1) { "无法启用本地缓存安全删除" }
            }
        }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE messages(profile_key TEXT NOT NULL,session_key TEXT NOT NULL,message_key TEXT NOT NULL,timestamp INTEGER NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(profile_key,session_key,message_key))")
            db.execSQL("CREATE INDEX messages_profile_time ON messages(profile_key,timestamp DESC)")
            db.execSQL("CREATE INDEX messages_session_time ON messages(profile_key,session_key,timestamp DESC)")
            db.execSQL("CREATE TABLE sessions(profile_key TEXT NOT NULL,session_key TEXT NOT NULL,updated_at INTEGER NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(profile_key,session_key) ON CONFLICT REPLACE)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("不支持的消息数据库版本：$oldVersion → $newVersion")
        }
    }

    companion object {
        private val SESSION_ID = Regex("(group|private):[1-9][0-9]{0,19}")
        private const val MAX_MESSAGE_BYTES = 256 * 1024
        private const val MAX_PROFILE_BYTES = 32L * 1024 * 1024
    }
}

private object MessageCipher {
    private const val ALIAS = "jiuli-message-history-v2"

    fun encrypt(profile: String, session: String, key: String, text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(aad(profile, session, key))
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    fun decrypt(profile: String, session: String, key: String, encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        require(bytes.size > 28) { "消息记录密文无效" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(aad(profile, session, key))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }

    private fun aad(profile: String, session: String, key: String): ByteArray = listOf("jiuli-history-v2", profile, session, key)
        .joinToString("") { "${it.toByteArray(Charsets.UTF_8).size}:$it" }.toByteArray(Charsets.UTF_8)

    @Synchronized private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
}

private fun MessageEnvelope.toJson() = JSONObject().put("id", id).put("sessionId", sessionId).put("senderId", senderId)
    .put("senderName", senderName).put("text", text).put("isOutgoing", isOutgoing).put("timestamp", timestamp).put("rawJson", rawJson)

internal fun messageEnvelopeFromJson(obj: JSONObject): MessageEnvelope = MessageEnvelope(
    obj.getString("id"), obj.getString("sessionId"), obj.getString("senderId"), obj.getString("senderName"),
    obj.getString("text"), obj.getBoolean("isOutgoing"), obj.getLong("timestamp"), obj.getString("rawJson")
)
