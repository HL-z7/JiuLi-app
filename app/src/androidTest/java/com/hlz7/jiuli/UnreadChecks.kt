package com.hlz7.jiuli

import android.app.Instrumentation
import com.hlz7.jiuli.protocol.*
import com.hlz7.jiuli.runtime.*
import kotlinx.coroutines.runBlocking
import java.util.UUID

class UnreadChecks(private val owner: Instrumentation) {
    fun run() = runBlocking {
        val context = owner.targetContext
        val options = SessionPreferences.get(context)
        val profile = UUID.randomUUID().toString()
        val message = MessageEnvelope("unread-one", "group:123456", "12345678", "测试", "未读验证", false, System.currentTimeMillis())
        options.incoming(profile, message); options.incoming(profile, message)
        check(options.unread(profile, message.sessionId) == 1)
        check(options.unread("other-$profile", message.sessionId) == 0)
        options.visibleSession = "$profile:${message.sessionId}"
        options.incoming(profile, message.copy(id = "unread-two"))
        check(options.unread(profile, message.sessionId) == 0)
        options.visibleSession = null
        options.incoming(profile, message.copy(id = "unread-three"))
        check(options.unread(profile, message.sessionId) == 1)
        options.read(profile, message.sessionId)
        check(options.unread(profile, message.sessionId) == 0)
        val files = RuntimeFiles(context)
        files.resolve(emptyList()).mkdirs(); files.resolve(listOf("data")).mkdirs()
        val path = "data/fixture-${UUID.randomUUID()}.sq3"
        val database = files.resolve(path.split('/'))
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use { it.execSQL("CREATE TABLE item(id INTEGER)"); it.execSQL("INSERT INTO item VALUES(12)") }
            val local = LocalManagement(context)
            check(path in local.databaseFiles())
            check(local.readDatabase(path, "SELECT id FROM item").rows.single().single() == "12")
        } finally { database.delete() }
    }
}
