package com.hlz7.jiuli.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MessageIdentityTest {
    @Test fun profileKeyIgnoresTokenButSeparatesProtocolAccounts() {
        val first = ProtocolConfig(ProtocolKind.ICQQ_WEB, "https://example.com/api/", selfId = "100")
        val sameAccountNewToken = first.copy(accessToken = "different-secret")
        val otherAccount = first.copy(selfId = "200")
        val otherProtocol = first.copy(kind = ProtocolKind.NAPCAT)
        assertEquals(MessageIdentity.profileKey(first), MessageIdentity.profileKey(sameAccountNewToken))
        assertNotEquals(MessageIdentity.profileKey(first), MessageIdentity.profileKey(otherAccount))
        assertNotEquals(MessageIdentity.profileKey(first), MessageIdentity.profileKey(otherProtocol))
    }

    @Test fun profileIdentityNormalizesEndpointAndRequiresBotAccount() {
        val first = ProtocolConfig(ProtocolKind.ONEBOT_V11, "https://example.com:443/api/", selfId = "100")
        val equivalent = first.copy(baseUrl = "https://EXAMPLE.com/api")
        assertEquals(MessageIdentity.profileKey(first), MessageIdentity.profileKey(equivalent))
        assertNotEquals(MessageIdentity.profileKey(first), MessageIdentity.profileKey(first.copy(selfId = "101")))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            MessageIdentity.profileKey(first.copy(selfId = ""))
        }
    }

    @Test fun protocolMessageIdsDeduplicateDifferentPayloadRepresentations() {
        val sent = MessageEnvelope("42", "private:123", "123", "me", "hello", true, 1000)
        val echo = sent.copy(senderId = "999", senderName = "remote", isOutgoing = false, timestamp = 2000, rawJson = "event")
        assertEquals(MessageIdentity.messageKey(sent), MessageIdentity.messageKey(echo))
        assertNotEquals(MessageIdentity.messageKey(sent), MessageIdentity.messageKey(sent.copy(sessionId = "private:124")))
    }

    @Test fun blankServerIdsUseStableContentFingerprint() {
        val message = MessageEnvelope("", "group:123", "456", "name", "hello", false, 1000)
        assertEquals(MessageIdentity.messageKey(message), MessageIdentity.messageKey(message.copy(rawJson = "")))
        assertNotEquals(MessageIdentity.messageKey(message), MessageIdentity.messageKey(message.copy(text = "different")))
    }
}
