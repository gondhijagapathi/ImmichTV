package com.jagapathi.immichtv.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM encryption. Each message is the 12-byte IV followed by the ciphertext and tag.
 * The key is fetched lazily so the Keystore is only touched when data is actually read or written.
 * When [resetKey] is supplied, an invalidated key is cleared and regenerated once on encrypt so
 * DataStore's corruption handler can write fresh empty settings instead of failing repeatedly.
 */
class AesGcmCipher(
    private val keyProvider: () -> SecretKey,
    private val resetKey: (() -> Unit)? = null
) {
    private val keyLock = Any()
    private var cachedKey: SecretKey? = null

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        cachedKey ?: keyProvider().also { cachedKey = it }
    }

    fun encrypt(plaintext: ByteArray): ByteArray = try {
        encryptWith(getOrCreateKey(), plaintext)
    } catch (e: Exception) {
        if (e !is InvalidKeyException && e !is UnrecoverableKeyException) throw e
        val reset = resetKey ?: throw e
        synchronized(keyLock) {
            cachedKey = null
            reset()
        }
        encryptWith(getOrCreateKey(), plaintext)
    }

    private fun encryptWith(key: SecretKey, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    fun decrypt(message: ByteArray): ByteArray {
        require(message.size > IV_LENGTH) { "Encrypted message is too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, message, 0, IV_LENGTH))
        return cipher.doFinal(message, IV_LENGTH, message.size - IV_LENGTH)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val TAG_LENGTH_BITS = 128
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"

        /** Returns the Keystore key named [alias], creating it on first use. It can't be exported off the device. */
        fun androidKeystoreKey(alias: String): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return generator.generateKey()
        }

        /** Removes the Keystore key named [alias] if present, so the next read creates a new one. */
        fun deleteAndroidKeystoreKey(alias: String) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }
}
