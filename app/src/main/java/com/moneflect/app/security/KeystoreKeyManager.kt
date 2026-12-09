package com.moneflect.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Abstraction for wrapping/unwrapping raw key material (e.g., Android Keystore AES-GCM).
 * Extracted as an interface so key-lifecycle logic can be unit-tested on the JVM.
 */
interface KeyWrappingCipher {
    fun wrap(plaintext: ByteArray): WrappedKeyBlob
    fun unwrap(blob: WrappedKeyBlob): ByteArray
}

data class WrappedKeyBlob(
    val iv: ByteArray,
    val ciphertext: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WrappedKeyBlob) return false
        return iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int {
        var result = iv.contentHashCode()
        result = 31 * result + ciphertext.contentHashCode()
        return result
    }
}

/**
 * Persistence abstraction for storing wrapped (encrypted) key blobs.
 * Never stores plaintext passphrases.
 */
interface KeyStorage {
    fun read(): WrappedKeyBlob?
    fun write(blob: WrappedKeyBlob)
    fun clear()
}

/**
 * Android Keystore-backed AES-256-GCM key wrapper.
 */
class AndroidKeystoreKeyWrappingCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : KeyWrappingCipher {

    override fun wrap(plaintext: ByteArray): WrappedKeyBlob {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val ciphertext = cipher.doFinal(plaintext)
        return WrappedKeyBlob(iv = cipher.iv.copyOf(), ciphertext = ciphertext)
    }

    override fun unwrap(blob: WrappedKeyBlob): ByteArray {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, blob.iv))
        return cipher.doFinal(blob.ciphertext)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        const val DEFAULT_KEY_ALIAS = "moneflect_db_master_key_v1"
    }
}

/**
 * SharedPreferences-backed storage for the Keystore-wrapped database passphrase blob.
 */
class SharedPreferencesKeyStorage(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME
) : KeyStorage {

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun read(): WrappedKeyBlob? {
        val ivEncoded = prefs.getString(KEY_IV, null) ?: return null
        val ctEncoded = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        val decoder = Base64.getDecoder()
        return WrappedKeyBlob(
            iv = decoder.decode(ivEncoded),
            ciphertext = decoder.decode(ctEncoded)
        )
    }

    override fun write(blob: WrappedKeyBlob) {
        val encoder = Base64.getEncoder()
        prefs.edit()
            .putString(KEY_IV, encoder.encodeToString(blob.iv))
            .putString(KEY_CIPHERTEXT, encoder.encodeToString(blob.ciphertext))
            .apply()
    }

    override fun clear() {
        prefs.edit()
            .remove(KEY_IV)
            .remove(KEY_CIPHERTEXT)
            .apply()
    }

    companion object {
        const val DEFAULT_PREFS_NAME = "moneflect_keystore_wrapped_db_key"
        private const val KEY_IV = "wrapped_db_key_iv"
        private const val KEY_CIPHERTEXT = "wrapped_db_key_ct"
    }
}

/**
 * Manages the SQLCipher database passphrase wrapped by an Android Keystore AES-GCM key.
 * Callers must zeroize the returned ByteArray via [zeroize] as soon as it is passed to SQLCipher.
 */
class KeystoreKeyManager(
    private val cipher: KeyWrappingCipher,
    private val storage: KeyStorage,
    private val secureRandom: SecureRandom = SecureRandom()
) {

    @Synchronized
    fun getOrCreateDatabasePassphrase(): ByteArray {
        val existing = storage.read()
        if (existing != null) {
            return cipher.unwrap(existing)
        }
        val rawPassphrase = ByteArray(PASSPHRASE_LENGTH_BYTES)
        secureRandom.nextBytes(rawPassphrase)
        val wrapped = cipher.wrap(rawPassphrase)
        storage.write(wrapped)
        return rawPassphrase
    }

    @Synchronized
    fun hasDatabasePassphrase(): Boolean = storage.read() != null

    @Synchronized
    fun clearPassphrase() {
        storage.clear()
    }

    companion object {
        const val PASSPHRASE_LENGTH_BYTES = 32

        fun create(context: Context): KeystoreKeyManager = KeystoreKeyManager(
            cipher = AndroidKeystoreKeyWrappingCipher(),
            storage = SharedPreferencesKeyStorage(context)
        )

        fun zeroize(bytes: ByteArray) {
            bytes.fill(0)
        }
    }
}
