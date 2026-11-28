package com.hlz7.jiuli.protocol

import org.junit.Test
import org.junit.Assert.assertThrows

class ProtocolSecurityTest {
    @Test fun acceptsTheScreenshotPublicHttpAddressOnlyWithExplicitPerConnectionConsent() {
        val config = ProtocolConfig(ProtocolKind.ICQQ_WEB, "http://203.0.113.10:2336/hl-icqq-web",
            "ws://203.0.113.10:2336/hl-icqq-web-ws", selfId = "123456", allowPublicHttp = true)
        ProtocolSecurity.validate(config)
        assertThrows(IllegalArgumentException::class.java) { ProtocolSecurity.validate(config.copy(allowPublicHttp = false, allowLanHttp = true)) }
    }
    @Test fun rejectsPlainHttpForPublicHosts() {
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolSecurity.validate(ProtocolConfig(ProtocolKind.ONEBOT_V11, "http://example.com"))
        }
    }

    @Test fun allowsExplicitPrivateHttpButRejectsUserInfo() {
        ProtocolSecurity.validate(ProtocolConfig(ProtocolKind.ONEBOT_V11, "http://192.168.1.20:3000", allowLanHttp = true, selfId = "123456"))
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolSecurity.validate(ProtocolConfig(ProtocolKind.ONEBOT_V11, "http://name:secret@192.168.1.20:3000", allowLanHttp = true))
        }
    }

    @Test fun rejectsSecretsInWebSocketQuery() {
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolSecurity.validate(ProtocolConfig(ProtocolKind.ONEBOT_V11, "https://example.com/api", selfId = "123456",
                eventWebSocketUrl = "wss://example.com/events?access_token=secret"))
        }
    }

    @Test fun icqqRequiresSeparateNumericSelfId() {
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolSecurity.validate(ProtocolConfig(ProtocolKind.ICQQ_WEB, "https://example.com", selfId = "wss://example.com"))
        }
    }
}
