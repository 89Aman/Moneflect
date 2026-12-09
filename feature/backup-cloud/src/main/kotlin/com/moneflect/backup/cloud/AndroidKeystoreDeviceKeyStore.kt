package com.moneflect.backup.cloud

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.moneflect.backup.crypto.BackupKeyManager
import com.moneflect.backup.crypto.DeviceKeyStore
import com.moneflect.backup.crypto.KeyManagementException
import com.moneflect.backup.crypto.WrappedKey
import com.moneflect.backup.crypto.wipe
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore implementation of [DeviceKeyStore] using a hardware-backed (when available)
 * AES-256-GCM key to wrap and unwrap the random backup Data Encryption Key (DEK).
 */
class AndroidKeystoreDeviceKeyStore(
    private val keyAlias: String = WrappedKey.DEFAULT_DEVICE_KEY_ALIAS,
) : DeviceKeyStore {

    override fun wrapDek(dek: ByteArray): WrappedKey {
        require(dek.size == BackupKeyManager.DEK_BYTES) {
            "DEK must be ${BackupKeyManager.DEK_BYTES} bytes (256 bits)"
        }
        return try {
            val key = getOrCreateSecretKey(keyAlias)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            if (iv == null || iv.size != GCM_IV_BYTES) {
                throw KeyManagementException("Android Keystore did not produce a valid 96-bit GCM IV")
            }
            val ciphertext = cipher.doFinal(dek)
            WrappedKey(
                ciphertextBase64 = Base64.getEncoder().encodeToString(ciphertext),
                ivBase64 = Base64.getEncoder().encodeToString(iv),
                keyAlias = keyAlias,
                version = WrappedKey.CURRENT_VERSION,
            )
        } catch (e: KeyManagementException) {
            throw e
        } catch (e: Exception) {
            throw KeyManagementException("Failed to wrap DEK with Android Keystore key", e)
        }
    }

    override fun unwrapDek(wrappedKey: WrappedKey): ByteArray {
        val iv = Base64.getDecoder().decode(wrappedKey.ivBase64)
        val ciphertext = Base64.getDecoder().decode(wrappedKey.ciphertextBase64)
        return try {
            if (iv.size != GCM_IV_BYTES) {
                throw KeyManagementException("Invalid wrapped DEK IV length")
            }
            val keyStore = loadKeyStore()
            val secretKey = keyStore.getKey(wrappedKey.keyAlias, null) as? SecretKey
                ?: throw KeyManagementException("Device keystore key '${wrappedKey.keyAlias}' is unavailable")
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val dek = cipher.doFinal(ciphertext)
            if (dek.size != BackupKeyManager.DEK_BYTES) {
                dek.wipe()
                throw KeyManagementException("Unwrapped DEK has invalid length")
            }
            dek
        } catch (e: KeyManagementException) {
            throw e
        } catch (e: Exception) {
            throw KeyManagementException("Failed to unwrap DEK with Android Keystore key", e)
        } finally {
            iv.wipe()
            ciphertext.wipe()
        }
    }

    override fun deleteDeviceKey() {
        try {
            val keyStore = loadKeyStore()
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        } catch (e: Exception) {
            throw KeyManagementException("Failed to delete Android Keystore key '$keyAlias'", e)
        }
    }

    override fun hasDeviceKey(): Boolean {
        return try {
            loadKeyStore().containsAlias(keyAlias)
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateSecretKey(alias: String): SecretKey {
        val keyStore = loadKeyStore()
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(AES_KEY_SIZE_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun loadKeyStore(): KeyStore {
        return KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_SIZE_BITS = 256
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
