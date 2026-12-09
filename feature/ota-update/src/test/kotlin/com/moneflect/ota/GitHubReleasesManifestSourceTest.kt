package com.moneflect.ota

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleasesManifestSourceTest {

    private val sampleSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun `parses GitHub release JSON with APK asset, digest, and body metadata`() = runTest {
        val releaseJson = """
            {
              "tag_name": "v1.4.0",
              "name": "Moneflect 1.4.0",
              "published_at": "2026-12-01T10:00:00Z",
              "body": "Performance improvements and bug fixes.\n- versionCode: 14\n- minAndroidSdk: 28\n- mandatory: true\n- signatureBase64: c2lnbmF0dXJlCg==",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/owner/repo/releases/download/v1.4.0/checksums.txt",
                  "size": 128
                },
                {
                  "name": "moneflect-v1.4.0-release.apk",
                  "browser_download_url": "https://github.com/owner/repo/releases/download/v1.4.0/moneflect-v1.4.0-release.apk",
                  "size": 18456789,
                  "digest": "sha256:$sampleSha256"
                }
              ]
            }
        """.trimIndent()

        val source = GitHubReleasesManifestSource(
            owner = "owner",
            repo = "repo",
            fetcher = HttpsTextFetcher { _, _ -> releaseJson },
        )

        val manifest = source.fetchLatestManifest()
        assertEquals(14, manifest.versionCode)
        assertEquals("1.4.0", manifest.versionName)
        assertEquals(
            "https://github.com/owner/repo/releases/download/v1.4.0/moneflect-v1.4.0-release.apk",
            manifest.downloadUrl,
        )
        assertEquals(sampleSha256, manifest.sha256Checksum)
        assertEquals(18_456_789L, manifest.sizeBytes)
        assertEquals(28, manifest.minAndroidSdk)
        assertTrue(manifest.mandatory)
        assertEquals("c2lnbmF0dXJlCg==", manifest.signatureBase64)
        assertTrue(manifest.publishedAtEpochMs > 0L)
        assertTrue(manifest.releaseNotes.contains("Performance improvements"))
    }

    @Test
    fun `parses versionCode from tag suffix and sha256 from release body when asset digest is absent`() {
        val releaseJson = """
            {
              "tag_name": "v2.1.0+21",
              "body": "sha256: $sampleSha256",
              "assets": [
                {
                  "name": "app-release.apk",
                  "browser_download_url": "https://github.com/owner/repo/releases/download/v2.1.0+21/app-release.apk",
                  "size": 9000000
                }
              ]
            }
        """.trimIndent()

        val source = GitHubReleasesManifestSource(owner = "owner", repo = "repo")
        val manifest = source.parseReleaseJson(releaseJson)
        assertEquals(21, manifest.versionCode)
        assertEquals("2.1.0", manifest.versionName)
        assertEquals(sampleSha256, manifest.sha256Checksum)
        assertEquals(26, manifest.minAndroidSdk)
    }

    @Test(expected = OtaValidationException::class)
    fun `rejects GitHub release without APK asset`() {
        val releaseJson = """
            {
              "tag_name": "v1.4.0+14",
              "body": "sha256: $sampleSha256",
              "assets": [
                {
                  "name": "source.zip",
                  "browser_download_url": "https://github.com/owner/repo/releases/download/v1.4.0/source.zip",
                  "size": 1000
                }
              ]
            }
        """.trimIndent()

        val source = GitHubReleasesManifestSource(owner = "owner", repo = "repo")
        source.parseReleaseJson(releaseJson)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `HttpsJsonManifestSource rejects non-HTTPS manifest URL`() {
        HttpsJsonManifestSource(manifestUrl = "http://insecure.example/manifest.json")
    }
}
