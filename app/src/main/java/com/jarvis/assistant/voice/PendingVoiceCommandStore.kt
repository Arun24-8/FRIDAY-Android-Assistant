package com.jarvis.assistant.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object PendingVoiceCommandStore {
    const val ACTION_AVAILABLE = "com.jarvis.assistant.action.PENDING_VOICE_COMMAND"
    const val NOTIFICATION_ID = 4108

    private const val PREFERENCES = "friday_pending_voice_command"
    private const val PAYLOAD_KEY = "encrypted_payload"
    private const val KEY_ALIAS = "friday_pending_voice_command_v1"
    private const val ANDROID_KEY_STORE = "AndroidKeyStore"

    @Synchronized
    @Throws(IOException::class)
    fun save(context: Context, command: String): Boolean {
        val normalized = command.trim()
        if (normalized.isEmpty() || normalized.length > MAX_COMMAND_LENGTH) {
            throw IOException("The pending voice command is empty or too long to store safely.")
        }

        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.contains(PAYLOAD_KEY)) return false

        val payload = try {
            PendingVoiceCommandCrypto.encrypt(normalized, secretKey())
        } catch (error: GeneralSecurityException) {
            throw IOException("FRIDAY could not encrypt the pending command.", error)
        }
        // Check commit() directly so the service never claims a command was durably queued when it was not.
        if (!preferences.edit().putString(PAYLOAD_KEY, payload).commit()) {
            throw IOException("FRIDAY could not save the pending command securely.")
        }
        return true
    }

    @Synchronized
    @Throws(IOException::class)
    fun consume(context: Context): String? {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val payload = preferences.getString(PAYLOAD_KEY, null) ?: return null
        val command = try {
            PendingVoiceCommandCrypto.decrypt(payload, secretKey())
        } catch (error: GeneralSecurityException) {
            clearCorruptPayload(preferences)
            throw IOException("The saved command could not be verified and was discarded.", error)
        } catch (error: IllegalArgumentException) {
            clearCorruptPayload(preferences)
            throw IOException("The saved command was corrupted and was discarded.", error)
        }
        if (!preferences.edit().remove(PAYLOAD_KEY).commit()) {
            throw IOException("FRIDAY could not safely mark the pending command as consumed.")
        }
        return command
    }

    private fun clearCorruptPayload(preferences: android.content.SharedPreferences) {
        if (!preferences.edit().remove(PAYLOAD_KEY).commit()) {
            throw IOException("The corrupted pending command could not be removed.")
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private const val MAX_COMMAND_LENGTH = 2_048
}

internal object PendingVoiceCommandCrypto {
    private const val VERSION_PREFIX = "v1:"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128
    private val additionalData = "friday-pending-command-v1".toByteArray(StandardCharsets.UTF_8)

    @Throws(GeneralSecurityException::class)
    fun encrypt(command: String, key: SecretKey): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(additionalData)
        val ciphertext = cipher.doFinal(command.toByteArray(StandardCharsets.UTF_8))
        val payload = cipher.iv + ciphertext
        return VERSION_PREFIX + java.util.Base64.getEncoder().encodeToString(payload)
    }

    @Throws(GeneralSecurityException::class)
    fun decrypt(payload: String, key: SecretKey): String {
        require(payload.startsWith(VERSION_PREFIX)) { "Unknown pending-command format." }
        val encrypted = java.util.Base64.getDecoder().decode(payload.removePrefix(VERSION_PREFIX))
        require(encrypted.size > IV_LENGTH_BYTES) { "Pending-command payload is too short." }
        val iv = encrypted.copyOfRange(0, IV_LENGTH_BYTES)
        val ciphertext = encrypted.copyOfRange(IV_LENGTH_BYTES, encrypted.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        cipher.updateAAD(additionalData)
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }
}
