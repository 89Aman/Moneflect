package com.moneflect.backup.crypto

import java.io.File

/**
 * Result of taking a consistent SQLite/SQLCipher snapshot of the active database.
 */
data class DatabaseSnapshotInfo(
    val snapshotFile: File,
    val schemaVersion: Int,
    val uncompressedSizeBytes: Long,
)

/**
 * Result of running a SQLite/SQLCipher integrity check (e.g. `PRAGMA integrity_check`).
 */
data class IntegrityCheckResult(
    val isValid: Boolean,
    val details: String = if (isValid) "ok" else "integrity_check_failed",
)

/**
 * Abstraction for creating consistent SQLite/SQLCipher snapshots (accounting for WAL state)
 * and managing database lifecycle around atomic restore.
 */
interface DatabaseSnapshotProvider {
    /**
     * Writes a consistent point-in-time snapshot of the active database to [destinationFile],
     * flushing/accounting for WAL state.
     */
    suspend fun createConsistentSnapshot(destinationFile: File): DatabaseSnapshotInfo

    /** Returns the path to the active local database file. */
    fun activeDatabaseFile(): File

    /** Closes open database handles before atomic replacement of [activeDatabaseFile]. */
    suspend fun closeForRestore()

    /** Reopens the database after atomic replacement and runs supported Room migrations. */
    suspend fun reopenAndMigrate(restoredSchemaVersion: Int)
}

/**
 * Abstraction for running SQLite/SQLCipher integrity checks and reading schema versions.
 */
interface BackupIntegrityChecker {
    /** Runs `PRAGMA integrity_check` (or SQLCipher equivalent) on [databaseFile]. */
    suspend fun checkIntegrity(databaseFile: File): IntegrityCheckResult

    /** Reads the database schema version (e.g. `PRAGMA user_version`) from [databaseFile]. */
    suspend fun readSchemaVersion(databaseFile: File): Int
}
