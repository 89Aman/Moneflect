package com.moneflect.app.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.security.KeystoreKeyManager
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * Instrumented Android tests for Room schema v1 creation and SQLCipher encryption:
 * - Creates schema v1 encrypted database and verifies all 14 tables + PRAGMA user_version == 1.
 * - Verifies encrypted read/write persistence and proves on-disk bytes are ciphertext (not plaintext SQLite).
 * - Verifies opening an encrypted database with a wrong passphrase is rejected.
 */
@RunWith(AndroidJUnit4::class)
class MoneflectDatabaseMigrationAndEncryptionTest {

    private lateinit var appContext: Context
    private lateinit var testDbName: String

    private val expectedTables = setOf(
        "accounts",
        "transactions",
        "transaction_sources",
        "categories",
        "merchant_rules",
        "credit_cards",
        "card_statements",
        "card_payments",
        "fixed_deposits",
        "cibil_snapshots",
        "budgets",
        "app_settings",
        "audit_events",
        "backup_manifest"
    )

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        appContext = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        testDbName = "moneflect_enc_test_${UUID.randomUUID()}.db"
    }

    @After
    fun tearDown() {
        deleteDatabaseFiles(testDbName)
    }

    @Test
    fun schemaV1CreatesAll14TablesWithUserVersion1AndPrivacySafeTransactionsTable() = runBlocking {
        val passphrase = generatePassphrase()
        val db = buildEncryptedDatabase(testDbName, passphrase)
        try {
            db.seedDefaultCategoriesIfNeeded(nowMillis = 1_700_000_000_000L)

            val sqliteDb = db.openHelper.writableDatabase
            val actualTables = queryUserTables(sqliteDb)
            assertTrue(
                "Expected all 14 Moneflect tables to exist, missing: ${expectedTables - actualTables}",
                actualTables.containsAll(expectedTables)
            )

            val userVersion = queryUserVersion(sqliteDb)
            assertEquals(MoneflectDatabase.SCHEMA_VERSION, userVersion)

            val transactionColumns = queryTableColumns(sqliteDb, "transactions")
            val forbiddenTokens = listOf(
                "raw_body", "raw_message", "email_body", "sms_body", "message_body", "html_body"
            )
            for (col in transactionColumns) {
                for (forbidden in forbiddenTokens) {
                    assertFalse(
                        "transactions column '$col' must not store raw message bodies",
                        col.lowercase().contains(forbidden)
                    )
                }
            }

            val seededCategories = db.categoryDao().getAll()
            assertEquals(DefaultCategories.seedList(0L).size, seededCategories.size)
        } finally {
            db.close()
            KeystoreKeyManager.zeroize(passphrase)
        }
    }

    @Test
    fun encryptedDatabasePersistsDataAndStoresCiphertextOnDisk() = runBlocking {
        val passphrase = generatePassphrase()
        val markerMerchant = "SENSITIVE_MERCHANT_MARKER_948271"
        val accountId = "acc-enc-test-1"
        val txId = "tx-enc-test-1"
        val now = 1_700_000_000_000L

        val writerDb = buildEncryptedDatabase(testDbName, passphrase)
        try {
            writerDb.accountDao().upsert(
                AccountEntity(
                    id = accountId,
                    nickname = "HDFC Salary",
                    bankOrProvider = "HDFC Bank",
                    accountType = AccountTypes.BANK_SAVINGS,
                    maskedIdentifier = "XXXX1234",
                    currency = "INR",
                    openingBalanceMinor = 100_000_00L,
                    openingBalanceEffectiveAt = now,
                    calculatedBalanceMinor = 95_000_00L,
                    confirmedBalanceMinor = 95_000_00L,
                    balanceConfidence = BalanceConfidenceLevel.CONFIRMED,
                    balanceSource = "MANUAL",
                    createdAt = now,
                    updatedAt = now
                )
            )
            writerDb.transactionDao().upsert(
                TransactionEntity(
                    id = txId,
                    amountMinor = 5_000_00L,
                    currency = "INR",
                    direction = TransactionDirections.DEBIT,
                    transactionType = TransactionTypes.EXPENSE,
                    merchantOrDescription = markerMerchant,
                    accountId = accountId,
                    transactionDate = now,
                    createdAt = now,
                    updatedAt = now
                )
            )
        } finally {
            writerDb.close()
        }

        // Verify raw on-disk file is encrypted (not plaintext SQLite)
        val dbFile = appContext.getDatabasePath(testDbName)
        assertTrue("Encrypted database file must exist on disk", dbFile.exists() && dbFile.length() > 0L)
        val rawBytes = dbFile.readBytes()
        val sqlitePlaintextHeader = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        assertFalse(
            "Encrypted database must not begin with plaintext SQLite header",
            rawBytes.size >= sqlitePlaintextHeader.size &&
                rawBytes.copyOfRange(0, sqlitePlaintextHeader.size).contentEquals(sqlitePlaintextHeader)
        )
        assertFalse(
            "Encrypted database bytes must not contain plaintext merchant marker",
            containsSubarray(rawBytes, markerMerchant.toByteArray(Charsets.UTF_8))
        )

        // Re-open with the same passphrase and verify data round-trips intact
        val readerDb = buildEncryptedDatabase(testDbName, passphrase)
        try {
            val loadedAccount = readerDb.accountDao().getById(accountId)
            assertNotNull("Expected persisted account after reopen", loadedAccount)
            assertEquals("HDFC Salary", loadedAccount!!.nickname)
            assertEquals(95_000_00L, loadedAccount.calculatedBalanceMinor)

            val loadedTx = readerDb.transactionDao().getById(txId)
            assertNotNull("Expected persisted transaction after reopen", loadedTx)
            assertEquals(markerMerchant, loadedTx!!.merchantOrDescription)
            assertEquals(5_000_00L, loadedTx.amountMinor)
        } finally {
            readerDb.close()
            KeystoreKeyManager.zeroize(passphrase)
        }
    }

    @Test
    fun wrongPassphraseRejectsEncryptedDatabaseOpen() = runBlocking {
        val correctPassphrase = generatePassphrase()
        val wrongPassphrase = generatePassphrase().also { candidate ->
            // Guarantee distinct key material
            if (candidate.contentEquals(correctPassphrase)) {
                candidate[0] = (candidate[0].toInt() xor 0xFF).toByte()
            }
        }
        val now = 1_700_000_000_000L

        val setupDb = buildEncryptedDatabase(testDbName, correctPassphrase)
        try {
            setupDb.accountDao().upsert(
                AccountEntity(
                    id = "acc-lock-check",
                    nickname = "Protected Savings",
                    bankOrProvider = "ICICI Bank",
                    accountType = AccountTypes.BANK_SAVINGS,
                    openingBalanceMinor = 50_000_00L,
                    openingBalanceEffectiveAt = now,
                    calculatedBalanceMinor = 50_000_00L,
                    createdAt = now,
                    updatedAt = now
                )
            )
        } finally {
            setupDb.close()
            KeystoreKeyManager.zeroize(correctPassphrase)
        }

        val wrongKeyDb = buildEncryptedDatabase(testDbName, wrongPassphrase)
        var rejected = false
        try {
            wrongKeyDb.accountDao().getAllAccounts()
        } catch (_: Exception) {
            rejected = true
        } finally {
            runCatching { wrongKeyDb.close() }
            KeystoreKeyManager.zeroize(wrongPassphrase)
        }

        assertTrue("Opening encrypted SQLCipher database with wrong passphrase must fail", rejected)
    }

    private fun buildEncryptedDatabase(dbName: String, passphrase: ByteArray): MoneflectDatabase {
        val factory = SupportOpenHelperFactory(passphrase.copyOf())
        return Room.databaseBuilder(appContext, MoneflectDatabase::class.java, dbName)
            .openHelperFactory(factory)
            .build()
    }

    private fun generatePassphrase(): ByteArray =
        ByteArray(KeystoreKeyManager.PASSPHRASE_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }

    private fun queryUserTables(db: SupportSQLiteDatabase): Set<String> {
        val tables = mutableSetOf<String>()
        db.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            while (cursor.moveToNext()) {
                tables.add(cursor.getString(0))
            }
        }
        return tables
    }

    private fun queryUserVersion(db: SupportSQLiteDatabase): Int {
        db.query("PRAGMA user_version").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else -1
        }
    }

    private fun queryTableColumns(db: SupportSQLiteDatabase, tableName: String): List<String> {
        val columns = mutableListOf<String>()
        db.query("PRAGMA table_info($tableName)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) {
                    columns.add(cursor.getString(nameIndex))
                }
            }
        }
        return columns
    }

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun deleteDatabaseFiles(dbName: String) {
        val baseFile: File = appContext.getDatabasePath(dbName)
        listOf(
            baseFile,
            File("${baseFile.path}-wal"),
            File("${baseFile.path}-shm"),
            File("${baseFile.path}-journal")
        ).forEach { file ->
            if (file.exists()) {
                file.delete()
            }
        }
    }
}
