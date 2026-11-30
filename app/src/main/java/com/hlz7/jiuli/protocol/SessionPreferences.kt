package com.hlz7.jiuli.protocol

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

class SessionPreferences private constructor(context: Context) {
    @Volatile var visibleSession: String? = null
    private val preferences = context.getSharedPreferences("chat-list-options", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(0L)
    val revision: StateFlow<Long> = mutable
    fun option(name: String, default: Boolean = true) = preferences.getBoolean("option.$name", default)
    fun setOption(name: String, value: Boolean) { preferences.edit().putBoolean("option.$name", value).apply() }
    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> mutable.value++ }
    init { preferences.registerOnSharedPreferenceChangeListener(listener) }
    private fun key(profile: String?, session: String) = MessageDigest.getInstance("SHA-256")
        .digest("${profile.orEmpty()}:$session".toByteArray()).joinToString("") { "%02x".format(it) }
    fun pinned(profile: String?, session: String) = preferences.getBoolean("${key(profile, session)}.pin", false)
    fun pin(profile: String?, session: String, value: Boolean) {
        require(!profile.isNullOrBlank())
        preferences.edit().putBoolean("${key(profile, session)}.pin", value).apply()
    }
    fun alias(profile: String?, session: String) = preferences.getString("${key(profile, session)}.alias", "").orEmpty()
    fun alias(profile: String?, session: String, value: String) {
        require(!profile.isNullOrBlank() && value.length <= 100)
        preferences.edit().putString("${key(profile, session)}.alias", value.trim()).apply()
    }
    fun quiet(profile: String?, session: String) = preferences.getBoolean("${key(profile, session)}.quiet", false)
    fun quiet(profile: String?, session: String, value: Boolean) {
        require(!profile.isNullOrBlank())
        preferences.edit().putBoolean("${key(profile, session)}.quiet", value).apply()
    }
    fun unread(profile: String?, session: String) = preferences.getInt("${key(profile, session)}.unread", 0)
    fun read(profile: String?, session: String) { preferences.edit().putInt("${key(profile, session)}.unread", 0).apply() }
    @Synchronized fun incoming(profile: String, message: MessageEnvelope) {
        if (message.isOutgoing || message.rawJson.contains("\"_app_recall\"")) return
        val prefix = key(profile, message.sessionId)
        val seen = preferences.getStringSet("$prefix.seen", emptySet()).orEmpty()
        val identity = MessageIdentity.messageKey(message)
        if (identity in seen) return
        val next = (seen.toList().takeLast(199) + identity).toSet()
        val count = if (visibleSession == "$profile:${message.sessionId}") 0 else (unread(profile, message.sessionId) + 1).coerceAtMost(9999)
        preferences.edit().putStringSet("$prefix.seen", next).putInt("$prefix.unread", count).apply()
    }
    companion object {
        @Volatile private var instance: SessionPreferences? = null
        fun get(context: Context): SessionPreferences = instance ?: synchronized(this) {
            instance ?: SessionPreferences(context.applicationContext).also { instance = it }
        }
    }
}
