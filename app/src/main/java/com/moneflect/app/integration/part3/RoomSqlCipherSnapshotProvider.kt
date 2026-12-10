package com.moneflect.app.integration.part3

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.security.KeystoreKeyManager
import com.moneflect.backup.crypto.BackupIntegrityChecker
import com.moneflect.backup.crypto.DatabaseSnapshotInfo
import com.moneflect.backup.crypto.DatabaseSnapshotProvider
import com.moneflect.backup.crypto.IntegrityCheckResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Bridges `:core:backup-crypto`'s [DatabaseSnapshotProvider] and [BackupIntegrityChecker]
 * to Part 1's SQLCipher-encrypted [MoneflectDatabase].
 */
class RoomSqlCipherSnapshotProvider(
    private val context: Context,
    private val keyManager: KeystoreKeyManager,
    private val databaseProvider: () -> MoneflectDatabase,
    private val onCloseDatabase: () -> Unit,
    private val onReopenDatabase: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DatabaseSnapshotProvider, BackupIntegrityChecker {

    override fun activeDatabaseFile(): File =
        context.applicationContext.getDatabasePath(MoneflectDatabase.DATABASE_NAME)

    override suspend fun createConsistentSnapshot(destinationFile: File): DatabaseSnapshotInfo =
        withContext(ioDispatcher) {
            destinationFile.parentFile?.mkdirs()
            val db = databaseProvider()
            db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
                cursor.moveToFirst()
            }
            val activeFile = activeDatabaseFile()
            require(activeFile.exists() && activeFile.isFile) {
                "Active encrypted database file does not exist at ${activeFile.absolutePath}"
            }
            Files.copy(
                activeFile.toPath(),
                destinationFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            DatabaseSnapshotInfo(
                snapshotFile = destinationFile,
                schemaVersion = MoneflectDatabase.SCHEMA_VERSION,
                uncompressedSizeBytes = destinationFile.length(),
            )
        }

    override suspend fun closeForRestore() {
        withContext(ioDispatcher) {
            onCloseDatabase()
        }
    }

    override suspend fun reopenAndMigrate(restoredSchemaVersion: Int) {
        withContext(ioDispatcher) {
            onReopenDatabase()
        }
    }

    override suspend fun checkIntegrity(databaseFile: File): IntegrityCheckResult =
        withContext(ioDispatcher) {
            if (!databaseFile.exists() || !databaseFile.isFile || databaseFile.length() == 0L) {
                return@withContext IntegrityCheckResult(false, "Database file is missing or empty")
            }
            runCatching {
                openReadOnlyEncrypted(databaseFile) { db ->
                    val detail = db.query("PRAGMA integrity_check").use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else "empty_result"
                    }
                    IntegrityCheckResult(
                        isValid = detail.equals("ok", ignoreCase = true),
                        details = detail,
                    )
                }
            }.getOrElse { err ->
                IntegrityCheckResult(
                    isValid = false,
                    details = err.message ?: "SQLCipher integrity check failed",
                )
            }
        }

    override suspend fun readSchemaVersion(databaseFile: File): Int =
        withContext(ioDispatcher) {
            openReadOnlyEncrypted(databaseFile) { db ->
                db.query("PRAGMA user_version").use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else 0
                }
            }
        }

    private fun <T> openReadOnlyEncrypted(
        databaseFile: File,
        block: (SupportSQLiteDatabase) -> T,
    ): T {
        System.loadLibrary("sqlcipher")
        val passphrase = keyManager.getOrCreateDatabasePassphrase()
        val helper = try {
            val factory = SupportOpenHelperFactory(passphrase.copyOf())
            val config = SupportSQLiteOpenHelper.Configuration.builder(context.applicationContext)
                .name(databaseFile.absolutePath)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(MoneflectDatabase.SCHEMA_VERSION) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                )
                .build()
            factory.create(config)
        } finally {
            KeystoreKeyManager.zeroize(passphrase)
        }
        return try {
            helper.readableDatabase.use(block)
        } finally {
            helper.close()
        }
    }
}
