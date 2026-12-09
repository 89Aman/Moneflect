package com.moneflect.backup.crypto

import kotlinx.serialization.Serializable
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.Closeable
import java.nio.CharBuffer
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Serialized AES-256-GCM wrapped Data Encryption Key (DEK).
 */
@Serializable
data class WrappedKey(
    val ciphertextBase64: String,
    val ivBase64: String,
    val keyAlias: String = DEFAULT_DEVICE_KEY_ALIAS,
    val version: Int = CURRENT_VERSION,
) {
    companion object {
        const val DEFAULT_DEVICE_KEY_ALIAS: String = "moneflect_backup_device_kek_v1"
        const val RECOVERY_KEY_ALIAS: String = "moneflect_backup_recovery_kek_v1"
        const val CURRENT_VERSION: Int = 1
    }
}

/**
 * Versioned Argon2id KDF parameters stored alongside the recovery-wrapped DEK.
 * Never contains the plaintext recovery secret.
 */
@Serializable
data class KdfParams(
    val algorithm: String = ALGORITHM_ARGON2ID,
    val version: Int = ARGON2_VERSION_13,
    val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM,
    val saltBase64: String,
    val hashLengthBytes: Int = DERIVED_KEY_BYTES,
) {
    companion object {
        const val ALGORITHM_ARGON2ID: String = "ARGON2ID"
        const val ARGON2_VERSION_13: Int = Argon2Parameters.ARGON2_VERSION_13 // 19 (0x13)
        const val DEFAULT_MEMORY_KIB: Int = 65_536 // 64 MiB
        const val DEFAULT_ITERATIONS: Int = 3
        const val DEFAULT_PARALLELISM: Int = 1
        const val DEFAULT_SALT_BYTES: Int = 16
        const val DERIVED_KEY_BYTES: Int = 32 // 256-bit wrapping key
    }
}

/**
 * Recovery-secret-wrapped copy of a backup DEK together with the Argon2id parameters needed to derive
 * the wrapping key on a reinstalled or second device.
 */
@Serializable
data class RecoveryWrappedKey(
    val kdfParams: KdfParams,
    val wrappedDek: WrappedKey,
)

/**
 * Complete key-wrapping metadata for a backup DEK:
 * - [deviceWrappedDek]: copy protected by the local device keystore (Android Keystore on device).
 * - [recoveryWrappedDek]: copy protected by the user's high-entropy recovery secret via Argon2id.
 */
@Serializable
data class KeyBundleMetadata(
    val version: Int = CURRENT_VERSION,
    val keyId: String,
    val createdAtEpochMs: Long,
    val deviceWrappedDek: WrappedKey? = null,
    val recoveryWrappedDek: RecoveryWrappedKey,
) {
    companion object {
        const val CURRENT_VERSION: Int = 1
    }
}

/**
 * Device-protected key wrapper abstraction.
 * Android Keystore implementation lives in `:feature:backup-cloud`; JVM fakes are used in unit tests.
 */
interface DeviceKeyStore {
    /** Wraps a 256-bit DEK with a device-protected AES-256-GCM key. */
    fun wrapDek(dek: ByteArray): WrappedKey

    /** Unwraps a previously device-wrapped DEK. Throws [KeyManagementException] if unavailable or invalid. */
    fun unwrapDek(wrappedKey: WrappedKey): ByteArray

    /** Permanently deletes the device-protected wrapping key (e.g. during full data deletion). */
    fun deleteDeviceKey()

    /** Returns true if a device-protected wrapping key is currently available. */
    fun hasDeviceKey(): Boolean
}

/**
 * Strategy for unlocking a backup DEK during restore.
 */
sealed interface DekUnlockMethod {
    /** Unwrap using only the local device keystore key. */
    data object DeviceKey : DekUnlockMethod

    /** Unwrap using the user-supplied recovery secret (e.g. reinstall or second device). */
    class RecoverySecret(val secret: CharArray) : DekUnlockMethod {
        fun wipe() = secret.wipe()
    }

    /** Try device key first; if unavailable or invalid, fall back to the recovery secret. */
    class DeviceKeyWithRecoveryFallback(val secret: CharArray) : DekUnlockMethod {
        fun wipe() = secret.wipe()
    }
}

/**
 * Holds a freshly generated raw 256-bit DEK alongside its wrapped [KeyBundleMetadata].
 * Always use within a `.use { ... }` block so [dek] is wiped from memory immediately after encryption.
 */
class GeneratedKeyBundle(
    val dek: ByteArray,
    val metadata: KeyBundleMetadata,
) : Closeable {
    override fun close() {
        dek.wipe()
    }

    override fun toString(): String = "GeneratedKeyBundle(keyId=${metadata.keyId}, dek=[REDACTED])"
}

/**
 * Derives a 256-bit wrapping key from a user-supplied high-entropy recovery secret using Argon2id
 * and wraps/unwraps backup DEKs using AES-256-GCM.
 *
 * Security invariants:
 * - Never stores, caches, or logs the plaintext recovery secret.
 * - Wipes derived keys and UTF-8 secret byte buffers immediately after use.
 */
class RecoverySecretKdf(
    private val defaultMemoryKiB: Int = KdfParams.DEFAULT_MEMORY_KIB,
    private val defaultIterations: Int = KdfParams.DEFAULT_ITERATIONS,
    private val defaultParallelism: Int = KdfParams.DEFAULT_PARALLELISM,
    private val minSecretLength: Int = DEFAULT_MIN_SECRET_LENGTH,
) {
    init {
        require(defaultMemoryKiB >= 8) { "Argon2id memoryKiB must be >= 8" }
        require(defaultIterations >= 1) { "Argon2id iterations must be >= 1" }
        require(defaultParallelism >= 1) { "Argon2id parallelism must be >= 1" }
        require(minSecretLength >= 1) { "minSecretLength must be >= 1" }
    }

    /**
     * Validates that [secret] meets minimum length and is not blank.
     * Throws [InvalidRecoverySecretException] without echoing the secret.
     */
    fun validateRecoverySecret(secret: CharArray) {
        if (secret.size < minSecretLength || secret.all { it.isWhitespace() }) {
            throw InvalidRecoverySecretException(
                "Recovery secret must be at least $minSecretLength non-whitespace characters"
            )
        }
    }

    /**
     * Derives a 256-bit wrapping key from [recoverySecret] using Argon2id and [params].
     * The caller is responsible for calling `.wipe()` on the returned array.
     */
    fun deriveWrappingKey(recoverySecret: CharArray, params: KdfParams): ByteArray {
        validateKdfParams(params)
        val salt = CryptoUtils.decodeBase64(params.saltBase64)
        if (salt.size < MIN_SALT_BYTES) {
            throw BackupVerificationException("Argon2id salt is shorter than $MIN_SALT_BYTES bytes")
        }

        val secretBytes = charArrayToUtf8Bytes(recoverySecret)
        val derivedKey = ByteArray(params.hashLengthBytes)
        return try {
            val argon2Params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(params.version)
                .withSalt(salt)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .build()

            val generator = Argon2BytesGenerator()
            generator.init(argon2Params)
            generator.generateBytes(secretBytes, derivedKey)
            derivedKey
        } catch (e: BackupCryptoException) {
            derivedKey.wipe()
            throw e
        } catch (e: Exception) {
            derivedKey.wipe()
            throw KeyManagementException("Argon2id key derivation failed", e)
        } finally {
            secretBytes.wipe()
            salt.wipe()
        }
    }

    /**
     * Wraps a 256-bit [dek] with a wrapping key derived from [recoverySecret] using fresh random salt & IV.
     */
    fun wrapDekWithSecret(
        dek: ByteArray,
        recoverySecret: CharArray,
        keyId: String,
    ): RecoveryWrappedKey {
        require(dek.size == DEK_BYTES) { "DEK must be $DEK_BYTES bytes (256 bits)" }
        validateRecoverySecret(recoverySecret)

        val salt = CryptoUtils.randomBytes(KdfParams.DEFAULT_SALT_BYTES)
        val params = KdfParams(
            algorithm = KdfParams.ALGORITHM_ARGON2ID,
            version = KdfParams.ARGON2_VERSION_13,
            memoryKiB = defaultMemoryKiB,
            iterations = defaultIterations,
            parallelism = defaultParallelism,
            saltBase64 = CryptoUtils.encodeBase64(salt),
            hashLengthBytes = KdfParams.DERIVED_KEY_BYTES,
        )
        salt.wipe()

        val wrappingKey = deriveWrappingKey(recoverySecret, params)
        val iv = CryptoUtils.randomBytes(WRAP_GCM_IV_BYTES)
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(wrappingKey, "AES"),
                GCMParameterSpec(WRAP_GCM_TAG_BITS, iv),
            )
            cipher.updateAAD(wrapAad(keyId, WrappedKey.CURRENT_VERSION))
            val wrappedBytes = cipher.doFinal(dek)

            RecoveryWrappedKey(
                kdfParams = params,
                wrappedDek = WrappedKey(
                    ciphertextBase64 = CryptoUtils.encodeBase64(wrappedBytes),
                    ivBase64 = CryptoUtils.encodeBase64(iv),
                    keyAlias = WrappedKey.RECOVERY_KEY_ALIAS,
                    version = WrappedKey.CURRENT_VERSION,
                ),
            )
        } catch (e: BackupCryptoException) {
            throw e
        } catch (e: Exception) {
            throw KeyManagementException("Failed to wrap DEK with recovery secret", e)
        } finally {
            wrappingKey.wipe()
            iv.wipe()
        }
    }

    /**
     * Unwraps a 256-bit DEK from [recoveryWrapped] using [recoverySecret].
     * Throws [InvalidRecoverySecretException] if the secret is incorrect or auth tag verification fails.
     * The caller is responsible for calling `.wipe()` on the returned DEK.
     */
    fun unwrapDekWithSecret(
        recoveryWrapped: RecoveryWrappedKey,
        recoverySecret: CharArray,
        keyId: String,
    ): ByteArray {
        if (recoverySecret.isEmpty()) {
            throw InvalidRecoverySecretException("Recovery secret cannot be empty")
        }
        val wrappingKey = deriveWrappingKey(recoverySecret, recoveryWrapped.kdfParams)
        val iv = CryptoUtils.decodeBase64(recoveryWrapped.wrappedDek.ivBase64)
        val ciphertext = CryptoUtils.decodeBase64(recoveryWrapped.wrappedDek.ciphertextBase64)
        return try {
            if (iv.size != WRAP_GCM_IV_BYTES) {
                throw BackupVerificationException("Invalid wrapped DEK IV length")
            }
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(wrappingKey, "AES"),
                GCMParameterSpec(WRAP_GCM_TAG_BITS, iv),
            )
            cipher.updateAAD(wrapAad(keyId, recoveryWrapped.wrappedDek.version))
            val dek = cipher.doFinal(ciphertext)
            if (dek.size != DEK_BYTES) {
                dek.wipe()
                throw BackupVerificationException("Unwrapped DEK has invalid length")
            }
            dek
        } catch (e: AEADBadTagException) {
            throw InvalidRecoverySecretException("Incorrect recovery secret or tampered key wrapper", e)
        } catch (e: BackupCryptoException) {
            throw e
        } catch (e: Exception) {
            throw InvalidRecoverySecretException("Failed to unwrap DEK with recovery secret", e)
        } finally {
            wrappingKey.wipe()
            iv.wipe()
            ciphertext.wipe()
        }
    }

    private fun validateKdfParams(params: KdfParams) {
        if (params.algorithm != KdfParams.ALGORITHM_ARGON2ID) {
            throw BackupVerificationException("Unsupported KDF algorithm: ${params.algorithm}")
        }
        if (params.version != KdfParams.ARGON2_VERSION_13) {
            throw BackupVerificationException("Unsupported Argon2 version: ${params.version}")
        }
        if (params.memoryKiB < 8 || params.iterations < 1 || params.parallelism < 1) {
            throw BackupVerificationException("Invalid Argon2id cost parameters")
        }
        if (params.hashLengthBytes != KdfParams.DERIVED_KEY_BYTES) {
            throw BackupVerificationException("Unsupported derived key length: ${params.hashLengthBytes}")
        }
    }

    private fun charArrayToUtf8Bytes(chars: CharArray): ByteArray {
        val byteBuffer = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        if (byteBuffer.hasArray()) {
            byteBuffer.array().wipe()
        }
        return bytes
    }

    private fun wrapAad(keyId: String, version: Int): ByteArray =
        "moneflect-dek-wrap-v$version:$keyId".toByteArray(Charsets.UTF_8)

    companion object {
        const val DEFAULT_MIN_SECRET_LENGTH: Int = 12
        private const val DEK_BYTES: Int = 32
        private const val MIN_SALT_BYTES: Int = 16
        private const val WRAP_GCM_IV_BYTES: Int = 12
        private const val WRAP_GCM_TAG_BITS: Int = 128
        private const val AES_GCM_TRANSFORMATION: String = "AES/GCM/NoPadding"
    }
}

/**
 * Generates random 256-bit backup Data Encryption Keys (DEKs) and manages dual wrapping:
 * 1. A device-protected copy via [DeviceKeyStore] (Android Keystore).
 * 2. A recovery-protected copy via [RecoverySecretKdf] (Argon2id + AES-256-GCM).
 */
class BackupKeyManager(
    private val deviceKeyStore: DeviceKeyStore,
    private val recoverySecretKdf: RecoverySecretKdf = RecoverySecretKdf(),
) {
    /**
     * Generates a fresh random 256-bit DEK and wraps it with both the device key and [recoverySecret].
     * Caller MUST close the returned [GeneratedKeyBundle] (e.g. via `.use {}`) to wipe the DEK.
     */
    fun createKeyBundle(
        recoverySecret: CharArray,
        keyId: String = UUID.randomUUID().toString(),
        createdAtEpochMs: Long = System.currentTimeMillis(),
    ): GeneratedKeyBundle {
        recoverySecretKdf.validateRecoverySecret(recoverySecret)

        val dek = CryptoUtils.randomBytes(DEK_BYTES)
        try {
            val deviceWrapped = deviceKeyStore.wrapDek(dek)
            val recoveryWrapped = recoverySecretKdf.wrapDekWithSecret(
                dek = dek,
                recoverySecret = recoverySecret,
                keyId = keyId,
            )
            val metadata = KeyBundleMetadata(
                version = KeyBundleMetadata.CURRENT_VERSION,
                keyId = keyId,
                createdAtEpochMs = createdAtEpochMs,
                deviceWrappedDek = deviceWrapped,
                recoveryWrappedDek = recoveryWrapped,
            )
            return GeneratedKeyBundle(dek = dek, metadata = metadata)
        } catch (e: Throwable) {
            dek.wipe()
            throw e
        }
    }

    /**
     * Unwraps the 256-bit DEK from [metadata] using the specified [unlockMethod].
     * Caller MUST call `.wipe()` on the returned byte array after use.
     */
    fun unwrapDek(metadata: KeyBundleMetadata, unlockMethod: DekUnlockMethod): ByteArray {
        return when (unlockMethod) {
            DekUnlockMethod.DeviceKey -> unwrapWithDeviceKey(metadata)
            is DekUnlockMethod.RecoverySecret -> recoverySecretKdf.unwrapDekWithSecret(
                recoveryWrapped = metadata.recoveryWrappedDek,
                recoverySecret = unlockMethod.secret,
                keyId = metadata.keyId,
            )
            is DekUnlockMethod.DeviceKeyWithRecoveryFallback -> {
                if (metadata.deviceWrappedDek != null && deviceKeyStore.hasDeviceKey()) {
                    try {
                        return unwrapWithDeviceKey(metadata)
                    } catch (_: KeyManagementException) {
                        // Fall through to recovery secret
                    }
                }
                recoverySecretKdf.unwrapDekWithSecret(
                    recoveryWrapped = metadata.recoveryWrappedDek,
                    recoverySecret = unlockMethod.secret,
                    keyId = metadata.keyId,
                )
            }
        }
    }

    private fun unwrapWithDeviceKey(metadata: KeyBundleMetadata): ByteArray {
        val wrapped = metadata.deviceWrappedDek
            ?: throw KeyManagementException("No device-wrapped DEK present in key bundle")
        val dek = deviceKeyStore.unwrapDek(wrapped)
        if (dek.size != DEK_BYTES) {
            dek.wipe()
            throw KeyManagementException("Device-unwrapped DEK has invalid length")
        }
        return dek
    }

    companion object {
        const val DEK_BYTES: Int = 32
    }
}
