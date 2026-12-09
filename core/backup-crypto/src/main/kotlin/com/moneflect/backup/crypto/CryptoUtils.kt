package com.moneflect.backup.crypto

import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64

object CryptoUtils {
    private val secureRandom = SecureRandom()
    private val hexChars = "0123456789abcdef".toCharArray()

    fun randomBytes(length: Int): ByteArray {
        require(length > 0) { "Random byte length must be positive" }
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(value: String): ByteArray = try {
        Base64.getDecoder().decode(value)
    } catch (e: IllegalArgumentException) {
        throw BackupVerificationException("Malformed Base64 payload in backup metadata", e)
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return toHex(digest)
    }

    fun constantTimeEqualsHex(a: String, b: String): Boolean {
        val normA = a.lowercase().toByteArray(Charsets.UTF_8)
        val normB = b.lowercase().toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(normA, normB)
    }

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}

/** Overwrites every byte in this array with zero to limit sensitive key material residency in RAM. */
fun ByteArray.wipe() {
    Arrays.fill(this, 0.toByte())
}

/** Overwrites every char in this array with NUL to limit secret residency in RAM. */
fun CharArray.wipe() {
    Arrays.fill(this, '\u0000')
}
