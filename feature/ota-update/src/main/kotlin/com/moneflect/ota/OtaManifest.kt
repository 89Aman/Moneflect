package com.moneflect.ota

import kotlinx.serialization.Serializable

/**
 * Signed/versioned release manifest describing a self-hosted Android APK update.
 */
@Serializable
data class OtaReleaseManifest(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val sha256Checksum: String,
    val sizeBytes: Long,
    val minAndroidSdk: Int,
    val releaseNotes: String,
    val publishedAtEpochMs: Long,
    val mandatory: Boolean = false,
    val signatureBase64: String? = null,
)

/**
 * Base exception for OTA update failures.
 */
open class OtaException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Raised when a manifest fails schema, policy, URL, or metadata validation.
 */
class OtaValidationException(
    message: String,
    cause: Throwable? = null,
) : OtaException(message, cause)

/**
 * Raised when downloading an OTA manifest or APK fails or exceeds limits.
 */
class OtaDownloadException(
    message: String,
    cause: Throwable? = null,
) : OtaException(message, cause)

/**
 * Raised when an APK fails size, SHA-256 checksum, or Ed25519 signature verification.
 */
class OtaVerificationException(
    message: String,
    cause: Throwable? = null,
) : OtaException(message, cause)
