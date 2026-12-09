package com.moneflect.part2.localai

import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.localai.download.ArtifactDownloader
import com.moneflect.part2.localai.download.ModelArtifactManager
import com.moneflect.part2.localai.download.NetworkPolicyChecker
import com.moneflect.part2.localai.download.NetworkState
import com.moneflect.part2.localai.download.Sha256Verifier
import com.moneflect.part2.localai.model.ModelArtifactSpec
import com.moneflect.part2.localai.model.ModelDownloadState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class ModelArtifactManagerTest {

    @TempDir
    lateinit var tempDir: Path

    private fun specForBytes(
        bytes: ByteArray,
        version: String = "1.0.0",
        fileName: String = "gemma-3-1b-it-int4.litertlm",
    ): ModelArtifactSpec {
        val sha256 = Sha256Verifier.computeSha256Hex(ByteArrayInputStream(bytes))
        return ModelArtifactSpec(
            fileName = fileName,
            version = version,
            exactSizeBytes = bytes.size.toLong(),
            expectedSha256 = sha256,
            downloadUrl = "https://example.invalid/models/$version/$fileName",
        )
    }

    @Test
    fun `pre-download state exposes exact byte size, actions, and blocks unconfirmed downloads`() = runTest {
        val payload = "gemma-3-1b-int4-payload-v1".toByteArray()
        val spec = specForBytes(payload)
        val downloadCalls = AtomicInteger(0)
        val manager = ModelArtifactManager(
            appPrivateModelsDir = tempDir.resolve("models"),
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    downloadCalls.incrementAndGet()
                    Files.write(destinationFile, payload)
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            clockProvider = ClockProvider { 1_700_000_000_000L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            initialWifiOnly = true,
        )

        val initial = manager.state.value as ModelDownloadState.NotInstalled
        assertEquals(payload.size.toLong(), initial.confirmation.exactSizeBytes)
        assertEquals("Download AI model", initial.confirmation.primaryActionLabel)
        assertEquals("Not now", initial.confirmation.dismissActionLabel)
        assertTrue(initial.confirmation.wifiOnlyEnabled)

        // Calling download without explicit user confirmation must never touch the network.
        val blocked = manager.confirmAndDownload(spec = spec, userConfirmed = false)
        assertTrue(blocked is ModelDownloadState.NotInstalled)
        assertEquals(0, downloadCalls.get())
        assertNull(manager.activeModelPath())

        // User choosing "Not now" transitions cleanly to DeclinedByUser.
        manager.declineDownload()
        assertTrue(manager.state.value is ModelDownloadState.DeclinedByUser)
    }

    @Test
    fun `sha256 verification pass activates model and reports progress`() = runTest {
        val payload = ByteArray(1024) { (it % 127).toByte() }
        val spec = specForBytes(payload, version = "1.0.0")
        val progressUpdates = mutableListOf<Long>()

        val manager = ModelArtifactManager(
            appPrivateModelsDir = tempDir.resolve("models"),
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    onProgress(512L, payload.size.toLong())
                    progressUpdates += 512L
                    Files.write(destinationFile, payload)
                    onProgress(payload.size.toLong(), payload.size.toLong())
                    progressUpdates += payload.size.toLong()
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            clockProvider = ClockProvider { 1_700_000_001_000L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = manager.confirmAndDownload(spec = spec, userConfirmed = true)
        assertTrue(result is ModelDownloadState.Ready)
        val ready = result as ModelDownloadState.Ready
        assertEquals("1.0.0", ready.installed.version)
        assertEquals(spec.expectedSha256, ready.installed.sha256)
        assertEquals(listOf(512L, 1024L), progressUpdates)

        val activePath = manager.activeModelPath()
        assertNotNull(activePath)
        assertTrue(Files.isRegularFile(activePath!!))
        assertTrue(Files.readAllBytes(activePath).contentEquals(payload))
    }

    @Test
    fun `sha256 verification fail rejects corrupt artifact and never activates`() = runTest {
        val expectedPayload = "valid-model-bytes-v1".toByteArray()
        val corruptPayload = "corrupt-model-bytes!".toByteArray() // same length, wrong hash
        assertEquals(expectedPayload.size, corruptPayload.size)
        val spec = specForBytes(expectedPayload, version = "1.0.0")
        val modelsDir = tempDir.resolve("models")

        val manager = ModelArtifactManager(
            appPrivateModelsDir = modelsDir,
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    Files.write(destinationFile, corruptPayload)
                    onProgress(corruptPayload.size.toLong(), corruptPayload.size.toLong())
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            clockProvider = ClockProvider { 1_700_000_002_000L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = manager.confirmAndDownload(spec = spec, userConfirmed = true)
        assertTrue(result is ModelDownloadState.Failed)
        val failed = result as ModelDownloadState.Failed
        assertTrue(failed.reason.contains("SHA-256", ignoreCase = true))
        assertNull(manager.activeModelPath())
        assertNull(manager.activeRecord())
        // Staging directory must have no leftover partial file.
        assertEquals(0L, Files.list(modelsDir.resolve("staging")).use { it.count() })
    }

    @Test
    fun `atomic update swaps on valid v2 and rolls back cleanly keeping v1 intact on corrupt v2`() = runTest {
        val v1Bytes = "verified-gemma-v1-artifact".toByteArray()
        val v2Bytes = "verified-gemma-v2-artifact-updated".toByteArray()
        val corruptV2Bytes = ByteArray(v2Bytes.size) { 0x55 }

        val specV1 = specForBytes(v1Bytes, version = "1.0.0")
        val specV2 = specForBytes(v2Bytes, version = "2.0.0")
        var serveCorruptV2 = true

        val manager = ModelArtifactManager(
            appPrivateModelsDir = tempDir.resolve("models"),
            defaultSpec = specV1,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    val bytes = when (spec.version) {
                        "1.0.0" -> v1Bytes
                        "2.0.0" -> if (serveCorruptV2) corruptV2Bytes else v2Bytes
                        else -> error("Unexpected version ${spec.version}")
                    }
                    Files.write(destinationFile, bytes)
                    onProgress(bytes.size.toLong(), bytes.size.toLong())
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            clockProvider = ClockProvider { 1_700_000_003_000L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        // 1. Install v1
        assertTrue(manager.confirmAndDownload(specV1, userConfirmed = true) is ModelDownloadState.Ready)
        val v1Path = manager.activeModelPath()!!
        assertEquals("1.0.0", manager.activeRecord()?.version)

        // 2. Attempt corrupt v2 update -> fails verification, v1 stays active and readable
        val failedUpdate = manager.confirmAndDownload(specV2, userConfirmed = true)
        assertTrue(failedUpdate is ModelDownloadState.Failed)
        assertEquals("1.0.0", (failedUpdate as ModelDownloadState.Failed).previousActive?.version)
        assertEquals("1.0.0", manager.activeRecord()?.version)
        assertEquals(v1Path, manager.activeModelPath())
        assertTrue(Files.readAllBytes(manager.activeModelPath()!!).contentEquals(v1Bytes))

        // 3. Retry with valid v2 -> atomically swaps to v2 and cleans up v1
        serveCorruptV2 = false
        val succeededUpdate = manager.retryDownload(userConfirmed = true)
        assertTrue(succeededUpdate is ModelDownloadState.Ready)
        assertEquals("2.0.0", manager.activeRecord()?.version)
        val v2Path = manager.activeModelPath()!!
        assertTrue(Files.readAllBytes(v2Path).contentEquals(v2Bytes))
        assertFalse(Files.exists(v1Path))
    }

    @Test
    fun `wifi-only toggle blocks cellular downloads until wifi or toggle disabled and handles offline`() = runTest {
        val payload = "gemma-wifi-test".toByteArray()
        val spec = specForBytes(payload)
        var network = NetworkState.CELLULAR_METERED
        val downloadAttempts = AtomicInteger(0)

        val manager = ModelArtifactManager(
            appPrivateModelsDir = tempDir.resolve("models"),
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    downloadAttempts.incrementAndGet()
                    Files.write(destinationFile, payload)
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { network },
            clockProvider = ClockProvider { 1_700_000_004_000L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            initialWifiOnly = true,
        )

        // Cellular with wifiOnly=true -> WaitingForWifi, zero network download attempts
        val waiting = manager.confirmAndDownload(spec, userConfirmed = true)
        assertTrue(waiting is ModelDownloadState.WaitingForWifi)
        assertEquals(0, downloadAttempts.get())

        // Offline -> retryable Failed
        network = NetworkState.OFFLINE
        val offline = manager.confirmAndDownload(spec, userConfirmed = true)
        assertTrue(offline is ModelDownloadState.Failed)
        assertTrue((offline as ModelDownloadState.Failed).retryable)
        assertEquals(0, downloadAttempts.get())

        // Cellular with wifiOnly=false -> download succeeds
        network = NetworkState.CELLULAR_METERED
        manager.setWifiOnly(false)
        val ready = manager.retryDownload(userConfirmed = true)
        assertTrue(ready is ModelDownloadState.Ready)
        assertEquals(1, downloadAttempts.get())
    }

    @Test
    fun `cancel in-flight download cleans staging, preserves active model, and retry succeeds`() = runTest {
        val payload = "cancellable-model-payload".toByteArray()
        val spec = specForBytes(payload)
        val started = CompletableDeferred<Unit>()
        val attempt = AtomicInteger(0)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val modelsDir = tempDir.resolve("models")

        val manager = ModelArtifactManager(
            appPrivateModelsDir = modelsDir,
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    val callNumber = attempt.incrementAndGet()
                    Files.write(destinationFile, "partial".toByteArray())
                    onProgress(7L, payload.size.toLong())
                    if (callNumber == 1) {
                        started.complete(Unit)
                        delay(10_000L)
                    }
                    Files.write(destinationFile, payload)
                    onProgress(payload.size.toLong(), payload.size.toLong())
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            clockProvider = ClockProvider { 1_700_000_005_000L },
            ioDispatcher = dispatcher,
        )

        val job = manager.startDownload(scope = this, spec = spec, userConfirmed = true)
        started.await()
        manager.cancelDownload()
        job.join()

        assertTrue(manager.state.value is ModelDownloadState.Cancelled)
        assertNull(manager.activeModelPath())
        assertEquals(0L, Files.list(modelsDir.resolve("staging")).use { it.count() })

        // Retry succeeds cleanly
        val retried = manager.retryDownload(userConfirmed = true)
        assertTrue(retried is ModelDownloadState.Ready)
        assertNotNull(manager.activeModelPath())
    }

    @Test
    fun `sideload verifies sha256 and deleteDownloadedModel isolates ledger data`() = runTest {
        val payload = "sideloaded-gemma-3-1b-int4".toByteArray()
        val spec = specForBytes(payload)
        val sideloadSource = tempDir.resolve("external/gemma-3-1b-it-int4.litertlm")
        Files.createDirectories(sideloadSource.parent)
        Files.write(sideloadSource, payload)

        // Simulate an unrelated local ledger file in a sibling directory.
        val ledgerFile = tempDir.resolve("ledger/transactions.db")
        Files.createDirectories(ledgerFile.parent)
        Files.writeString(ledgerFile, "encrypted-ledger-snapshot")

        val modelsDir = tempDir.resolve("models")
        val manager = ModelArtifactManager(
            appPrivateModelsDir = modelsDir,
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) = error("Network downloader should not be called during sideload")
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.OFFLINE },
            clockProvider = ClockProvider { 1_700_000_006_000L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        // Sideload works even while offline
        val sideloaded = manager.sideloadModel(sideloadSource, spec, userConfirmed = true)
        assertTrue(sideloaded is ModelDownloadState.Ready)
        val activeModel = manager.activeModelPath()!!
        assertTrue(Files.isRegularFile(activeModel))

        // Write a runtime cache artifact to verify deletion cleans cache too
        val cacheFile = manager.runtimeCacheDir.resolve("kv-cache.bin")
        Files.writeString(cacheFile, "cache-data")

        var unloadedHookCalled = false
        manager.deleteDownloadedModel(onBeforeDelete = { unloadedHookCalled = true })

        assertTrue(unloadedHookCalled)
        assertTrue(manager.state.value is ModelDownloadState.NotInstalled)
        assertNull(manager.activeModelPath())
        assertFalse(Files.exists(activeModel))
        assertFalse(Files.exists(cacheFile))

        // Ledger data and user's original sideload file are completely untouched.
        assertTrue(Files.isRegularFile(ledgerFile))
        assertEquals("encrypted-ledger-snapshot", Files.readString(ledgerFile))
        assertTrue(Files.isRegularFile(sideloadSource))
    }

    @Test
    fun `artifact spec rejects non-litertlm files and invalid sha256`() {
        assertThrows<IllegalArgumentException> {
            ModelArtifactSpec(
                fileName = "model.bin",
                version = "1.0.0",
                exactSizeBytes = 100L,
                expectedSha256 = "a".repeat(64),
            )
        }
        assertThrows<IllegalArgumentException> {
            ModelArtifactSpec(
                fileName = "gemma.litertlm",
                version = "1.0.0",
                exactSizeBytes = 100L,
                expectedSha256 = "not-a-sha256",
            )
        }
    }
}
