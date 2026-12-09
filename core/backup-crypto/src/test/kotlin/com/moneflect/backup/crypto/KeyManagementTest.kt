package com.moneflect.backup.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertFailsWith

class KeyManagementTest {

    private val validSecret = "correct-horse-battery-staple-2026!".toCharArray()
    private val wrongSecret = "wrong-horse-battery-staple-2026!".toCharArray()

    @Test
    fun recoverySecretKdf_wrapsAndUnwrapsDekRoundTrip() {
        val kdf = testRecoverySecretKdf()
        val originalDek = CryptoUtils.randomBytes(32)

        val wrapped = kdf.wrapDekWithSecret(originalDek, validSecret.copyOf(), keyId = "backup-1")
        assertEquals(KdfParams.ALGORITHM_ARGON2ID, wrapped.kdfParams.algorithm)
        assertEquals(KdfParams.ARGON2_VERSION_13, wrapped.kdfParams.version)

        val unwrapped = kdf.unwrapDekWithSecret(wrapped, validSecret.copyOf(), keyId = "backup-1")
        try {
            assertArrayEquals(originalDek, unwrapped)
        } finally {
            unwrapped.wipe()
            originalDek.wipe()
        }
    }

    @Test
    fun recoverySecretKdf_rejectsWrongSecret() {
        val kdf = testRecoverySecretKdf()
        val originalDek = CryptoUtils.randomBytes(32)
        val wrapped = kdf.wrapDekWithSecret(originalDek, validSecret.copyOf(), keyId = "backup-2")
        originalDek.wipe()

        assertFailsWith<InvalidRecoverySecretException> {
            kdf.unwrapDekWithSecret(wrapped, wrongSecret.copyOf(), keyId = "backup-2")
        }
    }

    @Test
    fun recoverySecretKdf_rejectsAadKeyIdMismatch() {
        val kdf = testRecoverySecretKdf()
        val originalDek = CryptoUtils.randomBytes(32)
        val wrapped = kdf.wrapDekWithSecret(originalDek, validSecret.copyOf(), keyId = "backup-a")
        originalDek.wipe()

        assertFailsWith<InvalidRecoverySecretException> {
            kdf.unwrapDekWithSecret(wrapped, validSecret.copyOf(), keyId = "backup-b")
        }
    }

    @Test
    fun recoverySecretKdf_rejectsShortSecretWithoutEchoingIt() {
        val kdf = testRecoverySecretKdf()
        val weak = "short123".toCharArray()
        val ex = assertFailsWith<InvalidRecoverySecretException> {
            kdf.validateRecoverySecret(weak)
        }
        assertFalse("Exception must never echo plaintext secret", ex.message.orEmpty().contains("short123"))
    }

    @Test
    fun backupKeyManager_createsDualWrappedBundleAndWipesDekOnClose() {
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val manager = BackupKeyManager(deviceKeyStore, testRecoverySecretKdf())

        val dekCopy: ByteArray
        val metadata: KeyBundleMetadata
        val rawDekRef: ByteArray

        manager.createKeyBundle(validSecret.copyOf(), keyId = "bundle-1").use { bundle ->
            assertEquals(32, bundle.dek.size)
            assertFalse(bundle.toString().contains(CryptoUtils.encodeBase64(bundle.dek)))
            dekCopy = bundle.dek.copyOf()
            rawDekRef = bundle.dek
            metadata = bundle.metadata
        }

        // After close(), the DEK inside GeneratedKeyBundle must be zeroed out
        assertTrue(rawDekRef.all { it == 0.toByte() })

        // Unwrap via device key
        val fromDevice = manager.unwrapDek(metadata, DekUnlockMethod.DeviceKey)
        assertArrayEquals(dekCopy, fromDevice)
        fromDevice.wipe()

        // Unwrap via recovery secret (simulating reinstall without device key)
        deviceKeyStore.deleteDeviceKey()
        assertFalse(deviceKeyStore.hasDeviceKey())

        assertFailsWith<KeyManagementException> {
            manager.unwrapDek(metadata, DekUnlockMethod.DeviceKey)
        }

        val fromRecovery = manager.unwrapDek(metadata, DekUnlockMethod.RecoverySecret(validSecret.copyOf()))
        assertArrayEquals(dekCopy, fromRecovery)
        fromRecovery.wipe()

        // Fallback strategy succeeds when device key is gone
        val fromFallback = manager.unwrapDek(
            metadata,
            DekUnlockMethod.DeviceKeyWithRecoveryFallback(validSecret.copyOf()),
        )
        assertArrayEquals(dekCopy, fromFallback)
        fromFallback.wipe()
        dekCopy.wipe()
    }

    @Test
    fun backupKeyManager_generatesFreshRandomDekAndSaltEveryTime() {
        val manager = BackupKeyManager(InMemoryDeviceKeyStore(), testRecoverySecretKdf())
        val b1 = manager.createKeyBundle(validSecret.copyOf(), keyId = "k1")
        val b2 = manager.createKeyBundle(validSecret.copyOf(), keyId = "k2")
        try {
            assertFalse(b1.dek.contentEquals(b2.dek))
            assertNotEquals(
                b1.metadata.recoveryWrappedDek.kdfParams.saltBase64,
                b2.metadata.recoveryWrappedDek.kdfParams.saltBase64,
            )
        } finally {
            b1.close()
            b2.close()
        }
    }
}
