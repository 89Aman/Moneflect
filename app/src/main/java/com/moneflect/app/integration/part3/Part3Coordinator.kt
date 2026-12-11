package com.moneflect.app.integration.part3

import android.content.Context
import android.os.Build
import com.moneflect.app.BuildConfig
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.local.dao.BackupManifestDao
import com.moneflect.app.data.local.entity.BackupManifestEntity
import com.moneflect.app.data.local.entity.BackupVerificationStates
import com.moneflect.app.security.KeystoreKeyManager
import com.moneflect.backup.cloud.AndroidKeystoreDeviceKeyStore
import com.moneflect.backup.cloud.BackupManifest
import com.moneflect.backup.cloud.BackupManifestStore
import com.moneflect.backup.cloud.BackupScheduleConfig
import com.moneflect.backup.cloud.BackupVerificationState
import com.moneflect.backup.cloud.CloudAuthProvider
import com.moneflect.backup.cloud.CloudBackupOrchestrator
import com.moneflect.backup.cloud.CloudBackupResult
import com.moneflect.backup.cloud.CloudBlobStorage
import com.moneflect.backup.cloud.CloudDataDeletionManager
import com.moneflect.backup.cloud.CloudRestoreOrchestrator
import com.moneflect.backup.cloud.FirebaseBackupManifestStore
import com.moneflect.backup.cloud.FirebaseCloudAuthProvider
import com.moneflect.backup.cloud.FirebaseCloudBlobStorage
import com.moneflect.backup.cloud.FirebasePrivacySafeCrashReporter
import com.moneflect.backup.cloud.PrivacySafeCrashReporter
import com.moneflect.backup.crypto.AtomicRestoreEngine
import com.moneflect.backup.crypto.BackupIntegrityChecker
import com.moneflect.backup.crypto.BackupKeyManager
import com.moneflect.backup.crypto.DatabaseSnapshotProvider
import com.moneflect.backup.crypto.DekUnlockMethod
import com.moneflect.backup.crypto.DeviceKeyStore
import com.moneflect.backup.crypto.LocalBackupEngine
import com.moneflect.backup.crypto.RestoreResult
import com.moneflect.backup.crypto.WrappedKey
import com.moneflect.backup.crypto.wipe
import com.moneflect.ota.ApkInstallLaunchResult
import com.moneflect.ota.ApkInstaller
import com.moneflect.ota.Ed25519SignatureVerifier
import com.moneflect.ota.HttpsJsonManifestSource
import com.moneflect.ota.OtaManifestSource
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeManager
import com.moneflect.ota.OtaUpgradeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.util.Base64

data class Part3BackupStatus(
    val isSignedIn: Boolean = false,
    val userId: String? = null,
    val userEmail: String? = null,
    val isBusy: Boolean = false,
    val cloudBackups: List<BackupManifest> = emptyList(),
    val otaState: OtaUpgradeState = OtaUpgradeState.Idle,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Coordinates Part 3 encrypted Firebase backup/restore (`:core:backup-crypto`, `:feature:backup-cloud`),
 * Part 1 `backup_manifest` persistence, and self-hosted OTA update checks (`:feature:ota-update`).
 */
class Part3Coordinator(
    private val backupManifestDao: BackupManifestDao,
    private val authProvider: CloudAuthProvider,
    private val blobStorage: CloudBlobStorage,
    private val manifestStore: BackupManifestStore,
    private val deviceKeyStore: DeviceKeyStore,
    private val snapshotProvider: DatabaseSnapshotProvider,
    private val integrityChecker: BackupIntegrityChecker,
    private val workingDir: File,
    private val otaUpgradeManager: OtaUpgradeManager,
    private val installApk: (File) -> ApkInstallLaunchResult,
    private val launchSettingsIntent: (android.content.Intent) -> Unit = {},
    private val crashReporter: PrivacySafeCrashReporter = FirebasePrivacySafeCrashReporter(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val keyManager = BackupKeyManager(deviceKeyStore = deviceKeyStore)

    private val backupOrchestrator = CloudBackupOrchestrator(
        authProvider = authProvider,
        localBackupEngine = LocalBackupEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = keyManager,
        ),
        blobStorage = blobStorage,
        manifestStore = manifestStore,
        crashReporter = crashReporter,
    )

    private val restoreOrchestrator = CloudRestoreOrchestrator(
        authProvider = authProvider,
        blobStorage = blobStorage,
        manifestStore = manifestStore,
        restoreEngine = AtomicRestoreEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = keyManager,
        ),
        crashReporter = crashReporter,
    )

    private val deletionManager = CloudDataDeletionManager(
        authProvider = authProvider,
        blobStorage = blobStorage,
        manifestStore = manifestStore,
        deviceKeyStore = deviceKeyStore,
        localBackupDirProvider = { workingDir },
        onClearLocalData = { backupManifestDao.deleteAll() },
        crashReporter = crashReporter,
    )

    private val _status = MutableStateFlow(
        Part3BackupStatus(
            isSignedIn = authProvider.currentUser() != null,
            userId = authProvider.currentUser()?.uid,
            userEmail = authProvider.currentUser()?.email,
            otaState = otaUpgradeManager.state.value,
        ),
    )
    val status: StateFlow<Part3BackupStatus> = _status.asStateFlow()

    suspend fun refreshStatus() {
        val user = authProvider.currentUser()
        if (user == null) {
            _status.update {
                it.copy(
                    isSignedIn = false,
                    userId = null,
                    userEmail = null,
                    cloudBackups = emptyList(),
                )
            }
            return
        }
        val manifests = withContext(ioDispatcher) {
            runCatching { restoreOrchestrator.listAvailableBackups() }.getOrElse { emptyList() }
        }
        _status.update {
            it.copy(
                isSignedIn = true,
                userId = user.uid,
                userEmail = user.email,
                cloudBackups = manifests,
            )
        }
    }

    suspend fun signInWithGoogleIdToken(idToken: String): Result<Unit> {
        _status.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
        val res = authProvider.signInWithGoogleIdToken(idToken)
        return if (res.isSuccess) {
            refreshStatus()
            _status.update {
                it.copy(
                    isBusy = false,
                    statusMessage = "Signed in to cloud backup.",
                )
            }
            Result.success(Unit)
        } else {
            val error = res.exceptionOrNull()
                ?: IllegalStateException("Google sign-in failed.")
            crashReporter.recordNonFatal(error, "Google sign-in failed")
            _status.update {
                it.copy(
                    isBusy = false,
                    errorMessage = error.message ?: "Google sign-in failed.",
                )
            }
            Result.failure(error)
        }
    }

    suspend fun runEncryptedBackup(
        recoverySecret: CharArray,
        retentionCount: Int = BackupScheduleConfig.DEFAULT_RETENTION_COUNT,
    ): Result<CloudBackupResult> {
        _status.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
        return try {
            val result = withContext(ioDispatcher) {
                backupOrchestrator.runBackup(
                    workingDir = workingDir,
                    recoverySecret = recoverySecret,
                    retentionCount = retentionCount,
                )
            }
            val manifest = result.manifest
            backupManifestDao.upsert(
                BackupManifestEntity(
                    id = manifest.backupId,
                    createdAt = manifest.createdAtEpochMs,
                    schemaVersion = manifest.schemaVersion,
                    backupFormatVersion = 1,
                    sizeBytes = manifest.sizeBytes,
                    checksumSha256 = manifest.sha256Checksum,
                    encryptionVersion = "AES-256-GCM-V${manifest.encryptionVersion}",
                    storagePath = manifest.objectPath,
                    verificationState = BackupVerificationStates.VERIFIED,
                    verifiedAt = manifest.createdAtEpochMs,
                ),
            )
            val updatedList = withContext(ioDispatcher) {
                runCatching { restoreOrchestrator.listAvailableBackups() }
                    .getOrElse { listOf(manifest) }
            }
            _status.update {
                it.copy(
                    isBusy = false,
                    cloudBackups = updatedList,
                    statusMessage = "Encrypted backup ${manifest.backupId.take(8)} uploaded and verified.",
                )
            }
            Result.success(result)
        } catch (t: Throwable) {
            crashReporter.recordNonFatal(t, "Cloud backup failed")
            _status.update {
                it.copy(
                    isBusy = false,
                    errorMessage = t.message ?: "Encrypted backup failed.",
                )
            }
            Result.failure(t)
        } finally {
            recoverySecret.fill('\u0000')
        }
    }

    suspend fun runScheduledDeviceBackup(
        retentionCount: Int = BackupScheduleConfig.DEFAULT_RETENTION_COUNT,
    ): Result<CloudBackupResult> {
        if (authProvider.currentUser() == null) {
            return Result.failure(IllegalStateException("Not signed in to cloud backup"))
        }
        val rawSecret = withContext(ioDispatcher) {
            loadOrCreateScheduledBackupSecret()
        }
        val secretChars = try {
            Base64.getEncoder().encodeToString(rawSecret).toCharArray()
        } finally {
            rawSecret.wipe()
        }
        return try {
            runEncryptedBackup(secretChars, retentionCount)
        } finally {
            secretChars.fill('\u0000')
        }
    }

    private fun loadOrCreateScheduledBackupSecret(): ByteArray {
        val keyFile = File(workingDir, "scheduled_backup_key.json")
        if (keyFile.exists()) {
            val wrapped = Json.decodeFromString(WrappedKey.serializer(), keyFile.readText())
            return deviceKeyStore.unwrapDek(wrapped)
        }
        val secret = ByteArray(BackupKeyManager.DEK_BYTES)
        SecureRandom().nextBytes(secret)
        val wrapped = deviceKeyStore.wrapDek(secret)
        workingDir.mkdirs()
        keyFile.writeText(Json.encodeToString(WrappedKey.serializer(), wrapped))
        return secret
    }

    suspend fun restoreLatestBackup(
        recoverySecret: CharArray? = null,
        backupId: String? = null,
    ): Result<RestoreResult> {
        _status.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
        val unlockMethod = if (recoverySecret != null) {
            DekUnlockMethod.DeviceKeyWithRecoveryFallback(recoverySecret)
        } else {
            DekUnlockMethod.DeviceKey
        }
        return try {
            val result = withContext(ioDispatcher) {
                val available = restoreOrchestrator.listAvailableBackups()
                val target = if (backupId != null) {
                    available.firstOrNull { it.backupId == backupId }
                        ?: throw IllegalStateException("Backup $backupId not found.")
                } else {
                    available.firstOrNull { it.verificationState == BackupVerificationState.VERIFIED }
                        ?: throw IllegalStateException("No verified cloud backups available.")
                }
                restoreOrchestrator.restoreBackup(
                    manifest = target,
                    unlockMethod = unlockMethod,
                    workingDir = workingDir,
                    maxSupportedSchemaVersion = MoneflectDatabase.SCHEMA_VERSION,
                )
            }
            _status.update {
                it.copy(
                    isBusy = false,
                    statusMessage = "Database restored from backup ${result.backupId.take(8)}.",
                )
            }
            Result.success(result)
        } catch (t: Throwable) {
            crashReporter.recordNonFatal(t, "Cloud restore failed")
            _status.update {
                it.copy(
                    isBusy = false,
                    errorMessage = t.message ?: "Cloud restore failed.",
                )
            }
            Result.failure(t)
        } finally {
            when (unlockMethod) {
                is DekUnlockMethod.DeviceKeyWithRecoveryFallback -> unlockMethod.wipe()
                is DekUnlockMethod.RecoverySecret -> unlockMethod.wipe()
                DekUnlockMethod.DeviceKey -> Unit
            }
        }
    }

    suspend fun checkForOtaUpdate(): OtaUpgradeState {
        _status.update { it.copy(otaState = OtaUpgradeState.Checking, errorMessage = null) }
        val next = otaUpgradeManager.checkForUpdate()
        _status.update { it.copy(otaState = next) }
        return next
    }

    suspend fun downloadAndVerifyOta(manifest: OtaReleaseManifest): OtaUpgradeState {
        _status.update {
            it.copy(
                otaState = OtaUpgradeState.Downloading(0L, manifest.sizeBytes),
                errorMessage = null,
            )
        }
        return coroutineScope {
            val progressJob = launch(Dispatchers.Unconfined) {
                otaUpgradeManager.state.collect { otaState ->
                    if (otaState is OtaUpgradeState.Downloading || otaState is OtaUpgradeState.Verifying) {
                        _status.update { it.copy(otaState = otaState) }
                    }
                }
            }
            try {
                val next = otaUpgradeManager.downloadAndVerify(manifest)
                _status.update { it.copy(otaState = next) }
                next
            } finally {
                progressJob.cancel()
            }
        }
    }

    fun launchOtaInstall(apkFile: File): ApkInstallLaunchResult {
        val result = installApk(apkFile)
        when (result) {
            ApkInstallLaunchResult.Launched -> {
                _status.update { it.copy(statusMessage = "Opening system installer...", errorMessage = null) }
            }
            is ApkInstallLaunchResult.UnknownSourcesPermissionRequired -> {
                launchSettingsIntent(result.settingsIntent)
                _status.update {
                    it.copy(
                        statusMessage = "Allow 'Install unknown apps' for Moneflect, then tap Install again.",
                        errorMessage = null,
                    )
                }
            }
            is ApkInstallLaunchResult.Failed -> {
                _status.update { it.copy(errorMessage = result.message) }
            }
        }
        return result
    }

    suspend fun deleteAllCloudBackups(): Result<Unit> {
        _status.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
        return try {
            val report = withContext(ioDispatcher) {
                deletionManager.deleteAllLocalAndCloudData()
            }
            refreshStatus()
            _status.update {
                it.copy(
                    isBusy = false,
                    statusMessage = "Deleted ${report.deletedManifestIds.size} cloud backup(s) and local backup metadata.",
                )
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            crashReporter.recordNonFatal(t, "Cloud backup deletion failed")
            _status.update {
                it.copy(
                    isBusy = false,
                    errorMessage = t.message ?: "Failed to delete cloud backups.",
                )
            }
            Result.failure(t)
        }
    }

    suspend fun disconnectCloudAccount(): Result<Unit> {
        val res = authProvider.disconnectAndRevoke()
        if (res.isSuccess) {
            _status.update {
                it.copy(
                    isSignedIn = false,
                    userId = null,
                    userEmail = null,
                    cloudBackups = emptyList(),
                    statusMessage = "Disconnected from cloud backup.",
                    errorMessage = null,
                )
            }
        } else {
            val error = res.exceptionOrNull()
            if (error != null) {
                crashReporter.recordNonFatal(error, "Cloud disconnect failed")
            }
            _status.update {
                it.copy(
                    errorMessage = error?.message ?: "Failed to disconnect cloud account.",
                )
            }
        }
        return res
    }

    fun clearMessages() {
        _status.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    companion object {
        const val DEFAULT_OTA_MANIFEST_URL =
            "https://raw.githubusercontent.com/89Aman/Moneflect/main/ota/latest.json"
        const val OTA_PUBLIC_KEY_BASE64 = "AKrzgqfJDb2Cxm/ilGonYNzGACF2bKCp7htV17P7W5o="

        fun create(
            context: Context,
            backupManifestDao: BackupManifestDao,
            keyManager: KeystoreKeyManager,
            databaseProvider: () -> MoneflectDatabase,
            onCloseDatabase: () -> Unit,
            onReopenDatabase: () -> Unit,
            otaManifestSource: OtaManifestSource = HttpsJsonManifestSource(DEFAULT_OTA_MANIFEST_URL),
            currentVersionCode: Int = BuildConfig.VERSION_CODE,
        ): Part3Coordinator {
            val appContext = context.applicationContext
            val snapshotProvider = RoomSqlCipherSnapshotProvider(
                context = appContext,
                keyManager = keyManager,
                databaseProvider = databaseProvider,
                onCloseDatabase = onCloseDatabase,
                onReopenDatabase = onReopenDatabase,
            )
            val otaCacheDir = File(appContext.cacheDir, ApkInstaller.OTA_CACHE_SUBDIR)
            val apkInstaller = ApkInstaller()
            val otaUpgradeManager = OtaUpgradeManager(
                manifestSource = otaManifestSource,
                otaCacheDir = otaCacheDir,
                currentVersionCode = currentVersionCode,
                currentSdkInt = Build.VERSION.SDK_INT,
                signatureVerifier = Ed25519SignatureVerifier(OTA_PUBLIC_KEY_BASE64),
                requireSignature = true,
            )
            return Part3Coordinator(
                backupManifestDao = backupManifestDao,
                authProvider = FirebaseCloudAuthProvider(),
                blobStorage = FirebaseCloudBlobStorage(),
                manifestStore = FirebaseBackupManifestStore(),
                deviceKeyStore = AndroidKeystoreDeviceKeyStore(),
                snapshotProvider = snapshotProvider,
                integrityChecker = snapshotProvider,
                workingDir = File(appContext.filesDir, "cloud_backups"),
                otaUpgradeManager = otaUpgradeManager,
                installApk = { apkFile -> apkInstaller.launchInstall(appContext, apkFile) },
                launchSettingsIntent = { intent -> runCatching { appContext.startActivity(intent) } },
            )
        }
    }
}
