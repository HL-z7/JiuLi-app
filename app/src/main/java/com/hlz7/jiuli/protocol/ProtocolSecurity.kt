package com.hlz7.jiuli.protocol

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object ProtocolSecurity {
    private const val KEY_ALIAS = "jiuli-protocol-v1"

    fun validate(config: ProtocolConfig) {
        validateTransport(config)
        require(config.selfId.matches(Regex("[1-9][0-9]{0,19}"))) { "请输入机器人 QQ 号，用于隔离本地消息记录" }
    }

    private fun validateTransport(config: ProtocolConfig) {
        val api = URI(config.baseUrl)
        require(api.scheme in setOf("https", "http") && !api.host.isNullOrBlank() && api.userInfo == null) { "请输入有效的 HTTP 或 HTTPS 地址" }
        if (api.scheme == "http") require(config.allowPublicHttp || (config.allowLanHttp && isLocalHost(api.host))) { "此地址使用 HTTP；请使用 HTTPS，或在下方明确授权此连接使用明文传输" }
        if (config.eventWebSocketUrl.isNotBlank()) {
            val ws = URI(config.eventWebSocketUrl)
            require(ws.scheme in setOf("wss", "ws") && !ws.host.isNullOrBlank() && ws.userInfo == null && ws.rawQuery == null && ws.fragment == null) { "事件 WebSocket 地址无效，不能包含凭据、查询参数或片段" }
            if (ws.scheme == "ws") require(config.allowPublicHttp || (config.allowLanHttp && isLocalHost(ws.host))) { "事件连接使用 WS，请使用 WSS 或明确授权明文连接" }
        }
        require(api.rawQuery == null && api.fragment == null) { "服务地址不能包含查询参数或片段；令牌请填入专用字段" }
        require(config.accessToken.length <= 4096 && config.accessToken.none { it == '\n' || it == '\r' }) { "访问令牌格式无效" }
    }

    private fun isLocalHost(host: String): Boolean {
        if (host.equals("localhost", true)) return true
        val literal = host.removePrefix("[").removeSuffix("]")
        if (!literal.matches(Regex("[0-9.]+")) && !literal.contains(':')) return false
        val address = runCatching { InetAddress.getByName(literal) }.getOrNull() ?: return false
        return address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress
    }

    fun save(context: Context, configs: List<ProtocolConfig>) {
        val array = org.json.JSONArray()
        configs.forEach { config ->
            if (config.selfId.isBlank()) validateTransport(config) else validate(config)
            array.put(JSONObject().put("kind", config.kind.name).put("baseUrl", config.baseUrl)
                .put("eventWebSocketUrl", config.eventWebSocketUrl).put("selfId", config.selfId).put("allowLanHttp", config.allowLanHttp)
                .put("allowPublicHttp", config.allowPublicHttp)
                .put("secret", encrypt(config.accessToken)))
        }
        val saved = context.getSharedPreferences("protocol_connections", Context.MODE_PRIVATE).edit()
            .putString("configs", array.toString()).commit()
        check(saved) { "协议配置写入磁盘失败" }
    }

    fun load(context: Context): List<ProtocolConfig> {
        val raw = context.getSharedPreferences("protocol_connections", Context.MODE_PRIVATE).getString("configs", "[]") ?: "[]"
        val array = org.json.JSONArray(raw)
        return (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            ProtocolConfig(ProtocolKind.valueOf(obj.getString("kind")), obj.getString("baseUrl"),
                obj.optString("eventWebSocketUrl"), decrypt(obj.optString("secret")), obj.optBoolean("allowLanHttp"), obj.optString("selfId"), obj.optBoolean("allowPublicHttp"))
        }
    }

    fun normalizeBase(raw: String, kind: ProtocolKind): String {
        var value = raw.trim().trimEnd('/')
        if (!value.contains("://")) value = "http://$value"
        val uri = URI(value)
        require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.rawQuery == null && uri.fragment == null) { "地址格式无效，请将令牌填入专用字段" }
        if (kind == ProtocolKind.ICQQ_WEB && uri.path.isNullOrBlank()) {
            val port = if (uri.port < 0 && uri.scheme == "http") 2336 else uri.port
            value = URI(uri.scheme, null, uri.host, port, "/hl-icqq-web", null, null).toString()
        }
        return value
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    internal fun encrypt(text: String): String {
        if (text.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    internal fun decrypt(value: String): String {
        if (value.isEmpty()) return ""
        val all = Base64.decode(value, Base64.NO_WRAP)
        require(all.size > 12) { "加密令牌数据无效" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all.copyOfRange(0, 12)))
        return String(cipher.doFinal(all.copyOfRange(12, all.size)), Charsets.UTF_8)
    }
}
