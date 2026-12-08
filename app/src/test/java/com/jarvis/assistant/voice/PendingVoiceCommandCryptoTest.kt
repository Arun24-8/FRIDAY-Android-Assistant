package com.jarvis.assistant.voice

import java.util.Base64
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PendingVoiceCommandCryptoTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `encrypted payload round trips without exposing command text`() {
        val command = "send a message to Amma saying I am home"
        val encrypted = PendingVoiceCommandCrypto.encrypt(command, key)

        assertNotEquals(command, encrypted)
        assertEquals(command, PendingVoiceCommandCrypto.decrypt(encrypted, key))
    }

    @Test
    fun `tampered ciphertext is rejected`() {
        val encrypted = PendingVoiceCommandCrypto.encrypt("set an alarm for 7 AM", key)
        val payload = encrypted.removePrefix("v1:")
        val bytes = Base64.getDecoder().decode(payload)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        val tampered = "v1:" + Base64.getEncoder().encodeToString(bytes)

        assertThrows(GeneralSecurityException::class.java) {
            PendingVoiceCommandCrypto.decrypt(tampered, key)
        }
    }
}
