package com.moneflect.backup.crypto

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Compresses database snapshots with GZIP and encrypts them using `AES-256-GCM`
 * with a fresh 96-bit nonce and versioned authenticated metadata (AAD).
 *
 * Binary `.enc` envelope layout:
 * ```
 * [0..3]   Magic bytes: "MFLB"
 * [4..5]   Format version (uint16 big-endian, currently 1)
 * [6..9]   Header JSON byte length (int32 big-endian)
 * [10..N]  UTF-8 JSON serialized BackupEnvelopeHeader
 * [N+1..]  AES-256-GCM ciphertext || 16-byte authentication tag
 * ```
 * The entire framing prefix `[0..N]` is authenticated as GCM AAD.
 */
class AesGcmBackupCipher(
    private val maxHeaderBytes: Int = DEFAULT_MAX_HEADER_BYTES,
    private val maxDecompressedBytes: Long = DEFAULT_MAX_DECOMPRESSED_BYTES,
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = false
    }

    /**
     * GZIP-compresses [plaintextSnapshotFile], encrypts it with [dek] using a fresh 96-bit nonce,
     * and writes the versioned `.enc` envelope to [encryptedOutputFile].
     *
     * Returns the authenticated [BackupEnvelopeHeader] embedded in the file.
     */
    fun encryptFile(
        plaintextSnapshotFile: File,
        encryptedOutputFile: File,
        dek: ByteArray,
        backupId: String,
        schemaVersion: Int,
        createdAtEpochMs: Long,
        keyBundle: KeyBundleMetadata,
    ): BackupEnvelopeHeader {
        require(dek.size == AES_256_KEY_BYTES) {
            "DEK must be $AES_256_KEY_BYTES bytes (256 bits)"
        }
        if (!plaintextSnapshotFile.isFile) {
            throw BackupEncryptionException("Snapshot file does not exist")
        }

        val nonce = CryptoUtils.randomBytes(GCM_NONCE_BYTES)
        val header = BackupEnvelopeHeader(
            formatVersion = BackupEnvelopeHeader.CURRENT_FORMAT_VERSION,
            backupId = backupId,
            schemaVersion = schemaVersion,
            createdAtEpochMs = createdAtEpochMs,
            nonceBase64 = CryptoUtils.encodeBase64(nonce),
            keyBundle = keyBundle,
        )

        val aadBytes = buildFramingPrefix(header)
        val compressedBytes = gzipCompressFile(plaintextSnapshotFile)

        try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val keySpec = SecretKeySpec(dek, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonce)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
            cipher.updateAAD(aadBytes)

            val ciphertext = cipher.doFinal(compressedBytes)
            encryptedOutputFile.parentFile?.mkdirs()
            encryptedOutputFile.outputStream().buffered().use { out ->
                out.write(aadBytes)
                out.write(ciphertext)
                out.flush()
            }
            return header
        } catch (e: BackupCryptoException) {
            throw e
        } catch (e: Exception) {
            throw BackupEncryptionException("Failed to encrypt backup payload", e)
        } finally {
            compressedBytes.wipe()
        }
    }

    /**
     * Reads and validates the framing prefix and [BackupEnvelopeHeader] of [encryptedFile]
     * without decrypting the payload.
     */
    fun readEnvelope(encryptedFile: File): ParsedBackupEnvelope {
        if (!encryptedFile.isFile) {
            throw BackupVerificationException("Encrypted backup file does not exist")
        }
        val totalLength = encryptedFile.length()
        if (totalLength < MIN_ENVELOPE_BYTES) {
            throw BackupVerificationException("Encrypted backup file is truncated or too small")
        }

        val aadBytes: ByteArray
        val headerJsonBytes: ByteArray
        val headerVersion: Int

        try {
            DataInputStream(encryptedFile.inputStream().buffered()).use { input ->
                val magic = ByteArray(MAGIC_BYTES.size)
                input.readFully(magic)
                if (!magic.contentEquals(MAGIC_BYTES)) {
                    throw BackupVerificationException("Invalid backup envelope magic header")
                }

                headerVersion = input.readUnsignedShort()
                if (headerVersion != BackupEnvelopeHeader.CURRENT_FORMAT_VERSION) {
                    throw BackupVerificationException("Unsupported backup envelope format version: $headerVersion")
                }

                val headerLen = input.readInt()
                if (headerLen <= 0 || headerLen > maxHeaderBytes) {
                    throw BackupVerificationException("Invalid backup envelope header length: $headerLen")
                }

                val prefixLen = FIXED_PREFIX_BYTES + headerLen
                if (totalLength < prefixLen + GCM_TAG_BYTES) {
                    throw BackupVerificationException("Encrypted backup payload is truncated")
                }

                headerJsonBytes = ByteArray(headerLen)
                input.readFully(headerJsonBytes)

                val baos = ByteArrayOutputStream(prefixLen)
                DataOutputStream(baos).use { dos ->
                    dos.write(magic)
                    dos.writeShort(headerVersion)
                    dos.writeInt(headerLen)
                    dos.write(headerJsonBytes)
                }
                aadBytes = baos.toByteArray()
            }
        } catch (e: BackupCryptoException) {
            throw e
        } catch (e: Exception) {
            throw BackupVerificationException("Failed to parse backup envelope header", e)
        }

        val header = try {
            json.decodeFromString<BackupEnvelopeHeader>(headerJsonBytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw BackupVerificationException("Malformed backup envelope header JSON", e)
        }

        if (header.formatVersion != headerVersion) {
            throw BackupVerificationException("Envelope format version mismatch between prefix and header")
        }
        if (header.encryptionAlgorithm != BackupEnvelopeHeader.ENCRYPTION_ALGORITHM_AES_256_GCM) {
            throw BackupVerificationException("Unsupported encryption algorithm: ${header.encryptionAlgorithm}")
        }
        if (header.compressionAlgorithm != BackupEnvelopeHeader.COMPRESSION_ALGORITHM_GZIP) {
            throw BackupVerificationException("Unsupported compression algorithm: ${header.compressionAlgorithm}")
        }

        val ciphertextOffset = aadBytes.size.toLong()
        val ciphertextLength = totalLength - ciphertextOffset
        return ParsedBackupEnvelope(
            header = header,
            aadBytes = aadBytes,
            ciphertextOffset = ciphertextOffset,
            ciphertextLength = ciphertextLength,
        )
    }

    /**
     * Verifies the AES-256-GCM authentication tag (including header AAD), decrypts the payload
     * using [dek], GZIP-decompresses it, and writes the plaintext snapshot to [decryptedOutputFile].
     *
     * Throws [BackupVerificationException] on any tampering, truncation, or wrong key.
     */
    fun decryptToFile(
        encryptedFile: File,
        decryptedOutputFile: File,
        dek: ByteArray,
    ): BackupEnvelopeHeader {
        require(dek.size == AES_256_KEY_BYTES) {
            "DEK must be $AES_256_KEY_BYTES bytes (256 bits)"
        }

        val envelope = readEnvelope(encryptedFile)
        val nonce = CryptoUtils.decodeBase64(envelope.header.nonceBase64)
        if (nonce.size != GCM_NONCE_BYTES) {
            throw BackupVerificationException("Invalid GCM nonce length: ${nonce.size}")
        }
        if (envelope.ciphertextLength > Int.MAX_VALUE) {
            throw BackupVerificationException("Encrypted backup exceeds supported single-shot buffer size")
        }

        val ciphertext = ByteArray(envelope.ciphertextLength.toInt())
        RandomAccessFile(encryptedFile, "r").use { raf ->
            raf.seek(envelope.ciphertextOffset)
            raf.readFully(ciphertext)
        }

        val compressedPlaintext: ByteArray = try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val keySpec = SecretKeySpec(dek, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonce)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            cipher.updateAAD(envelope.aadBytes)
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw BackupVerificationException("AES-256-GCM authentication tag verification failed", e)
        } catch (e: BackupCryptoException) {
            throw e
        } catch (e: Exception) {
            throw BackupVerificationException("Failed to decrypt backup payload", e)
        }

        try {
            gzipDecompressToFile(compressedPlaintext, decryptedOutputFile)
        } finally {
            compressedPlaintext.wipe()
        }

        return envelope.header
    }

    private fun buildFramingPrefix(header: BackupEnvelopeHeader): ByteArray {
        val headerJsonBytes = json.encodeToString(header).toByteArray(Charsets.UTF_8)
        if (headerJsonBytes.size > maxHeaderBytes) {
            throw BackupEncryptionException("Serialized backup header exceeds maximum allowed size")
        }
        val baos = ByteArrayOutputStream(FIXED_PREFIX_BYTES + headerJsonBytes.size)
        DataOutputStream(baos).use { dos ->
            dos.write(MAGIC_BYTES)
            dos.writeShort(header.formatVersion)
            dos.writeInt(headerJsonBytes.size)
            dos.write(headerJsonBytes)
        }
        return baos.toByteArray()
    }

    private fun gzipCompressFile(inputFile: File): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gzip ->
            inputFile.inputStream().buffered().use { input ->
                input.copyTo(gzip)
            }
        }
        return baos.toByteArray()
    }

    private fun gzipDecompressToFile(compressedBytes: ByteArray, outputFile: File) {
        outputFile.parentFile?.mkdirs()
        try {
            GZIPInputStream(ByteArrayInputStream(compressedBytes)).use { gzip ->
                outputFile.outputStream().buffered().use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var totalWritten = 0L
                    while (true) {
                        val read = gzip.read(buffer)
                        if (read == -1) break
                        totalWritten += read
                        if (totalWritten > maxDecompressedBytes) {
                            throw BackupVerificationException(
                                "Decompressed backup exceeds maximum allowed size ($maxDecompressedBytes bytes)"
                            )
                        }
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }
        } catch (e: BackupCryptoException) {
            outputFile.delete()
            throw e
        } catch (e: Exception) {
            outputFile.delete()
            throw BackupVerificationException("Failed to decompress decrypted backup payload", e)
        }
    }

    companion object {
        internal const val AES_256_KEY_BYTES: Int = 32
        internal const val GCM_NONCE_BYTES: Int = 12
        internal const val GCM_TAG_BITS: Int = 128
        internal const val GCM_TAG_BYTES: Int = GCM_TAG_BITS / 8
        private const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"
        private val MAGIC_BYTES: ByteArray = byteArrayOf(
            'M'.code.toByte(),
            'F'.code.toByte(),
            'L'.code.toByte(),
            'B'.code.toByte(),
        )
        private const val FIXED_PREFIX_BYTES: Int = 4 + 2 + 4
        private const val MIN_ENVELOPE_BYTES: Long = (FIXED_PREFIX_BYTES + GCM_TAG_BYTES).toLong()
        const val DEFAULT_MAX_HEADER_BYTES: Int = 1024 * 1024 // 1 MiB
        const val DEFAULT_MAX_DECOMPRESSED_BYTES: Long = 512L * 1024L * 1024L // 512 MiB
    }
}
