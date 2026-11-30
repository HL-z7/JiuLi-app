package com.hlz7.jiuli.protocol

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

class SessionPreferences private constructor(context: Context) {
    private val preferences = context.getSharedPreferences("chat-list-options", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(0L)
    val revision: StateFlow<Long> = mutable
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
    companion object {
        @Volatile private var instance: SessionPreferences? = null
        fun get(context: Context): SessionPreferences = instance ?: synchronized(this) {
            instance ?: SessionPreferences(context.applicationContext).also { instance = it }
        }
    }
}
