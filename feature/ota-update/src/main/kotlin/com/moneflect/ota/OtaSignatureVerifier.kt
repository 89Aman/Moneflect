package com.moneflect.ota

import java.util.Base64
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/**
 * Verifies a cryptographic signature over an APK's SHA-256 digest.
 */
interface OtaSignatureVerifier {
    /**
     * Returns true when [signatureBase64] is a valid signature over the 32-byte SHA-256 digest
     * represented by [sha256Hex].
     */
    fun verify(sha256Hex: String, signatureBase64: String?): Boolean
}

/**
 * Ed25519 signature verifier backed by BouncyCastle lightweight crypto so it works identically
 * across JVM unit tests and Android API 26+ devices.
 *
 * Verifies the 64-byte raw Ed25519 signature (Base64-encoded in [OtaReleaseManifest.signatureBase64])
 * over the 32-byte raw SHA-256 digest decoded from [OtaReleaseManifest.sha256Checksum].
 */
class Ed25519SignatureVerifier(
    publicKeyBytes: ByteArray,
) : OtaSignatureVerifier {

    private val publicKeyParams: Ed25519PublicKeyParameters

    init {
        require(publicKeyBytes.size == Ed25519PublicKeyParameters.KEY_SIZE) {
            "Ed25519 public key must be exactly ${Ed25519PublicKeyParameters.KEY_SIZE} bytes"
        }
        publicKeyParams = Ed25519PublicKeyParameters(publicKeyBytes.copyOf(), 0)
    }

    constructor(publicKeyBase64: String) : this(decodeBase64Strict(publicKeyBase64))

    override fun verify(sha256Hex: String, signatureBase64: String?): Boolean {
        if (signatureBase64.isNullOrBlank()) return false
        if (!OtaVersionPolicy.isValidSha256Hex(sha256Hex)) return false

        val signatureBytes = try {
            Base64.getDecoder().decode(signatureBase64.trim())
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (signatureBytes.size != ED25519_SIGNATURE_SIZE) return false

        val digestBytes = hexToBytes(sha256Hex)
        return try {
            val signer = Ed25519Signer()
            signer.init(false, publicKeyParams)
            signer.update(digestBytes, 0, digestBytes.size)
            signer.verifySignature(signatureBytes)
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val ED25519_SIGNATURE_SIZE = 64

        private fun decodeBase64Strict(value: String): ByteArray {
            require(value.isNotBlank()) { "Public key Base64 must not be blank" }
            return try {
                Base64.getDecoder().decode(value.trim())
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("Malformed Base64 Ed25519 public key", e)
            }
        }

        internal fun hexToBytes(hex: String): ByteArray {
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                val hi = Character.digit(hex[i * 2], 16)
                val lo = Character.digit(hex[i * 2 + 1], 16)
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }
    }
}
