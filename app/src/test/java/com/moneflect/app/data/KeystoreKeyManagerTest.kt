package com.moneflect.app.data

import com.moneflect.app.security.KeyStorage
import com.moneflect.app.security.KeyWrappingCipher
import com.moneflect.app.security.KeystoreKeyManager
import com.moneflect.app.security.WrappedKeyBlob
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class KeystoreKeyManagerTest {

    private class JvmAesGcmKeyWrappingCipher : KeyWrappingCipher {
        private val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val random = SecureRandom()

        override fun wrap(plaintext: ByteArray): WrappedKeyBlob {
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            return WrappedKeyBlob(iv = iv, ciphertext = cipher.doFinal(plaintext))
        }

        override fun unwrap(blob: WrappedKeyBlob): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, blob.iv))
            return cipher.doFinal(blob.ciphertext)
        }
    }

    private class InMemoryKeyStorage : KeyStorage {
        var stored: WrappedKeyBlob? = null
        override fun read(): WrappedKeyBlob? = stored
        override fun write(blob: WrappedKeyBlob) { stored = blob }
        override fun clear() { stored = null }
    }

    @Test
    fun createsPersistsAndUnwrapsSamePassphrase() {
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(JvmAesGcmKeyWrappingCipher(), storage)

        assertFalse(manager.hasDatabasePassphrase())
        val first = manager.getOrCreateDatabasePassphrase()
        assertEquals(KeystoreKeyManager.PASSPHRASE_LENGTH_BYTES, first.size)
        assertTrue(manager.hasDatabasePassphrase())

        // Wrapped ciphertext must never equal plaintext passphrase
        val storedBlob = storage.read()!!
        assertFalse(storedBlob.ciphertext.contentEquals(first))

        val second = manager.getOrCreateDatabasePassphrase()
        assertArrayEquals(first, second)
    }

    @Test
    fun tamperedCiphertextFailsGcmAuthentication() {
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(JvmAesGcmKeyWrappingCipher(), storage)

        manager.getOrCreateDatabasePassphrase()
        val blob = storage.read()!!
        val tampered = blob.ciphertext.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        storage.write(blob.copy(ciphertext = tampered))

        try {
            manager.getOrCreateDatabasePassphrase()
            fail("Expected AEADBadTagException for tampered wrapped key")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun zeroizeWipesPassphraseAndClearRemovesStoredBlob() {
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(JvmAesGcmKeyWrappingCipher(), storage)

        val key = manager.getOrCreateDatabasePassphrase()
        KeystoreKeyManager.zeroize(key)
        assertTrue(key.all { it == 0.toByte() })

        manager.clearPassphrase()
        assertFalse(manager.hasDatabasePassphrase())
    }
}
