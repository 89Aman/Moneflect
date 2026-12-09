package com.moneflect.ota

import java.net.URI
import java.net.URISyntaxException

/**
 * Reasons why an [OtaReleaseManifest] is rejected by [OtaVersionPolicy].
 */
enum class RejectionReason {
    INSECURE_URL,
    SAME_VERSION,
    DOWNGRADE,
    UNSUPPORTED_ANDROID_SDK,
    INVALID_SIZE,
    INVALID_CHECKSUM,
    INVALID_VERSION_METADATA,
}

/**
 * Outcome of evaluating an [OtaReleaseManifest] against the current installation and security policy.
 */
sealed interface OtaPolicyResult {
    data class UpdateAvailable(val manifest: OtaReleaseManifest) : OtaPolicyResult
    data class Rejected(
        val reason: RejectionReason,
        val message: String,
    ) : OtaPolicyResult
}

/**
 * Enforces strict OTA release validation:
 * - HTTPS-only download URLs
 * - No downgrades or same-version reinstalls (`manifest.versionCode <= currentVersionCode`)
 * - Minimum Android SDK compatibility (`currentSdkInt < manifest.minAndroidSdk`)
 * - Bounded positive APK size (default max 250 MiB)
 * - Valid 64-character hexadecimal SHA-256 checksum
 */
class OtaVersionPolicy(
    val maxApkSizeBytes: Long = DEFAULT_MAX_APK_SIZE_BYTES,
) {
    init {
        require(maxApkSizeBytes > 0L) { "maxApkSizeBytes must be positive" }
    }

    /**
     * Validates manifest integrity fields independent of the currently installed app version.
     * Returns null when all static fields are valid, or [OtaPolicyResult.Rejected] otherwise.
     */
    fun validateManifest(manifest: OtaReleaseManifest): OtaPolicyResult.Rejected? {
        if (manifest.versionCode <= 0 || manifest.versionName.isBlank() || manifest.minAndroidSdk <= 0) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.INVALID_VERSION_METADATA,
                message = "Manifest contains invalid version metadata",
            )
        }

        if (!isValidHttpsUrl(manifest.downloadUrl)) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.INSECURE_URL,
                message = "Download URL must be a valid HTTPS URL",
            )
        }

        if (manifest.sizeBytes <= 0L || manifest.sizeBytes > maxApkSizeBytes) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.INVALID_SIZE,
                message = "APK size ${manifest.sizeBytes} bytes is outside allowed range (1..$maxApkSizeBytes)",
            )
        }

        if (!isValidSha256Hex(manifest.sha256Checksum)) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.INVALID_CHECKSUM,
                message = "SHA-256 checksum must be a 64-character hexadecimal string",
            )
        }

        return null
    }

    /**
     * Evaluates [manifest] against [currentVersionCode] and [currentSdkInt].
     */
    fun evaluate(
        manifest: OtaReleaseManifest,
        currentVersionCode: Int,
        currentSdkInt: Int,
    ): OtaPolicyResult {
        validateManifest(manifest)?.let { return it }

        if (manifest.versionCode < currentVersionCode) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.DOWNGRADE,
                message = "Downgrade rejected: manifest versionCode ${manifest.versionCode} < installed $currentVersionCode",
            )
        }

        if (manifest.versionCode == currentVersionCode) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.SAME_VERSION,
                message = "Already on versionCode $currentVersionCode",
            )
        }

        if (currentSdkInt < manifest.minAndroidSdk) {
            return OtaPolicyResult.Rejected(
                reason = RejectionReason.UNSUPPORTED_ANDROID_SDK,
                message = "Update requires Android API ${manifest.minAndroidSdk}, device is API $currentSdkInt",
            )
        }

        return OtaPolicyResult.UpdateAvailable(manifest)
    }

    companion object {
        const val DEFAULT_MAX_APK_SIZE_BYTES: Long = 250L * 1024L * 1024L
        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")

        /**
         * Returns true only when [url] is a well-formed `https://` URI with a non-blank host
         * and no embedded control characters or whitespace.
         */
        fun isValidHttpsUrl(url: String): Boolean {
            if (url.isBlank()) return false
            if (url.any { it.isWhitespace() || it.code < 0x20 }) return false
            val uri = try {
                URI(url)
            } catch (_: URISyntaxException) {
                return false
            }
            if (!"https".equals(uri.scheme, ignoreCase = true)) return false
            if (uri.host.isNullOrBlank()) return false
            return true
        }

        /**
         * Returns true when [value] is a 64-character hexadecimal SHA-256 digest.
         */
        fun isValidSha256Hex(value: String): Boolean = SHA256_HEX_REGEX.matches(value)
    }
}
