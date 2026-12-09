package com.moneflect.settings.backup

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
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupSyncViewModelTest {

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
    fun refreshLoadsSnapshotAndComputesStorageUsage() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway(
            snapshot = BackupSyncSnapshot(
                isSignedIn = true,
                accountEmail = "user@example.com",
                isRecoverySecretConfigured = true,
                isOnline = true,
                preferences = BackupSettingsPreferences(
                    autoBackupEnabled = true,
                    wifiOnly = true,
                    chargingOnly = true,
                    retentionWindow = 4,
                ),
                backupHistory = listOf(
                    BackupHistoryItem("b1", 1_000L, 2_048L, schemaVersion = 3, encryptionVersion = 1, verified = true),
                    BackupHistoryItem("b2", 2_000L, 4_096L, schemaVersion = 3, encryptionVersion = 1, verified = true),
                ),
            ),
        )
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.refresh()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isSignedIn)
        assertEquals("user@example.com", state.accountEmail)
        assertTrue(state.autoBackupEnabled)
        assertTrue(state.wifiOnly)
        assertTrue(state.chargingOnly)
        assertEquals(4, state.retentionWindow)
        assertEquals(6_144L, state.storageUsageBytes)
        assertEquals(listOf("b2", "b1"), state.backupHistory.map { it.backupId })
    }

    @Test
    fun backupNowOnlineTriggersBackupAndUpdatesHistory() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)
        vm.refresh()
        advanceUntilIdle()

        vm.backupNow()
        advanceUntilIdle()

        assertEquals(1, fake.manualBackupCalls)
        assertEquals(0, fake.offlineQueueCalls)
        assertFalse(vm.uiState.value.isBackupQueuedOffline)
        assertNull(vm.uiState.value.errorMessage)
        assertNotNull(vm.uiState.value.statusMessage)
    }

    @Test
    fun backupNowOfflineQueuesBackupWithoutError() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway(
            snapshot = defaultSnapshot(isOnline = false),
        )
        val vm = BackupSyncViewModel(fake, testDispatcher)
        vm.refresh()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isOffline)

        vm.backupNow()
        advanceUntilIdle()

        assertEquals(0, fake.manualBackupCalls)
        assertEquals(1, fake.offlineQueueCalls)
        assertTrue(vm.uiState.value.isBackupQueuedOffline)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.statusMessage!!.contains("offline", ignoreCase = true))
    }

    @Test
    fun downloadBackupRecordsDownloadedId() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.downloadBackup("backup-123")
        advanceUntilIdle()

        assertEquals("backup-123", vm.uiState.value.lastDownloadedBackupId)
        assertEquals(listOf("backup-123"), fake.downloadedIds)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun restoreBackupSuccessAndWipesRecoverySecret() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)
        val secret = "correct-horse-battery-staple".toCharArray()

        vm.restoreBackup("backup-1", secret)
        advanceUntilIdle()

        assertTrue(secret.all { it == '\u0000' })
        assertEquals(listOf("backup-1"), fake.restoredIds)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.statusMessage!!.contains("restored", ignoreCase = true))
    }

    @Test
    fun restoreBadBackupReportsErrorWithoutHarmingActiveDb() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway(
            restoreResult = BackupActionResult.Failure(
                message = "SHA-256 checksum mismatch.",
                isBadBackup = true,
            ),
        )
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.restoreBackup("corrupt-backup", null)
        advanceUntilIdle()

        val error = vm.uiState.value.errorMessage
        assertNotNull(error)
        assertTrue(error!!.contains("SHA-256 checksum mismatch"))
        assertTrue(error.contains("active database was not modified", ignoreCase = true))
    }

    @Test
    fun recoverySecretGateBlocksSaveUntilWarningAcknowledged() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.openRecoverySecretSetup()
        assertTrue(vm.uiState.value.showRecoverySecretDialog)
        assertFalse(vm.uiState.value.recoverySecretWarningAcknowledged)

        val secret = "my-strong-recovery-passphrase".toCharArray()
        val confirm = "my-strong-recovery-passphrase".toCharArray()
        vm.saveRecoverySecret(secret, confirm)
        advanceUntilIdle()

        assertEquals(0, fake.configureSecretCalls)
        assertFalse(vm.uiState.value.isRecoverySecretConfigured)
        assertTrue(secret.all { it == '\u0000' })
        assertTrue(confirm.all { it == '\u0000' })
        assertTrue(vm.uiState.value.errorMessage!!.contains("acknowledge", ignoreCase = true))
    }

    @Test
    fun recoverySecretSucceedsAfterWarningAcknowledged() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.openRecoverySecretSetup()
        vm.setRecoverySecretWarningAcknowledged(true)

        val secret = "my-strong-recovery-passphrase".toCharArray()
        val confirm = "my-strong-recovery-passphrase".toCharArray()
        vm.saveRecoverySecret(secret, confirm)
        advanceUntilIdle()

        assertEquals(1, fake.configureSecretCalls)
        assertTrue(vm.uiState.value.isRecoverySecretConfigured)
        assertFalse(vm.uiState.value.showRecoverySecretDialog)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(secret.all { it == '\u0000' })
    }

    @Test
    fun togglesPersistPreferencesAndClampRetentionWindow() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.setAutoBackupEnabled(true)
        vm.setWifiOnly(false)
        vm.setChargingOnly(false)
        vm.setRetentionWindow(99)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.autoBackupEnabled)
        assertFalse(state.wifiOnly)
        assertFalse(state.chargingOnly)
        assertEquals(MAX_RETENTION_WINDOW, state.retentionWindow)

        vm.setRetentionWindow(1)
        advanceUntilIdle()

        assertEquals(MIN_RETENTION_WINDOW, vm.uiState.value.retentionWindow)
        assertEquals(MIN_RETENTION_WINDOW, fake.persistedPreferences.last().retentionWindow)
        assertTrue(fake.persistedPreferences.size >= 5)
    }

    @Test
    fun disconnectGoogleAccountSignsOutWithoutDeletingHistory() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway(
            snapshot = defaultSnapshot(isSignedIn = true),
        )
        val vm = BackupSyncViewModel(fake, testDispatcher)
        vm.refresh()
        advanceUntilIdle()

        vm.disconnectGoogleAccount()
        advanceUntilIdle()

        assertEquals(1, fake.disconnectCalls)
        assertFalse(vm.uiState.value.isSignedIn)
        assertNull(vm.uiState.value.accountEmail)
        assertFalse(vm.uiState.value.autoBackupEnabled)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun deleteAllRequiresExplicitTwoStepConfirmation() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway(
            snapshot = defaultSnapshot(isSignedIn = true),
        )
        val vm = BackupSyncViewModel(fake, testDispatcher)
        vm.refresh()
        advanceUntilIdle()

        // Calling confirm directly without two-step confirmation must be blocked.
        vm.confirmDeleteAllData()
        advanceUntilIdle()
        assertEquals(0, fake.deleteAllCalls)
        assertNotNull(vm.uiState.value.errorMessage)

        // Step 1
        vm.requestDeleteAllData()
        assertEquals(DeleteAllConfirmationStep.FIRST_CONFIRMATION, vm.uiState.value.deleteAllConfirmationStep)
        vm.confirmDeleteAllData()
        advanceUntilIdle()
        assertEquals(0, fake.deleteAllCalls)

        // Step 2
        vm.advanceDeleteAllConfirmation()
        assertEquals(DeleteAllConfirmationStep.SECOND_CONFIRMATION, vm.uiState.value.deleteAllConfirmationStep)

        vm.confirmDeleteAllData()
        advanceUntilIdle()

        assertEquals(1, fake.deleteAllCalls)
        assertEquals(DeleteAllConfirmationStep.NONE, vm.uiState.value.deleteAllConfirmationStep)
        assertTrue(vm.uiState.value.backupHistory.isEmpty())
        assertEquals(0L, vm.uiState.value.storageUsageBytes)
        assertFalse(vm.uiState.value.isRecoverySecretConfigured)
    }

    @Test
    fun cancelDeleteAllResetsConfirmationStep() = runTest(testDispatcher) {
        val fake = FakeBackupSyncGateway()
        val vm = BackupSyncViewModel(fake, testDispatcher)

        vm.requestDeleteAllData()
        vm.advanceDeleteAllConfirmation()
        vm.cancelDeleteAllData()

        assertEquals(DeleteAllConfirmationStep.NONE, vm.uiState.value.deleteAllConfirmationStep)
    }

    private fun defaultSnapshot(
        isSignedIn: Boolean = true,
        isOnline: Boolean = true,
    ) = BackupSyncSnapshot(
        isSignedIn = isSignedIn,
        accountEmail = if (isSignedIn) "person@example.com" else null,
        isRecoverySecretConfigured = false,
        isOnline = isOnline,
        preferences = BackupSettingsPreferences(),
        backupHistory = listOf(
            BackupHistoryItem("b-1", 1_700_000_000_000L, 1_024L, schemaVersion = 1, encryptionVersion = 1, verified = true),
        ),
    )

    private class FakeBackupSyncGateway(
        var snapshot: BackupSyncSnapshot = BackupSyncSnapshot(
            isSignedIn = true,
            accountEmail = "person@example.com",
            isRecoverySecretConfigured = false,
            isOnline = true,
            preferences = BackupSettingsPreferences(),
            backupHistory = emptyList(),
        ),
        var restoreResult: BackupActionResult = BackupActionResult.Success("Backup verified and restored."),
    ) : BackupSyncGateway {
        val persistedPreferences = mutableListOf<BackupSettingsPreferences>()
        val downloadedIds = mutableListOf<String>()
        val restoredIds = mutableListOf<String>()
        var manualBackupCalls = 0
        var offlineQueueCalls = 0
        var configureSecretCalls = 0
        var disconnectCalls = 0
        var deleteAllCalls = 0

        override suspend fun loadSnapshot(): BackupSyncSnapshot = snapshot

        override suspend fun persistPreferences(preferences: BackupSettingsPreferences) {
            persistedPreferences += preferences
            snapshot = snapshot.copy(preferences = preferences)
        }

        override suspend fun triggerManualBackup(): BackupActionResult {
            manualBackupCalls++
            val next = BackupHistoryItem(
                backupId = "b-new-$manualBackupCalls",
                createdAtEpochMs = 1_700_000_100_000L + manualBackupCalls,
                sizeBytes = 4_096L,
                schemaVersion = 1,
                encryptionVersion = 1,
                verified = true,
            )
            snapshot = snapshot.copy(backupHistory = snapshot.backupHistory + next)
            return BackupActionResult.Success("Backup completed.")
        }

        override suspend fun queueOfflineBackup(): BackupActionResult {
            offlineQueueCalls++
            return BackupActionResult.QueuedOffline()
        }

        override suspend fun downloadBackup(backupId: String): BackupActionResult {
            downloadedIds += backupId
            return BackupActionResult.Success("Downloaded $backupId")
        }

        override suspend fun restoreBackup(backupId: String, recoverySecret: CharArray?): BackupActionResult {
            restoredIds += backupId
            return restoreResult
        }

        override suspend fun configureRecoverySecret(recoverySecret: CharArray): BackupActionResult {
            configureSecretCalls++
            snapshot = snapshot.copy(isRecoverySecretConfigured = true)
            return BackupActionResult.Success("Recovery secret configured.")
        }

        override suspend fun disconnectGoogleAccount(): BackupActionResult {
            disconnectCalls++
            snapshot = snapshot.copy(isSignedIn = false, accountEmail = null)
            return BackupActionResult.Success("Disconnected.")
        }

        override suspend fun deleteAllLocalAndCloudData(): BackupActionResult {
            deleteAllCalls++
            snapshot = snapshot.copy(
                backupHistory = emptyList(),
                isRecoverySecretConfigured = false,
            )
            return BackupActionResult.Success("Deleted all data.")
        }
    }
}
