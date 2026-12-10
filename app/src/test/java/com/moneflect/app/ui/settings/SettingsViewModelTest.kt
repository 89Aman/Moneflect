package com.moneflect.app.ui.settings

import com.moneflect.app.data.FakeAccountDao
import com.moneflect.app.data.FakeAuditEventDao
import com.moneflect.app.data.FakeBudgetDao
import com.moneflect.app.data.FakeCategoryDao
import com.moneflect.app.data.FakeCibilSnapshotDao
import com.moneflect.app.data.FakeCreditCardDao
import com.moneflect.app.data.FakeFixedDepositDao
import com.moneflect.app.data.FakeMerchantRuleDao
import com.moneflect.app.data.FakeTransactionDao
import com.moneflect.app.data.local.dao.AppSettingDao
import com.moneflect.app.data.local.dao.BackupManifestDao
import com.moneflect.app.data.local.entity.AppSettingEntity
import com.moneflect.app.data.local.entity.AppSettingKeys
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.BackupManifestEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.LocalExportRepository
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.app.integration.part2.Part2Coordinator
import com.moneflect.app.integration.part3.Part3Coordinator
import com.moneflect.app.security.BiometricLockManager
import com.moneflect.app.ui.screens.settings.ExportFormat
import com.moneflect.app.ui.screens.settings.SettingsUiState
import com.moneflect.app.ui.screens.settings.SettingsViewModel
import com.moneflect.backup.cloud.BackupManifest
import com.moneflect.backup.cloud.BackupManifestStore
import com.moneflect.backup.cloud.CloudAuthProvider
import com.moneflect.backup.cloud.CloudBlobStorage
import com.moneflect.backup.cloud.CloudUser
import com.moneflect.backup.cloud.NoOpCrashReporter
import com.moneflect.backup.cloud.RemoteBlobMetadata
import com.moneflect.backup.crypto.BackupIntegrityChecker
import com.moneflect.backup.crypto.DatabaseSnapshotInfo
import com.moneflect.backup.crypto.DatabaseSnapshotProvider
import com.moneflect.backup.crypto.DeviceKeyStore
import com.moneflect.backup.crypto.IntegrityCheckResult
import com.moneflect.backup.crypto.WrappedKey
import com.moneflect.ota.ApkInstallLaunchResult
import com.moneflect.ota.OtaManifestSource
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeManager
import com.moneflect.ota.OtaUpgradeState
import com.moneflect.part2.connectors.saf.SafDocumentOpener
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.localai.download.ArtifactDownloader
import com.moneflect.part2.localai.download.NetworkPolicyChecker
import com.moneflect.part2.localai.download.NetworkState
import com.moneflect.part2.localai.model.ModelArtifactSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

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
    fun appIconGalleryContainsAllTwelveExpectedIconsAndNormalizesKeys() {
        val expectedKeys = listOf(
            "growth",
            "wallet",
            "analytics",
            "layers",
            "connections",
            "security",
            "fourfold",
            "compass",
            "continuity",
            "progress",
            "stack",
            "home_finance",
        )
        assertEquals(12, SettingsUiState.AppIconGallery.size)
        assertEquals(expectedKeys, SettingsUiState.AppIconGallery.map { it.key })
        assertEquals("growth", SettingsUiState.normalizeIconKey(null))
        assertEquals("growth", SettingsUiState.normalizeIconKey("default"))
        assertEquals("home_finance", SettingsUiState.normalizeIconKey("Home-Finance"))
        assertEquals("growth", SettingsUiState.normalizeIconKey("unknown_key"))
    }

    @Test
    fun securityTogglesPersistToRepositorySyncLockManagerAndWriteAuditEvents() = runTest(testDispatcher) {
        val appSettingDao = ReactiveFakeAppSettingDao()
        val auditDao = FakeAuditEventDao()
        val settingsRepo = SettingsRepository(appSettingDao, auditDao, clockMs = { 1_700_000_000_000L })
        val exportRepo = createExportRepository(auditDao = auditDao)
        val lockManager = BiometricLockManager(clockMs = { 1_700_000_000_000L })

        val viewModel = SettingsViewModel(
            settingsRepository = settingsRepo,
            localExportRepository = exportRepo,
            biometricLockManager = lockManager,
            ioDispatcher = testDispatcher,
            clockMs = { 1_700_000_000_000L },
        )

        val collectorJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.biometricLockEnabled)
        assertEquals(BiometricLockManager.DEFAULT_INACTIVITY_TIMEOUT_MS, viewModel.uiState.value.inactivityTimeoutMs)
        assertTrue(viewModel.uiState.value.privacyScreenEnabled)
        assertTrue(viewModel.uiState.value.isDatabaseEncrypted)

        viewModel.setBiometricLockEnabled(true)
        viewModel.setInactivityTimeoutMs(300_000L)
        viewModel.setPrivacyScreenEnabled(false)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.biometricLockEnabled)
        assertEquals(300_000L, state.inactivityTimeoutMs)
        assertFalse(state.privacyScreenEnabled)

        assertTrue(lockManager.state.value.isLockEnabled)
        assertEquals(300_000L, lockManager.state.value.inactivityTimeoutMs)
        assertFalse(lockManager.state.value.privacyScreenEnabled)

        assertEquals("true", appSettingDao.getValue(AppSettingKeys.BIOMETRIC_LOCK_ENABLED))
        assertEquals("300000", appSettingDao.getValue(AppSettingKeys.INACTIVITY_TIMEOUT_MS))
        assertEquals("false", appSettingDao.getValue(AppSettingKeys.PRIVACY_SCREEN_ENABLED))
        assertEquals(3, auditDao.events.count { it.entityType == AuditEntityTypes.SETTINGS })

        collectorJob.cancel()
    }

    @Test
    fun exportJsonAndCsvUpdateConfirmationStateAndRecordExportAudit() = runTest(testDispatcher) {
        val appSettingDao = ReactiveFakeAppSettingDao()
        val auditDao = FakeAuditEventDao()
        val txDao = FakeTransactionDao()
        txDao.upsert(
            TransactionEntity(
                id = "tx-101",
                amountMinor = 125_000L,
                direction = TransactionDirections.DEBIT,
                transactionType = TransactionTypes.EXPENSE,
                merchantOrDescription = "Fresh Mart",
                categoryId = DefaultCategories.GROCERIES,
                accountId = "acct-1",
                transactionDate = 1_700_000_000_000L,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_000_000L,
            )
        )

        val settingsRepo = SettingsRepository(appSettingDao, auditDao, clockMs = { 1_700_000_000_000L })
        val exportRepo = createExportRepository(txDao = txDao, auditDao = auditDao)
        val viewModel = SettingsViewModel(
            settingsRepository = settingsRepo,
            localExportRepository = exportRepo,
            ioDispatcher = testDispatcher,
            clockMs = { 1_700_000_123_000L },
        )

        val collectorJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        advanceUntilIdle()

        viewModel.exportJson()
        advanceUntilIdle()

        val jsonExport = viewModel.uiState.value.lastExport
        assertNotNull(jsonExport)
        assertEquals(ExportFormat.JSON, jsonExport!!.format)
        assertTrue(jsonExport.content.contains("\"Fresh Mart\""))
        assertTrue(jsonExport.byteCount > 0)
        assertNull(viewModel.uiState.value.exportError)

        viewModel.exportTransactionsCsv()
        advanceUntilIdle()

        val csvExport = viewModel.uiState.value.lastExport
        assertNotNull(csvExport)
        assertEquals(ExportFormat.CSV, csvExport!!.format)
        assertTrue(csvExport.content.contains("Fresh Mart"))
        assertTrue(csvExport.recordHint.contains("1 transaction"))
        assertEquals(2, auditDao.events.count { it.action == AuditActions.EXPORT })

        viewModel.clearExportStatus()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.lastExport)

        collectorJob.cancel()
    }

    @Test
    fun part2AndPart3CoordinatorsPropagateSourcesAiAndOtaState() = runTest(testDispatcher) {
        val tempRoot = Files.createTempDirectory("settings-vm-test").toFile()
        try {
            val appSettingDao = ReactiveFakeAppSettingDao()
            val auditDao = FakeAuditEventDao()
            val settingsRepo = SettingsRepository(appSettingDao, auditDao, clockMs = { 1_700_000_000_000L })
            val exportRepo = createExportRepository(auditDao = auditDao)

            val part2 = Part2Coordinator(
                accountDao = FakeAccountDao(),
                creditCardDao = FakeCreditCardDao(),
                transactionDao = FakeTransactionDao(),
                merchantRuleDao = FakeMerchantRuleDao(),
                categoryDao = FakeCategoryDao(),
                auditEventDao = auditDao,
                cibilSnapshotDao = FakeCibilSnapshotDao(),
                settingsRepository = settingsRepo,
                modelsDir = File(tempRoot, "models").apply { mkdirs() }.toPath(),
                documentOpener = SafDocumentOpener { ByteArrayInputStream(ByteArray(0)) },
                networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
                artifactDownloader = object : ArtifactDownloader {
                    override suspend fun download(
                        spec: ModelArtifactSpec,
                        destinationFile: Path,
                        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
                    ) {
                        throw UnsupportedOperationException()
                    }
                },
                clockMs = { 1_700_000_000_000L },
            )

            val dbFile = File(tempRoot, "moneflect_encrypted.db").apply { writeText("db") }
            val otaManager = OtaUpgradeManager(
                manifestSource = object : OtaManifestSource {
                    override suspend fun fetchLatestManifest(): OtaReleaseManifest = OtaReleaseManifest(
                        versionCode = 2,
                        versionName = "0.2.0",
                        downloadUrl = "https://updates.moneflect.app/moneflect-0.2.0.apk",
                        sha256Checksum = "a".repeat(64),
                        sizeBytes = 1024L,
                        minAndroidSdk = 26,
                        releaseNotes = "Security and bug fixes",
                        publishedAtEpochMs = 1_700_000_000_000L,
                    )
                },
                otaCacheDir = File(tempRoot, "ota").apply { mkdirs() },
                currentVersionCode = 1,
                currentSdkInt = 34,
                ioDispatcher = testDispatcher,
            )
            val part3 = Part3Coordinator(
                backupManifestDao = SettingsTestBackupManifestDao(),
                authProvider = SettingsTestAuthProvider(),
                blobStorage = SettingsTestBlobStorage(),
                manifestStore = SettingsTestManifestStore(),
                deviceKeyStore = SettingsTestDeviceKeyStore(),
                snapshotProvider = SettingsTestSnapshotProvider(dbFile),
                integrityChecker = SettingsTestSnapshotProvider(dbFile),
                workingDir = File(tempRoot, "working").apply { mkdirs() },
                otaUpgradeManager = otaManager,
                installApk = { ApkInstallLaunchResult.Launched },
                crashReporter = NoOpCrashReporter,
                ioDispatcher = testDispatcher,
            )

            val viewModel = SettingsViewModel(
                settingsRepository = settingsRepo,
                localExportRepository = exportRepo,
                ioDispatcher = testDispatcher,
                part2Coordinator = part2,
                part3Coordinator = part3,
            )

            val collectorJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }
            advanceUntilIdle()

            viewModel.toggleDataSource(SourceType.GMAIL, enabled = true)
            viewModel.setAiEnabled(true)
            viewModel.setAiWifiOnly(false)
            viewModel.checkForOtaUpdate()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.dataSources.any { it.sourceType == SourceType.GMAIL && it.isEnabled })
            assertTrue(state.aiEnabled)
            assertFalse(state.aiWifiOnly)
            assertTrue(state.cloudBackupStatus.isSignedIn)
            assertTrue(state.cloudBackupStatus.otaState is OtaUpgradeState.UpdateAvailable)

            collectorJob.cancel()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun createExportRepository(
        txDao: FakeTransactionDao = FakeTransactionDao(),
        auditDao: FakeAuditEventDao = FakeAuditEventDao(),
    ): LocalExportRepository = LocalExportRepository(
        accountDao = FakeAccountDao(),
        transactionDao = txDao,
        categoryDao = FakeCategoryDao(),
        creditCardDao = FakeCreditCardDao(),
        fixedDepositDao = FakeFixedDepositDao(),
        cibilSnapshotDao = FakeCibilSnapshotDao(),
        budgetDao = FakeBudgetDao(),
        auditEventDao = auditDao,
        clockMs = { 1_700_000_000_000L },
    )
}

private class ReactiveFakeAppSettingDao : AppSettingDao {
    private val store = MutableStateFlow<Map<String, AppSettingEntity>>(emptyMap())

    override suspend fun upsert(setting: AppSettingEntity) {
        store.value = store.value + (setting.key to setting)
    }

    override fun observeAll(): Flow<List<AppSettingEntity>> =
        store.map { it.values.toList() }

    override fun observeValue(key: String): Flow<String?> =
        store.map { it[key]?.value }

    override suspend fun getValue(key: String): String? =
        store.value[key]?.value

    override suspend fun delete(key: String) {
        store.value = store.value - key
    }
}

private class SettingsTestBackupManifestDao : BackupManifestDao {
    private val items = MutableStateFlow<List<BackupManifestEntity>>(emptyList())
    override suspend fun upsert(manifest: BackupManifestEntity) { items.value = items.value + manifest }
    override fun observeAll(): Flow<List<BackupManifestEntity>> = items
    override suspend fun getLatestVerified(): BackupManifestEntity? = null
    override suspend fun updateVerificationState(id: String, state: String, verifiedAt: Long) {}
}

private class SettingsTestAuthProvider : CloudAuthProvider {
    private var user: CloudUser? = CloudUser(uid = "uid_settings_test", email = "settings@example.com")
    override fun currentUser(): CloudUser? = user
    override suspend fun disconnectAndRevoke(): Result<Unit> {
        user = null
        return Result.success(Unit)
    }
}

private class SettingsTestBlobStorage : CloudBlobStorage {
    override suspend fun uploadEncryptedBlob(userId: String, backupId: String, localFile: File): RemoteBlobMetadata =
        RemoteBlobMetadata(CloudBlobStorage.objectPathFor(userId, backupId), localFile.length())
    override suspend fun verifyRemoteBlob(objectPath: String, expectedSizeBytes: Long): RemoteBlobMetadata? = null
    override suspend fun downloadEncryptedBlob(objectPath: String, destinationFile: File): Long = 0L
    override suspend fun deleteBlob(objectPath: String) {}
    override suspend fun listUserBackupPaths(userId: String): List<String> = emptyList()
}

private class SettingsTestManifestStore : BackupManifestStore {
    override suspend fun saveManifest(userId: String, manifest: BackupManifest) {}
    override suspend fun listManifests(userId: String): List<BackupManifest> = emptyList()
    override suspend fun getManifest(userId: String, backupId: String): BackupManifest? = null
    override suspend fun deleteManifest(userId: String, backupId: String) {}
}

private class SettingsTestDeviceKeyStore : DeviceKeyStore {
    override fun wrapDek(dek: ByteArray): WrappedKey = WrappedKey("Y3Q=", "aXY=")
    override fun unwrapDek(wrappedKey: WrappedKey): ByteArray = ByteArray(32)
    override fun deleteDeviceKey() {}
    override fun hasDeviceKey(): Boolean = true
}

private class SettingsTestSnapshotProvider(private val dbFile: File) : DatabaseSnapshotProvider, BackupIntegrityChecker {
    override suspend fun createConsistentSnapshot(destinationFile: File): DatabaseSnapshotInfo {
        destinationFile.parentFile?.mkdirs()
        Files.copy(dbFile.toPath(), destinationFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return DatabaseSnapshotInfo(destinationFile, 1, destinationFile.length())
    }
    override fun activeDatabaseFile(): File = dbFile
    override suspend fun closeForRestore() {}
    override suspend fun reopenAndMigrate(restoredSchemaVersion: Int) {}
    override suspend fun checkIntegrity(databaseFile: File): IntegrityCheckResult =
        IntegrityCheckResult(true, "ok")
    override suspend fun readSchemaVersion(databaseFile: File): Int = 1
}
