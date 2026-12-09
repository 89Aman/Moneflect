package com.moneflect.part2.localai.model

import kotlinx.serialization.Serializable
import java.nio.file.Path

/**
 * Specification of a post-install on-device LLM artifact (never bundled in APK).
 * Exact byte size and SHA-256 checksum must match the release artifact before activation.
 */
@Serializable
data class ModelArtifactSpec(
    val artifactId: String = DEFAULT_ARTIFACT_ID,
    val modelName: String = DEFAULT_MODEL_NAME,
    val quantization: String = DEFAULT_QUANTIZATION,
    val fileName: String,
    val version: String,
    val exactSizeBytes: Long,
    val expectedSha256: String,
    val downloadUrl: String? = null,
    val licenseNotice: String = DEFAULT_LICENSE_NOTICE,
) {
    init {
        require(artifactId.isNotBlank()) { "artifactId must not be blank" }
        require(modelName.isNotBlank()) { "modelName must not be blank" }
        require(quantization.isNotBlank()) { "quantization must not be blank" }
        require(fileName.endsWith(".litertlm")) {
            "Model artifact must be a .litertlm file, got: $fileName"
        }
        require(!fileName.contains("/") && !fileName.contains("\\") && !fileName.contains("..")) {
            "fileName must be a plain filename without path traversal, got: $fileName"
        }
        require(version.isNotBlank()) { "version must not be blank" }
        require(exactSizeBytes > 0L) { "exactSizeBytes must be positive, got: $exactSizeBytes" }
        require(SHA256_HEX_REGEX.matches(expectedSha256)) {
            "expectedSha256 must be a 64-character lowercase hex digest"
        }
    }

    companion object {
        const val DEFAULT_ARTIFACT_ID: String = "gemma-3-1b-it-int4"
        const val DEFAULT_MODEL_NAME: String = "Gemma 3 1B IT"
        const val DEFAULT_QUANTIZATION: String = "INT4"
        const val DEFAULT_LICENSE_NOTICE: String =
            "Gemma Terms of Use apply. On-device model is optional and downloaded only after user confirmation."
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    }
}

/**
 * Runtime configuration for LiteRT-LM execution.
 * Starts at 2K-4K context tokens as mandated by the Part 2 architecture plan.
 */
data class LiteRtLmConfig(
    val contextLengthTokens: Int = 2048,
    val maxOutputTokens: Int = 512,
    val temperature: Float = 0.1f,
    val idleUnloadTimeoutMillis: Long = 5L * 60L * 1000L,
    val minAvailableMemoryBytes: Long = 512L * 1024L * 1024L,
    val runtimeCacheDir: Path? = null,
) {
    init {
        require(contextLengthTokens in MIN_CONTEXT_TOKENS..MAX_CONTEXT_TOKENS) {
            "contextLengthTokens must be in $MIN_CONTEXT_TOKENS..$MAX_CONTEXT_TOKENS, got $contextLengthTokens"
        }
        require(maxOutputTokens in 1..contextLengthTokens) {
            "maxOutputTokens must be in 1..$contextLengthTokens, got $maxOutputTokens"
        }
        require(temperature in 0.0f..2.0f) {
            "temperature must be in 0.0..2.0, got $temperature"
        }
        require(idleUnloadTimeoutMillis > 0L) {
            "idleUnloadTimeoutMillis must be positive, got $idleUnloadTimeoutMillis"
        }
        require(minAvailableMemoryBytes > 0L) {
            "minAvailableMemoryBytes must be positive, got $minAvailableMemoryBytes"
        }
    }

    companion object {
        const val MIN_CONTEXT_TOKENS: Int = 2048
        const val MAX_CONTEXT_TOKENS: Int = 4096
    }
}

/**
 * Persisted metadata for the currently active verified on-device model.
 */
@Serializable
data class InstalledModelRecord(
    val artifactId: String,
    val modelName: String,
    val quantization: String,
    val version: String,
    val fileName: String,
    val exactSizeBytes: Long,
    val sha256: String,
    val relativeModelPath: String,
    val installedAtEpochMillis: Long,
)

/**
 * Pre-download confirmation prompt state presented to the user before any download starts.
 */
data class PreDownloadConfirmation(
    val spec: ModelArtifactSpec,
    val wifiOnlyEnabled: Boolean,
    val primaryActionLabel: String = "Download AI model",
    val dismissActionLabel: String = "Not now",
) {
    val exactSizeBytes: Long get() = spec.exactSizeBytes
}

/**
 * Observable lifecycle state of the post-install model download and activation flow.
 */
sealed interface ModelDownloadState {
    data class NotInstalled(
        val confirmation: PreDownloadConfirmation,
    ) : ModelDownloadState

    data class DeclinedByUser(
        val confirmation: PreDownloadConfirmation,
    ) : ModelDownloadState

    data class WaitingForWifi(
        val spec: ModelArtifactSpec,
        val previousActive: InstalledModelRecord? = null,
    ) : ModelDownloadState

    data class Downloading(
        val spec: ModelArtifactSpec,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val previousActive: InstalledModelRecord? = null,
    ) : ModelDownloadState {
        val progressFraction: Double
            get() = if (totalBytes <= 0L) 0.0 else (downloadedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0)
    }

    data class Verifying(
        val spec: ModelArtifactSpec,
        val previousActive: InstalledModelRecord? = null,
    ) : ModelDownloadState

    data class Ready(
        val installed: InstalledModelRecord,
    ) : ModelDownloadState

    data class Cancelled(
        val spec: ModelArtifactSpec,
        val previousActive: InstalledModelRecord? = null,
    ) : ModelDownloadState

    data class Failed(
        val spec: ModelArtifactSpec,
        val reason: String,
        val retryable: Boolean = true,
        val previousActive: InstalledModelRecord? = null,
    ) : ModelDownloadState
}
