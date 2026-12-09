package com.moneflect.settings.backup

import android.content.Intent
import com.moneflect.backup.crypto.CryptoUtils
import com.moneflect.ota.ApkInstallLaunchResult
import com.moneflect.ota.OtaDownloader
import com.moneflect.ota.OtaManifestSource
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeManager
import com.moneflect.ota.OtaUpgradeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class OtaUpdateViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun checkForUpdatesEmitsUpToDateWhenVersionMatchesCurrent() = runTest(testDispatcher) {
        val payload = "apk-v10".toByteArray()
        val manifest = validManifest(versionCode = 10, payload = payload)
        val manager = createManager(
            manifest = manifest,
            payload = payload,
            currentVersionCode = 10,
        )
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = { ApkInstallLaunchResult.Launched },
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()

        assertEquals(OtaUpgradeState.UpToDate, vm.uiState.value.upgradeState)
        assertNull(vm.uiState.value.availableManifest)
    }

    @Test
    fun checkForUpdatesEmitsUpdateAvailableWithReleaseNotes() = runTest(testDispatcher) {
        val payload = "apk-v11".toByteArray()
        val manifest = validManifest(
            versionCode = 11,
            versionName = "1.1.0",
            payload = payload,
            releaseNotes = "Added encrypted cloud restore improvements.",
        )
        val manager = createManager(
            manifest = manifest,
            payload = payload,
            currentVersionCode = 10,
        )
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = { ApkInstallLaunchResult.Launched },
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.upgradeState is OtaUpgradeState.UpdateAvailable)
        assertEquals("1.1.0", state.availableManifest?.versionName)
        assertEquals("Added encrypted cloud restore improvements.", state.availableManifest?.releaseNotes)
    }

    @Test
    fun downloadAndVerifyTransitionsToReadyToInstallAndSetsVerificationText() = runTest(testDispatcher) {
        val payload = "verified-apk-binary-payload".toByteArray()
        val manifest = validManifest(versionCode = 12, payload = payload)
        val manager = createManager(
            manifest = manifest,
            payload = payload,
            currentVersionCode = 10,
        )
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = { ApkInstallLaunchResult.Launched },
            signatureVerificationEnabled = false,
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()
        vm.downloadAndVerifyUpdate()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.upgradeState is OtaUpgradeState.ReadyToInstall)
        assertTrue(state.verificationStatusText!!.contains("SHA-256", ignoreCase = true))
        val ready = state.upgradeState as OtaUpgradeState.ReadyToInstall
        assertTrue(ready.apkFile.exists())
    }

    @Test
    fun downloadTamperedApkTransitionsToErrorAndCleansTempFiles() = runTest(testDispatcher) {
        val expectedPayload = "clean-apk-binary".toByteArray()
        val tamperedPayload = "tampered-apk-bin".toByteArray()
        val manifest = validManifest(versionCode = 12, payload = expectedPayload)
        val otaCache = tempFolder.newFolder("ota-tampered")
        val manager = createManager(
            manifest = manifest,
            payload = tamperedPayload,
            currentVersionCode = 10,
            otaCacheDir = otaCache,
        )
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = { ApkInstallLaunchResult.Launched },
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()
        vm.downloadAndVerifyUpdate()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.upgradeState is OtaUpgradeState.Error)
        assertTrue(otaCache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun installVerifiedUpdateLaunchesInstallerAndSetsStatus() = runTest(testDispatcher) {
        val payload = "verified-apk-install".toByteArray()
        val manifest = validManifest(versionCode = 12, payload = payload)
        val manager = createManager(manifest = manifest, payload = payload, currentVersionCode = 10)
        var launchedFile: File? = null
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = { file ->
                launchedFile = file
                ApkInstallLaunchResult.Launched
            },
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()
        vm.downloadAndVerifyUpdate()
        advanceUntilIdle()
        vm.installVerifiedUpdate()

        assertNotNull(launchedFile)
        assertFalse(vm.uiState.value.isUnknownSourcesPermissionRequired)
        assertNotNull(vm.uiState.value.installStatusMessage)
        assertNull(vm.uiState.value.installErrorMessage)
    }

    @Test
    fun installVerifiedUpdatePromptsForUnknownSourcesPermissionWhenMissing() = runTest(testDispatcher) {
        val payload = "verified-apk-perm".toByteArray()
        val manifest = validManifest(versionCode = 12, payload = payload)
        val manager = createManager(manifest = manifest, payload = payload, currentVersionCode = 10)
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = {
                ApkInstallLaunchResult.UnknownSourcesPermissionRequired(Intent())
            },
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()
        vm.downloadAndVerifyUpdate()
        advanceUntilIdle()
        vm.installVerifiedUpdate()

        assertTrue(vm.uiState.value.isUnknownSourcesPermissionRequired)
        assertNotNull(vm.uiState.value.unknownSourcesSettingsIntent)

        vm.dismissUnknownSourcesPrompt()
        assertFalse(vm.uiState.value.isUnknownSourcesPermissionRequired)
        assertNull(vm.uiState.value.unknownSourcesSettingsIntent)
    }

    @Test
    fun installVerifiedUpdateSurfacesFailureMessage() = runTest(testDispatcher) {
        val payload = "verified-apk-fail".toByteArray()
        val manifest = validManifest(versionCode = 12, payload = payload)
        val manager = createManager(manifest = manifest, payload = payload, currentVersionCode = 10)
        val vm = OtaUpdateViewModel(
            upgradeManager = manager,
            installApk = { ApkInstallLaunchResult.Failed("No package installer available.") },
            ioDispatcher = testDispatcher,
        )

        vm.checkForUpdates()
        advanceUntilIdle()
        vm.downloadAndVerifyUpdate()
        advanceUntilIdle()
        vm.installVerifiedUpdate()

        assertEquals("No package installer available.", vm.uiState.value.installErrorMessage)
        assertFalse(vm.uiState.value.isUnknownSourcesPermissionRequired)
    }

    private fun validManifest(
        versionCode: Int,
        versionName: String = "1.$versionCode.0",
        payload: ByteArray,
        releaseNotes: String = "Release notes",
    ) = OtaReleaseManifest(
        versionCode = versionCode,
        versionName = versionName,
        downloadUrl = "https://updates.moneflect.local/releases/moneflect-$versionName.apk",
        sha256Checksum = CryptoUtils.sha256Hex(payload),
        sizeBytes = payload.size.toLong(),
        minAndroidSdk = 26,
        releaseNotes = releaseNotes,
        publishedAtEpochMs = 1_700_000_000_000L,
    )

    private fun createManager(
        manifest: OtaReleaseManifest,
        payload: ByteArray,
        currentVersionCode: Int,
        otaCacheDir: File = tempFolder.newFolder("ota-cache-${System.nanoTime()}"),
    ): OtaUpgradeManager {
        val source = object : OtaManifestSource {
            override suspend fun fetchLatestManifest(): OtaReleaseManifest = manifest
        }
        val downloader = object : OtaDownloader {
            override suspend fun download(
                url: String,
                destinationFile: File,
                expectedMaxBytes: Long,
                onProgress: (Long, Long) -> Unit,
            ): Long {
                destinationFile.parentFile?.mkdirs()
                destinationFile.writeBytes(payload)
                onProgress(payload.size.toLong(), payload.size.toLong())
                return payload.size.toLong()
            }
        }
        return OtaUpgradeManager(
            manifestSource = source,
            downloader = downloader,
            otaCacheDir = otaCacheDir,
            currentVersionCode = currentVersionCode,
            currentSdkInt = 34,
            ioDispatcher = testDispatcher,
        )
    }
}
