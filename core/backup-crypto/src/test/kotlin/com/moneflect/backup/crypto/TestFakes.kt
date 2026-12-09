package com.moneflect.backup.crypto

import java.io.File
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * In-memory JVM [DeviceKeyStore] fake backed by an ephemeral AES-256-GCM key.
 * Calling [deleteDeviceKey] or instantiating a fresh instance simulates app reinstall or a second device.
 */
internal class InMemoryDeviceKeyStore(
    initialKey: ByteArray? = CryptoUtils.randomBytes(32),
) : DeviceKeyStore {
    private var deviceKey: ByteArray? = initialKey?.copyOf()

    override fun wrapDek(dek: ByteArray): WrappedKey {
        val key = deviceKey ?: throw KeyManagementException("Device key unavailable")
        val iv = CryptoUtils.randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(dek)
        return WrappedKey(
            ciphertextBase64 = CryptoUtils.encodeBase64(ciphertext),
            ivBase64 = CryptoUtils.encodeBase64(iv),
            keyAlias = WrappedKey.DEFAULT_DEVICE_KEY_ALIAS,
            version = WrappedKey.CURRENT_VERSION,
        )
    }

    override fun unwrapDek(wrappedKey: WrappedKey): ByteArray {
        val key = deviceKey ?: throw KeyManagementException("Device key unavailable")
        val iv = CryptoUtils.decodeBase64(wrappedKey.ivBase64)
        val ciphertext = CryptoUtils.decodeBase64(wrappedKey.ciphertextBase64)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw KeyManagementException("Device key unwrap failed (wrong device key or tampered blob)", e)
        }
    }

    override fun deleteDeviceKey() {
        deviceKey?.wipe()
        deviceKey = null
    }

    override fun hasDeviceKey(): Boolean = deviceKey != null
}

/**
 * Deterministic file-based database harness for JVM tests.
 *
 * File format:
 * `[0..7]   Magic: "MFLDB001"`
 * `[8..11]  Schema version (int32 big-endian)`
 * `[12..43] SHA-256 of payload bytes`
 * `[44..]   Payload bytes`
 */
internal class FakeDatabaseHarness(
    val dbFile: File,
    var failOnReopen: Boolean = false,
) : DatabaseSnapshotProvider, BackupIntegrityChecker {

    var closeCount: Int = 0
        private set
    var reopenCount: Int = 0
        private set
    var lastMigratedSchemaVersion: Int? = null
        private set

    fun writeValidDatabase(schemaVersion: Int, payloadText: String) {
        val payload = payloadText.toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(payload)
        val buf = ByteBuffer.allocate(MAGIC.size + 4 + digest.size + payload.size)
        buf.put(MAGIC)
        buf.putInt(schemaVersion)
        buf.put(digest)
        buf.put(payload)
        dbFile.parentFile?.mkdirs()
        dbFile.writeBytes(buf.array())
    }

    fun readPayloadText(): String {
        val bytes = dbFile.readBytes()
        require(bytes.size >= HEADER_SIZE) { "Database file too small" }
        return String(bytes, HEADER_SIZE, bytes.size - HEADER_SIZE, Charsets.UTF_8)
    }

    fun corruptDatabaseFile() {
        val bytes = dbFile.readBytes()
        // Flip bytes inside the payload so SHA-256 integrity fails
        if (bytes.size > HEADER_SIZE) {
            bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        } else {
            dbFile.writeBytes("CORRUPTED".toByteArray())
            return
        }
        dbFile.writeBytes(bytes)
    }

    override suspend fun createConsistentSnapshot(destinationFile: File): DatabaseSnapshotInfo {
        if (!dbFile.isFile) {
            throw SnapshotException("Active database file does not exist")
        }
        // Simulate WAL checkpoint by copying the consistent DB bytes
        dbFile.copyTo(destinationFile, overwrite = true)
        val schemaVersion = readSchemaVersion(destinationFile)
        return DatabaseSnapshotInfo(
            snapshotFile = destinationFile,
            schemaVersion = schemaVersion,
            uncompressedSizeBytes = destinationFile.length(),
        )
    }

    override fun activeDatabaseFile(): File = dbFile

    override suspend fun closeForRestore() {
        closeCount++
    }

    override suspend fun reopenAndMigrate(restoredSchemaVersion: Int) {
        if (failOnReopen) {
            throw IllegalStateException("Simulated Room migration failure")
        }
        reopenCount++
        lastMigratedSchemaVersion = restoredSchemaVersion
    }

    override suspend fun checkIntegrity(databaseFile: File): IntegrityCheckResult {
        if (!databaseFile.isFile) {
            return IntegrityCheckResult(false, "file_missing")
        }
        val bytes = databaseFile.readBytes()
        if (bytes.size < HEADER_SIZE) {
            return IntegrityCheckResult(false, "truncated_header")
        }
        val magic = bytes.copyOfRange(0, MAGIC.size)
        if (!magic.contentEquals(MAGIC)) {
            return IntegrityCheckResult(false, "invalid_magic")
        }
        val expectedDigest = bytes.copyOfRange(MAGIC.size + 4, HEADER_SIZE)
        val payload = bytes.copyOfRange(HEADER_SIZE, bytes.size)
        val actualDigest = java.security.MessageDigest.getInstance("SHA-256").digest(payload)
        return if (expectedDigest.contentEquals(actualDigest)) {
            IntegrityCheckResult(true, "ok")
        } else {
            IntegrityCheckResult(false, "checksum_mismatch_corrupted")
        }
    }

    override suspend fun readSchemaVersion(databaseFile: File): Int {
        val bytes = databaseFile.readBytes()
        if (bytes.size < HEADER_SIZE) {
            throw IllegalStateException("Invalid database header")
        }
        val buf = ByteBuffer.wrap(bytes, MAGIC.size, 4)
        return buf.int
    }

    companion object {
        private val MAGIC = "MFLDB001".toByteArray(Charsets.US_ASCII)
        private const val HEADER_SIZE = 8 + 4 + 32
    }
}

/** Fast Argon2id parameters for unit tests (keeps production defaults at 64 MiB / 3 iterations). */
internal fun testRecoverySecretKdf(): RecoverySecretKdf = RecoverySecretKdf(
    defaultMemoryKiB = 1024,
    defaultIterations = 2,
    defaultParallelism = 1,
)
