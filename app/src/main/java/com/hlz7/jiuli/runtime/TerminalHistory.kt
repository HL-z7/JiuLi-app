package com.hlz7.jiuli.runtime

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class TerminalRecord(val id: String, val startedAt: Long, val endedAt: Long, val transcript: String, val exitCode: Int?)

/** Bounded, private, authenticated archives. Terminal output can contain secrets even after redaction. */
class TerminalHistory(context: Context) {
    private val folder = File(context.applicationContext.filesDir, "terminal-history").apply { mkdirs() }
    private fun file(id: String): File {
        require(id.matches(Regex("[a-f0-9-]{36}")))
        return File(folder, "$id.bin")
    }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("jiuli-terminal-history", null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("jiuli-terminal-history", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun save(record: TerminalRecord) {
        val json = JSONObject().put("id", record.id).put("start", record.startedAt).put("end", record.endedAt)
            .put("text", LogRedactor.clean(record.transcript.takeLast(200_000))).put("exit", record.exitCode)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key()); cipher.updateAAD(record.id.toByteArray())
        val data = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val atomic = AtomicFile(file(record.id))
        val stream = atomic.startWrite()
        try { stream.write(data); atomic.finishWrite(stream) } catch (e: Exception) { atomic.failWrite(stream); throw e }
        folder.listFiles().orEmpty().filter { it.extension == "bin" }.sortedByDescending { it.lastModified() }
            .drop(20).forEach { AtomicFile(it).delete() }
    }
    @Synchronized fun list(): List<TerminalRecord> = folder.listFiles().orEmpty().filter { it.extension == "bin" }
        .sortedByDescending { it.lastModified() }.take(20).map { saved ->
            val id = saved.nameWithoutExtension
            val bytes = file(id).readBytes()
            require(bytes.size in 29..1_000_000) { "终端记录损坏" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(id.toByteArray())
            val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
            check(json.getString("id") == id)
            TerminalRecord(id, json.getLong("start"), json.optLong("end"), json.getString("text"),
                if (json.isNull("exit")) null else json.getInt("exit"))
        }
    @Synchronized fun delete(id: String) { AtomicFile(file(id)).delete() }
}
