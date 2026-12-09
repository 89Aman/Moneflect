package com.moneflect.backup.crypto

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Health state of the local database surfaced to the app and `CorruptionRecoveryScreen`.
 */
sealed interface DatabaseHealthState {
    data object Healthy : DatabaseHealthState

    data class Corrupted(
        val detectedAtEpochMs: Long,
        val reason: String,
        val lastVerifiedBackupId: String? = null,
    ) : DatabaseHealthState
}

/**
 * Read-only lock / write gate checked before any local database mutation.
 * When database corruption is detected on startup, all writes are halted immediately.
 */
interface WriteGate {
    /** True when local database mutations are permitted. */
    val writesAllowed: Boolean

    /**
     * Throws [DatabaseCorruptedException] if writes are currently halted due to corruption.
     */
    fun requireWritesAllowed()
}

/**
 * Startup integrity guard that verifies the local database before writes proceed.
 *
 * If integrity checks fail, [DatabaseCorruptionGuard] halts writes via [writeGate] and
 * emits [DatabaseHealthState.Corrupted] so the UI can prompt the user to restore from
 * the last verified backup.
 */
class DatabaseCorruptionGuard(
    private val integrityChecker: BackupIntegrityChecker,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val writesEnabled = AtomicBoolean(true)
    private val _healthState = MutableStateFlow<DatabaseHealthState>(DatabaseHealthState.Healthy)

    val healthState: StateFlow<DatabaseHealthState> = _healthState.asStateFlow()

    val writeGate: WriteGate = object : WriteGate {
        override val writesAllowed: Boolean
            get() = writesEnabled.get()

        override fun requireWritesAllowed() {
            if (!writesEnabled.get()) {
                val state = _healthState.value
                val reason = (state as? DatabaseHealthState.Corrupted)?.reason ?: "database_corrupted"
                throw DatabaseCorruptedException(
                    "Database writes are halted due to detected corruption ($reason). Restore from a verified backup."
                )
            }
        }
    }

    /**
     * Checks [databaseFile] integrity on app startup.
     * - If the file does not exist (fresh install), keeps writes enabled and returns [DatabaseHealthState.Healthy].
     * - If the integrity check fails or throws, immediately halts writes and returns [DatabaseHealthState.Corrupted].
     */
    suspend fun verifyOnStartup(
        databaseFile: File,
        lastVerifiedBackupId: String? = null,
    ): DatabaseHealthState {
        if (!databaseFile.exists()) {
            writesEnabled.set(true)
            _healthState.value = DatabaseHealthState.Healthy
            return DatabaseHealthState.Healthy
        }

        val checkResult = try {
            integrityChecker.checkIntegrity(databaseFile)
        } catch (e: Exception) {
            IntegrityCheckResult(
                isValid = false,
                details = e.message ?: e::class.java.simpleName,
            )
        }

        return if (checkResult.isValid) {
            writesEnabled.set(true)
            _healthState.value = DatabaseHealthState.Healthy
            DatabaseHealthState.Healthy
        } else {
            haltWrites(
                reason = checkResult.details,
                lastVerifiedBackupId = lastVerifiedBackupId,
            )
        }
    }

    /**
     * Immediately halts writes and transitions to [DatabaseHealthState.Corrupted].
     */
    fun haltWrites(
        reason: String,
        lastVerifiedBackupId: String? = null,
    ): DatabaseHealthState.Corrupted {
        writesEnabled.set(false)
        val corrupted = DatabaseHealthState.Corrupted(
            detectedAtEpochMs = clock(),
            reason = reason,
            lastVerifiedBackupId = lastVerifiedBackupId,
        )
        _healthState.value = corrupted
        return corrupted
    }

    /**
     * Resumes writes and resets health to [DatabaseHealthState.Healthy] after a verified restore succeeds.
     */
    fun markRecovered() {
        writesEnabled.set(true)
        _healthState.value = DatabaseHealthState.Healthy
    }
}
