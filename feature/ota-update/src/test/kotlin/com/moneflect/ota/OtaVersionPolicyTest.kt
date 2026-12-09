package com.moneflect.ota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaVersionPolicyTest {

    private val policy = OtaVersionPolicy()

    private fun validManifest(
        versionCode: Int = 20,
        versionName: String = "2.0.0",
        downloadUrl: String = "https://releases.moneflect.example/app-2.0.0.apk",
        sha256Checksum: String = "a".repeat(64),
        sizeBytes: Long = 12_345_678L,
        minAndroidSdk: Int = 26,
    ) = OtaReleaseManifest(
        versionCode = versionCode,
        versionName = versionName,
        downloadUrl = downloadUrl,
        sha256Checksum = sha256Checksum,
        sizeBytes = sizeBytes,
        minAndroidSdk = minAndroidSdk,
        releaseNotes = "Bug fixes and improvements",
        publishedAtEpochMs = 1_750_000_000_000L,
    )

    @Test
    fun `newer compatible version over HTTPS is accepted`() {
        val manifest = validManifest(versionCode = 20, minAndroidSdk = 26)
        val result = policy.evaluate(manifest, currentVersionCode = 19, currentSdkInt = 34)
        assertTrue(result is OtaPolicyResult.UpdateAvailable)
        assertEquals(manifest, (result as OtaPolicyResult.UpdateAvailable).manifest)
    }

    @Test
    fun `same version is rejected`() {
        val manifest = validManifest(versionCode = 19)
        val result = policy.evaluate(manifest, currentVersionCode = 19, currentSdkInt = 34)
        assertTrue(result is OtaPolicyResult.Rejected)
        assertEquals(RejectionReason.SAME_VERSION, (result as OtaPolicyResult.Rejected).reason)
    }

    @Test
    fun `older version downgrade is rejected`() {
        val manifest = validManifest(versionCode = 18)
        val result = policy.evaluate(manifest, currentVersionCode = 19, currentSdkInt = 34)
        assertTrue(result is OtaPolicyResult.Rejected)
        assertEquals(RejectionReason.DOWNGRADE, (result as OtaPolicyResult.Rejected).reason)
    }

    @Test
    fun `incompatible minAndroidSdk is rejected`() {
        val manifest = validManifest(versionCode = 20, minAndroidSdk = 33)
        val result = policy.evaluate(manifest, currentVersionCode = 19, currentSdkInt = 30)
        assertTrue(result is OtaPolicyResult.Rejected)
        assertEquals(RejectionReason.UNSUPPORTED_ANDROID_SDK, (result as OtaPolicyResult.Rejected).reason)
    }

    @Test
    fun `non-HTTPS and malformed URLs are rejected`() {
        val badUrls = listOf(
            "http://releases.moneflect.example/app.apk",
            "file:///sdcard/app.apk",
            "",
            "   ",
            "https://",
            "not a url",
            "https://releases.moneflect.example/app 1.apk",
        )
        badUrls.forEach { badUrl ->
            assertFalse("Expected URL to be rejected: $badUrl", OtaVersionPolicy.isValidHttpsUrl(badUrl))
            val result = policy.evaluate(validManifest(downloadUrl = badUrl), currentVersionCode = 10, currentSdkInt = 34)
            assertTrue("Expected Rejected for $badUrl", result is OtaPolicyResult.Rejected)
            assertEquals(RejectionReason.INSECURE_URL, (result as OtaPolicyResult.Rejected).reason)
        }
    }

    @Test
    fun `zero negative and oversized APK sizes are rejected`() {
        val badSizes = listOf(0L, -100L, OtaVersionPolicy.DEFAULT_MAX_APK_SIZE_BYTES + 1L)
        badSizes.forEach { size ->
            val result = policy.evaluate(validManifest(sizeBytes = size), currentVersionCode = 10, currentSdkInt = 34)
            assertTrue(result is OtaPolicyResult.Rejected)
            assertEquals(RejectionReason.INVALID_SIZE, (result as OtaPolicyResult.Rejected).reason)
        }
    }

    @Test
    fun `invalid SHA-256 checksum is rejected`() {
        val badChecksums = listOf("", "abc123", "z".repeat(64), "a".repeat(63), "a".repeat(65))
        badChecksums.forEach { checksum ->
            val result = policy.evaluate(validManifest(sha256Checksum = checksum), currentVersionCode = 10, currentSdkInt = 34)
            assertTrue(result is OtaPolicyResult.Rejected)
            assertEquals(RejectionReason.INVALID_CHECKSUM, (result as OtaPolicyResult.Rejected).reason)
        }
    }
}
