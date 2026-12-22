package com.kayai.assistant.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local-only secret storage backed by an Android Keystore AES-256-GCM key.
 *
 * Values are encrypted before they reach SharedPreferences. The key is non-exportable
 * and remains device-bound. This class intentionally exposes no export/backup API.
 */
class SecureSecretStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun put(name: String, secret: String) {
        requireValidName(name)
        require(secret.isNotEmpty()) { "Secret must not be empty" }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        check(preferences.edit().putString(name, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            "Unable to persist encrypted secret"
        }
    }

    @Synchronized
    fun get(name: String): String? {
        requireValidName(name)
        val encoded = preferences.getString(name, null) ?: return null
        val packed = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (error: IllegalArgumentException) {
            throw SecretStoreException("Stored secret is corrupted", error)
        }
        if (packed.size <= GCM_IV_BYTES) {
            throw SecretStoreException("Stored secret is incomplete")
        }

        return try {
            val iv = packed.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (error: Exception) {
            throw SecretStoreException("Unable to decrypt stored secret", error)
        }
    }

    @Synchronized
    fun remove(name: String) {
        requireValidName(name)
        check(preferences.edit().remove(name).commit()) { "Unable to remove stored secret" }
    }

    @Synchronized
    fun contains(name: String): Boolean {
        requireValidName(name)
        return preferences.contains(name)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun requireValidName(name: String) {
        require(name.matches(Regex("[a-zA-Z0-9_.-]{1,80}"))) {
            "Secret name must be 1-80 safe characters"
        }
    }

    companion object {
        private const val PREFERENCES_NAME = "kayai_secure_secrets"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "kayai.secret-store.aes-gcm.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

class SecretStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)
