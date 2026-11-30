package com.hlz7.jiuli.protocol

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class OneBotDiscoveryTest {
    @Test fun readsActualOneBotIdentityWithoutSwitchingConnection() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"status":"ok","retcode":0,"data":{"user_id":12345678,"nickname":"测试"}}"""))
            val config = ProtocolConfig(ProtocolKind.ONEBOT_V11, server.url("/").toString().trimEnd('/'), accessToken = "fixture", allowLanHttp = true)
            val result = ProtocolDiscovery.accounts(config)
            assertEquals("12345678", result.single().id)
            val request = server.takeRequest()
            assertEquals("/get_login_info", request.path)
            assertEquals("Bearer fixture", request.getHeader("Authorization"))
            assertEquals("POST", request.method)
        } finally { server.shutdown() }
    }
    @Test fun rejectsFailedOneBotStatusInsteadOfSavingExampleIdentity() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"status":"failed","retcode":1400,"data":{"user_id":10000}}"""))
            assertTrue(runCatching { ProtocolDiscovery.accounts(ProtocolConfig(ProtocolKind.NAPCAT, server.url("/").toString().trimEnd('/'), allowLanHttp = true)) }.isFailure)
        } finally { server.shutdown() }
    }
}
