package com.moneflect.ota

import com.moneflect.backup.crypto.CryptoUtils
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OtaUpgradeManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeManifestSource(
        private val manifest: OtaReleaseManifest,
    ) : OtaManifestSource {
        override suspend fun fetchLatestManifest(): OtaReleaseManifest = manifest
    }

    private class FakeOtaDownloader(
        private val bytesToWrite: ByteArray,
    ) : OtaDownloader {
        var downloadCalls: Int = 0

        override suspend fun download(
            httpsUrl: String,
            destinationFile: File,
            maxBytes: Long,
            onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
        ): Long {
            downloadCalls++
            destinationFile.parentFile?.mkdirs()
            destinationFile.writeBytes(bytesToWrite)
            onProgress(bytesToWrite.size.toLong(), bytesToWrite.size.toLong())
            return bytesToWrite.size.toLong()
        }
    }

    private fun generateEd25519KeyPair(): Pair<Ed25519PrivateKeyParameters, ByteArray> {
        val privateKey = Ed25519PrivateKeyParameters(SecureRandom())
        val publicKeyBytes = privateKey.generatePublicKey().encoded
        return privateKey to publicKeyBytes
    }

    private fun signSha256Hex(privateKey: Ed25519PrivateKeyParameters, sha256Hex: String): String {
        val digestBytes = Ed25519SignatureVerifier.hexToBytes(sha256Hex)
        val signer = Ed25519Signer()
        signer.init(true, privateKey)
        signer.update(digestBytes, 0, digestBytes.size)
        return Base64.getEncoder().encodeToString(signer.generateSignature())
    }

    private fun manifestForPayload(
        payload: ByteArray,
        versionCode: Int = 20,
        sha256Override: String? = null,
        sizeOverride: Long? = null,
        downloadUrl: String = "https://releases.moneflect.example/moneflect-2.0.apk",
        signatureBase64: String? = null,
    ): OtaReleaseManifest {
        val actualSha256 = CryptoUtils.sha256Hex(payload)
        return OtaReleaseManifest(
            versionCode = versionCode,
            versionName = "2.0.0",
            downloadUrl = downloadUrl,
            sha256Checksum = sha256Override ?: actualSha256,
            sizeBytes = sizeOverride ?: payload.size.toLong(),
            minAndroidSdk = 26,
            releaseNotes = "Self-hosted OTA release",
            publishedAtEpochMs = 1_750_000_000_000L,
            mandatory = false,
            signatureBase64 = signatureBase64,
        )
    }

    @Test
    fun `valid APK is verified and promoted to ReadyToInstall`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val otaDir = tempFolder.newFolder("ota")
        val apkBytes = "PK\u0003\u0004valid-apk-content-for-testing".toByteArray()
        val manifest = manifestForPayload(apkBytes, versionCode = 20)

        val manager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(manifest),
            downloader = FakeOtaDownloader(apkBytes),
            otaCacheDir = otaDir,
            currentVersionCode = 19,
            currentSdkInt = 34,
            ioDispatcher = dispatcher,
        )

        val checkState = manager.checkForUpdate()
        assertTrue(checkState is OtaUpgradeState.UpdateAvailable)

        val result = manager.downloadAndVerify(manifest)
        assertTrue(result is OtaUpgradeState.ReadyToInstall)
        val ready = result as OtaUpgradeState.ReadyToInstall
        assertTrue(ready.apkFile.exists())
        assertEquals(apkBytes.toList(), ready.apkFile.readBytes().toList())
        assertEquals(manifest, ready.manifest)

        // No leftover .part temp files
        val partFiles = otaDir.listFiles()?.filter { it.name.endsWith(".part") }.orEmpty()
        assertTrue(partFiles.isEmpty())
    }

    @Test
    fun `tampered APK with bad SHA-256 is rejected and temp file is deleted`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val otaDir = tempFolder.newFolder("ota")
        val expectedBytes = "expected-original-apk-bytes".toByteArray()
        val tamperedBytes = "tampered-modified-apk-bytes".toByteArray()
        assertEquals(expectedBytes.size, tamperedBytes.size)
        val manifest = manifestForPayload(expectedBytes, versionCode = 21)

        val manager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(manifest),
            downloader = FakeOtaDownloader(tamperedBytes),
            otaCacheDir = otaDir,
            currentVersionCode = 19,
            currentSdkInt = 34,
            ioDispatcher = dispatcher,
        )

        val result = manager.downloadAndVerify(manifest)
        assertTrue(result is OtaUpgradeState.Error)
        assertTrue((result as OtaUpgradeState.Error).message.contains("SHA-256", ignoreCase = true))

        // Must leave ZERO temp or APK files on disk
        val remaining = otaDir.listFiles().orEmpty()
        assertTrue("Expected empty otaDir after tampered download, found: ${remaining.map { it.name }}", remaining.isEmpty())
    }

    @Test
    fun `truncated APK is rejected and temp file is deleted`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val otaDir = tempFolder.newFolder("ota")
        val fullBytes = "full-apk-payload-bytes-1234567890".toByteArray()
        val truncatedBytes = fullBytes.copyOf(fullBytes.size - 5)
        val manifest = manifestForPayload(fullBytes, versionCode = 22)

        val manager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(manifest),
            downloader = FakeOtaDownloader(truncatedBytes),
            otaCacheDir = otaDir,
            currentVersionCode = 19,
            currentSdkInt = 34,
            ioDispatcher = dispatcher,
        )

        val result = manager.downloadAndVerify(manifest)
        assertTrue(result is OtaUpgradeState.Error)
        assertTrue((result as OtaUpgradeState.Error).message.contains("size", ignoreCase = true))
        assertTrue(otaDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `oversized APK is rejected and temp file is deleted`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val otaDir = tempFolder.newFolder("ota")
        val expectedBytes = "expected-apk".toByteArray()
        val oversizedBytes = "expected-apk-plus-extra-malicious-trailer".toByteArray()
        val manifest = manifestForPayload(expectedBytes, versionCode = 23)

        val manager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(manifest),
            downloader = FakeOtaDownloader(oversizedBytes),
            otaCacheDir = otaDir,
            currentVersionCode = 19,
            currentSdkInt = 34,
            ioDispatcher = dispatcher,
        )

        val result = manager.downloadAndVerify(manifest)
        assertTrue(result is OtaUpgradeState.Error)
        assertTrue((result as OtaUpgradeState.Error).message.contains("size", ignoreCase = true))
        assertTrue(otaDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `Ed25519 valid signature succeeds, invalid and missing signatures are rejected`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (privateKey, publicKeyBytes) = generateEd25519KeyPair()
        val (wrongPrivateKey, _) = generateEd25519KeyPair()
        val verifier = Ed25519SignatureVerifier(publicKeyBytes)

        val apkBytes = "signed-personal-build-apk-payload".toByteArray()
        val sha256 = CryptoUtils.sha256Hex(apkBytes)
        val validSig = signSha256Hex(privateKey, sha256)
        val wrongSig = signSha256Hex(wrongPrivateKey, sha256)

        // 1. Valid signature
        val otaDirValid = tempFolder.newFolder("ota-valid")
        val validManifest = manifestForPayload(apkBytes, versionCode = 30, signatureBase64 = validSig)
        val validManager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(validManifest),
            downloader = FakeOtaDownloader(apkBytes),
            otaCacheDir = otaDirValid,
            currentVersionCode = 29,
            currentSdkInt = 34,
            signatureVerifier = verifier,
            requireSignature = true,
            ioDispatcher = dispatcher,
        )
        val validResult = validManager.downloadAndVerify(validManifest)
        assertTrue(validResult is OtaUpgradeState.ReadyToInstall)
        assertTrue((validResult as OtaUpgradeState.ReadyToInstall).apkFile.exists())

        // 2. Invalid signature (wrong key)
        val otaDirInvalid = tempFolder.newFolder("ota-invalid")
        val invalidManifest = manifestForPayload(apkBytes, versionCode = 30, signatureBase64 = wrongSig)
        val invalidManager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(invalidManifest),
            downloader = FakeOtaDownloader(apkBytes),
            otaCacheDir = otaDirInvalid,
            currentVersionCode = 29,
            currentSdkInt = 34,
            signatureVerifier = verifier,
            requireSignature = true,
            ioDispatcher = dispatcher,
        )
        val invalidResult = invalidManager.downloadAndVerify(invalidManifest)
        assertTrue(invalidResult is OtaUpgradeState.Error)
        assertTrue((invalidResult as OtaUpgradeState.Error).message.contains("signature", ignoreCase = true))
        assertTrue(otaDirInvalid.listFiles().orEmpty().isEmpty())

        // 3. Missing signature when required
        val otaDirMissing = tempFolder.newFolder("ota-missing")
        val missingSigManifest = manifestForPayload(apkBytes, versionCode = 30, signatureBase64 = null)
        val missingDownloader = FakeOtaDownloader(apkBytes)
        val missingManager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(missingSigManifest),
            downloader = missingDownloader,
            otaCacheDir = otaDirMissing,
            currentVersionCode = 29,
            currentSdkInt = 34,
            signatureVerifier = verifier,
            requireSignature = true,
            ioDispatcher = dispatcher,
        )
        val missingResult = missingManager.downloadAndVerify(missingSigManifest)
        assertTrue(missingResult is OtaUpgradeState.Error)
        assertTrue((missingResult as OtaUpgradeState.Error).message.contains("signature", ignoreCase = true))
        assertEquals(0, missingDownloader.downloadCalls)
        assertTrue(otaDirMissing.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `checkForUpdate returns UpToDate for same version and Error for downgrade`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val otaDir = tempFolder.newFolder("ota-check")
        val payload = "apk".toByteArray()

        val sameManifest = manifestForPayload(payload, versionCode = 15)
        val sameManager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(sameManifest),
            downloader = FakeOtaDownloader(payload),
            otaCacheDir = otaDir,
            currentVersionCode = 15,
            currentSdkInt = 34,
            ioDispatcher = dispatcher,
        )
        assertEquals(OtaUpgradeState.UpToDate, sameManager.checkForUpdate())

        val olderManifest = manifestForPayload(payload, versionCode = 14)
        val downgradeManager = OtaUpgradeManager(
            manifestSource = FakeManifestSource(olderManifest),
            downloader = FakeOtaDownloader(payload),
            otaCacheDir = otaDir,
            currentVersionCode = 15,
            currentSdkInt = 34,
            ioDispatcher = dispatcher,
        )
        val downgradeResult = downgradeManager.checkForUpdate()
        assertTrue(downgradeResult is OtaUpgradeState.Error)
        assertFalse(downgradeResult is OtaUpgradeState.UpdateAvailable)
    }
}
