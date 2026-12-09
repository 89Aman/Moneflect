package com.moneflect.part2.localai.download

import com.moneflect.part2.localai.model.ModelArtifactSpec
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Network connectivity classification used to enforce the user's Wi-Fi-only download preference.
 */
enum class NetworkState {
    WIFI,
    CELLULAR_METERED,
    OFFLINE,
}

/**
 * Injectable connectivity provider for download policy enforcement.
 */
fun interface NetworkPolicyChecker {
    fun currentNetworkState(): NetworkState
}

/**
 * Abstraction for downloading a versioned `.litertlm` artifact into a staging file.
 * Implementations must support cooperative coroutine cancellation and report progress.
 */
interface ArtifactDownloader {
    suspend fun download(
        spec: ModelArtifactSpec,
        destinationFile: Path,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    )
}

/**
 * Deterministic SHA-256 checksum utility for verifying downloaded or sideloaded model files.
 */
object Sha256Verifier {
    private const val BUFFER_SIZE = 64 * 1024

    fun computeSha256Hex(file: Path): String {
        Files.newInputStream(file).use { input ->
            return computeSha256Hex(input)
        }
    }

    fun computeSha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString(separator = "") { byte ->
            "%02x".format(byte)
        }
    }

    fun verify(file: Path, expectedSizeBytes: Long, expectedSha256Hex: String): VerificationResult {
        if (!Files.isRegularFile(file)) {
            return VerificationResult.Failed("Artifact file does not exist")
        }
        val actualSize = Files.size(file)
        if (actualSize != expectedSizeBytes) {
            return VerificationResult.Failed(
                "Artifact size mismatch: expected $expectedSizeBytes bytes, got $actualSize bytes",
            )
        }
        val actualSha256 = computeSha256Hex(file)
        if (!MessageDigest.isEqual(
                actualSha256.toByteArray(Charsets.US_ASCII),
                expectedSha256Hex.lowercase().toByteArray(Charsets.US_ASCII),
            )
        ) {
            return VerificationResult.Failed(
                "SHA-256 checksum mismatch: expected $expectedSha256Hex, got $actualSha256",
            )
        }
        return VerificationResult.Verified(actualSize, actualSha256)
    }
}

sealed interface VerificationResult {
    data class Verified(
        val sizeBytes: Long,
        val sha256: String,
    ) : VerificationResult

    data class Failed(
        val reason: String,
    ) : VerificationResult
}
