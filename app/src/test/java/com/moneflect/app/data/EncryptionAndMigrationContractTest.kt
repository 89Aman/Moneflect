package com.moneflect.app.data

import android.content.Context
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.security.AndroidKeystoreKeyWrappingCipher
import com.moneflect.app.security.KeyStorage
import com.moneflect.app.security.KeyWrappingCipher
import com.moneflect.app.security.KeystoreKeyManager
import com.moneflect.app.security.SharedPreferencesKeyStorage
import com.moneflect.app.security.WrappedKeyBlob
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure JVM contract tests for:
 * 1. Exported Room schema v1 (`1.json`) structure, 14 tables, primary keys, indices, FKs, and privacy invariants.
 * 2. KeystoreKeyManager passphrase generation, AES-GCM wrapping, persistence, rotation, and zeroization.
 * 3. MoneflectDatabase + SQLCipher SupportOpenHelperFactory wiring invariants.
 */
class EncryptionAndMigrationContractTest {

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

    private fun locateSchemaFile(): File {
        val candidates = listOf(
            File("schemas/com.moneflect.app.data.local.MoneflectDatabase/1.json"),
            File("app/schemas/com.moneflect.app.data.local.MoneflectDatabase/1.json")
        )
        return requireNotNull(candidates.firstOrNull { it.exists() }) {
            "Expected exported Room schema JSON at app/schemas/com.moneflect.app.data.local.MoneflectDatabase/1.json"
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseSchemaRoot(): Map<String, Any?> {
        val parsed = MinimalJsonParser(locateSchemaFile().readText()).parse()
        assertTrue("Schema root must be a JSON object", parsed is Map<*, *>)
        return parsed as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseDatabaseNode(): Map<String, Any?> {
        val root = parseSchemaRoot()
        val database = root["database"]
        assertTrue("Schema must contain 'database' object", database is Map<*, *>)
        return database as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseEntitiesByTable(): Map<String, Map<String, Any?>> {
        val entities = parseDatabaseNode()["entities"] as List<Map<String, Any?>>
        return entities.associateBy { it["tableName"] as String }
    }

    // -------------------------------------------------------------------------
    // 1. Exported Room Schema v1 (`1.json`) Contract Tests
    // -------------------------------------------------------------------------

    @Test
    fun schemaV1ParsesCleanlyWithVersion1AndValidIdentityHash() {
        val root = parseSchemaRoot()
        assertEquals(1L, root["formatVersion"])

        val database = parseDatabaseNode()
        assertEquals(MoneflectDatabase.SCHEMA_VERSION.toLong(), database["version"])
        assertEquals(1L, database["version"])

        val identityHash = database["identityHash"] as? String
        assertNotNull("identityHash must be present", identityHash)
        assertTrue(
            "identityHash must be a 32-char lowercase hex MD5 string",
            identityHash!!.matches(Regex("^[0-9a-f]{32}$"))
        )

        @Suppress("UNCHECKED_CAST")
        val setupQueries = database["setupQueries"] as? List<String>
        assertNotNull("setupQueries must be present", setupQueries)
        assertTrue(
            "setupQueries must create room_master_table",
            setupQueries!!.any { it.contains("CREATE TABLE IF NOT EXISTS room_master_table") }
        )
        assertTrue(
            "setupQueries must record the matching identityHash",
            setupQueries.any { it.contains(identityHash) }
        )
    }

    @Test
    fun schemaV1ContainsExact14TablesWithExpectedPrimaryKeys() {
        val entitiesByTable = parseEntitiesByTable()
        assertEquals("Schema must declare exact 14 tables", 14, entitiesByTable.size)
        assertEquals(expectedTables, entitiesByTable.keys)

        for ((tableName, entity) in entitiesByTable) {
            @Suppress("UNCHECKED_CAST")
            val primaryKey = entity["primaryKey"] as? Map<String, Any?>
            assertNotNull("Table '$tableName' must declare a primaryKey", primaryKey)
            assertEquals(
                "Table '$tableName' must use client-generated string primary keys (autoGenerate=false)",
                false,
                primaryKey!!["autoGenerate"]
            )

            @Suppress("UNCHECKED_CAST")
            val pkColumns = primaryKey["columnNames"] as List<String>
            val expectedPk = if (tableName == "app_settings") listOf("setting_key") else listOf("id")
            assertEquals("Unexpected primary key for table '$tableName'", expectedPk, pkColumns)
        }
    }

    @Test
    fun schemaV1DeclaresRequiredIndicesAndUniqueConstraints() {
        val entitiesByTable = parseEntitiesByTable()

        data class ExpectedIndex(
            val name: String,
            val columns: List<String>,
            val unique: Boolean = false
        )

        val expectedIndicesByTable: Map<String, List<ExpectedIndex>> = mapOf(
            "accounts" to listOf(
                ExpectedIndex("index_accounts_account_type", listOf("account_type")),
                ExpectedIndex("index_accounts_is_archived", listOf("is_archived")),
                ExpectedIndex("index_accounts_masked_identifier", listOf("masked_identifier"))
            ),
            "transactions" to listOf(
                ExpectedIndex("index_transactions_account_id", listOf("account_id")),
                ExpectedIndex("index_transactions_category_id", listOf("category_id")),
                ExpectedIndex("index_transactions_credit_card_id", listOf("credit_card_id")),
                ExpectedIndex("index_transactions_transaction_date", listOf("transaction_date")),
                ExpectedIndex("index_transactions_transaction_type", listOf("transaction_type")),
                ExpectedIndex("index_transactions_categorization_state", listOf("categorization_state")),
                ExpectedIndex("index_transactions_is_deleted", listOf("is_deleted")),
                ExpectedIndex("index_transactions_source_reference", listOf("source_reference")),
                ExpectedIndex(
                    "index_transactions_account_id_transaction_date",
                    listOf("account_id", "transaction_date")
                )
            ),
            "transaction_sources" to listOf(
                ExpectedIndex("index_transaction_sources_transaction_id", listOf("transaction_id")),
                ExpectedIndex(
                    "index_transaction_sources_source_type_external_source_id",
                    listOf("source_type", "external_source_id"),
                    unique = true
                ),
                ExpectedIndex("index_transaction_sources_bank_reference_id", listOf("bank_reference_id"))
            ),
            "categories" to listOf(
                ExpectedIndex("index_categories_parent_category_id", listOf("parent_category_id")),
                ExpectedIndex("index_categories_is_system", listOf("is_system")),
                ExpectedIndex("index_categories_sort_order", listOf("sort_order"))
            ),
            "merchant_rules" to listOf(
                ExpectedIndex("index_merchant_rules_category_id", listOf("category_id")),
                ExpectedIndex("index_merchant_rules_merchant_pattern", listOf("merchant_pattern"), unique = true)
            ),
            "credit_cards" to listOf(
                ExpectedIndex("index_credit_cards_is_archived", listOf("is_archived")),
                ExpectedIndex("index_credit_cards_issuer", listOf("issuer"))
            ),
            "card_statements" to listOf(
                ExpectedIndex("index_card_statements_credit_card_id", listOf("credit_card_id")),
                ExpectedIndex("index_card_statements_due_date", listOf("due_date")),
                ExpectedIndex("index_card_statements_status", listOf("status"))
            ),
            "card_payments" to listOf(
                ExpectedIndex("index_card_payments_credit_card_id", listOf("credit_card_id")),
                ExpectedIndex("index_card_payments_statement_id", listOf("statement_id")),
                ExpectedIndex("index_card_payments_source_account_id", listOf("source_account_id")),
                ExpectedIndex("index_card_payments_transaction_id", listOf("transaction_id")),
                ExpectedIndex("index_card_payments_payment_date", listOf("payment_date"))
            ),
            "fixed_deposits" to listOf(
                ExpectedIndex("index_fixed_deposits_maturity_date", listOf("maturity_date")),
                ExpectedIndex("index_fixed_deposits_renewal_status", listOf("renewal_status")),
                ExpectedIndex("index_fixed_deposits_receiving_account_id", listOf("receiving_account_id"))
            ),
            "cibil_snapshots" to listOf(
                ExpectedIndex("index_cibil_snapshots_retrieved_at", listOf("retrieved_at"))
            ),
            "budgets" to listOf(
                ExpectedIndex("index_budgets_category_id", listOf("category_id")),
                ExpectedIndex(
                    "index_budgets_category_id_effective_month",
                    listOf("category_id", "effective_month"),
                    unique = true
                )
            ),
            "audit_events" to listOf(
                ExpectedIndex("index_audit_events_entity_type", listOf("entity_type")),
                ExpectedIndex("index_audit_events_entity_id", listOf("entity_id")),
                ExpectedIndex("index_audit_events_created_at", listOf("created_at")),
                ExpectedIndex("index_audit_events_entity_type_entity_id", listOf("entity_type", "entity_id"))
            ),
            "backup_manifest" to listOf(
                ExpectedIndex("index_backup_manifest_created_at", listOf("created_at")),
                ExpectedIndex("index_backup_manifest_verification_state", listOf("verification_state"))
            )
        )

        for ((tableName, expectedIndices) in expectedIndicesByTable) {
            @Suppress("UNCHECKED_CAST")
            val rawIndices = entitiesByTable.getValue(tableName)["indices"] as? List<Map<String, Any?>>
            assertNotNull("Table '$tableName' must define indices", rawIndices)
            val actualByName = rawIndices!!.associateBy { it["name"] as String }

            assertEquals(
                "Index count mismatch for table '$tableName'",
                expectedIndices.size,
                actualByName.size
            )

            for (expected in expectedIndices) {
                val actual = actualByName[expected.name]
                assertNotNull("Missing index '${expected.name}' on table '$tableName'", actual)
                assertEquals(
                    "Unique flag mismatch for index '${expected.name}'",
                    expected.unique,
                    actual!!["unique"]
                )
                assertEquals(
                    "Columns mismatch for index '${expected.name}'",
                    expected.columns,
                    actual["columnNames"]
                )
            }
        }
    }

    @Test
    fun transactionsTableHasZeroRawMessageBodyColumnsAndValidForeignKeys() {
        val entitiesByTable = parseEntitiesByTable()
        val transactions = entitiesByTable.getValue("transactions")

        @Suppress("UNCHECKED_CAST")
        val fields = transactions["fields"] as List<Map<String, Any?>>
        val columnNames = fields.map { (it["columnName"] as String).lowercase() }

        val forbiddenTokens = listOf(
            "raw_body",
            "rawbody",
            "raw_message",
            "rawmessage",
            "email_body",
            "sms_body",
            "message_body",
            "html_body",
            "raw_text",
            "raw_payload",
            "body"
        )
        for (column in columnNames) {
            for (forbidden in forbiddenTokens) {
                assertFalse(
                    "transactions column '$column' violates privacy invariant (matched '$forbidden')",
                    column.contains(forbidden)
                )
            }
        }

        // Verify expected provenance and soft-delete columns exist
        assertTrue(columnNames.contains("source_type"))
        assertTrue(columnNames.contains("source_reference"))
        assertTrue(columnNames.contains("is_deleted"))

        // Verify foreign key referential integrity policies on transactions
        @Suppress("UNCHECKED_CAST")
        val foreignKeys = transactions["foreignKeys"] as List<Map<String, Any?>>
        val fkByTarget = foreignKeys.associateBy { it["table"] as String }
        assertEquals(setOf("accounts", "categories", "credit_cards"), fkByTarget.keys)
        assertEquals("RESTRICT", fkByTarget.getValue("accounts")["onDelete"])
        assertEquals("SET NULL", fkByTarget.getValue("categories")["onDelete"])
        assertEquals("SET NULL", fkByTarget.getValue("credit_cards")["onDelete"])
    }

    // -------------------------------------------------------------------------
    // 2. KeystoreKeyManager Passphrase Wrapping & Zeroization Contract Tests
    // -------------------------------------------------------------------------

    private class TestAesGcmKeyWrappingCipher : KeyWrappingCipher {
        private val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val random = SecureRandom()
        var wrapCount = 0
            private set
        var unwrapCount = 0
            private set

        override fun wrap(plaintext: ByteArray): WrappedKeyBlob {
            wrapCount++
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            return WrappedKeyBlob(iv = iv, ciphertext = cipher.doFinal(plaintext))
        }

        override fun unwrap(blob: WrappedKeyBlob): ByteArray {
            unwrapCount++
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, blob.iv))
            return cipher.doFinal(blob.ciphertext)
        }
    }

    private class InMemoryKeyStorage : KeyStorage {
        var stored: WrappedKeyBlob? = null
        override fun read(): WrappedKeyBlob? = stored
        override fun write(blob: WrappedKeyBlob) { stored = blob }
        override fun clear() { stored = null }
    }

    @Test
    fun passphraseGenerationWrapsWithAesGcmAndReusesWithoutRewrapping() {
        val cipher = TestAesGcmKeyWrappingCipher()
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(cipher, storage)

        assertFalse(manager.hasDatabasePassphrase())

        val first = manager.getOrCreateDatabasePassphrase()
        assertEquals(KeystoreKeyManager.PASSPHRASE_LENGTH_BYTES, first.size)
        assertEquals(32, first.size)
        assertFalse("Generated passphrase must not be all zeros", first.all { it == 0.toByte() })
        assertTrue(manager.hasDatabasePassphrase())
        assertEquals(1, cipher.wrapCount)
        assertEquals(0, cipher.unwrapCount)

        val wrappedBlob = requireNotNull(storage.read())
        assertEquals("AES-GCM IV should be 12 bytes", 12, wrappedBlob.iv.size)
        assertFalse("Wrapped ciphertext must never equal plaintext", wrappedBlob.ciphertext.contentEquals(first))

        val second = manager.getOrCreateDatabasePassphrase()
        assertArrayEquals(first, second)
        assertEquals("Subsequent calls must unwrap rather than re-wrap", 1, cipher.wrapCount)
        assertEquals(1, cipher.unwrapCount)

        KeystoreKeyManager.zeroize(first)
        KeystoreKeyManager.zeroize(second)
    }

    @Test
    fun zeroizingCallerPassphraseDoesNotCorruptPersistedWrappedKey() {
        val cipher = TestAesGcmKeyWrappingCipher()
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(cipher, storage)

        val initial = manager.getOrCreateDatabasePassphrase()
        val snapshot = initial.copyOf()

        KeystoreKeyManager.zeroize(initial)
        assertTrue("Zeroized array must contain only zero bytes", initial.all { it == 0.toByte() })

        val unwrapped = manager.getOrCreateDatabasePassphrase()
        assertArrayEquals("Unwrapped key must still match original snapshot", snapshot, unwrapped)

        KeystoreKeyManager.zeroize(snapshot)
        KeystoreKeyManager.zeroize(unwrapped)
    }

    @Test
    fun clearingPassphraseGeneratesDistinctNewPassphraseOnNextRequest() {
        val cipher = TestAesGcmKeyWrappingCipher()
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(cipher, storage)

        val first = manager.getOrCreateDatabasePassphrase()
        val firstSnapshot = first.copyOf()
        KeystoreKeyManager.zeroize(first)

        manager.clearPassphrase()
        assertFalse(manager.hasDatabasePassphrase())

        val second = manager.getOrCreateDatabasePassphrase()
        assertEquals(KeystoreKeyManager.PASSPHRASE_LENGTH_BYTES, second.size)
        assertFalse(
            "Freshly generated passphrase after clear must differ from previous passphrase",
            firstSnapshot.contentEquals(second)
        )

        KeystoreKeyManager.zeroize(firstSnapshot)
        KeystoreKeyManager.zeroize(second)
    }

    @Test
    fun tamperedIvOrCiphertextFailsGcmAuthentication() {
        val cipher = TestAesGcmKeyWrappingCipher()
        val storage = InMemoryKeyStorage()
        val manager = KeystoreKeyManager(cipher, storage)

        KeystoreKeyManager.zeroize(manager.getOrCreateDatabasePassphrase())
        val original = requireNotNull(storage.read())

        // Tamper with IV
        val tamperedIv = original.iv.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        storage.write(original.copy(iv = tamperedIv))
        try {
            manager.getOrCreateDatabasePassphrase()
            fail("Expected AEADBadTagException for tampered IV")
        } catch (_: AEADBadTagException) {
            // Expected
        }

        // Tamper with ciphertext
        val tamperedCt = original.ciphertext.copyOf().apply {
            this[lastIndex] = (this[lastIndex].toInt() xor 0x80).toByte()
        }
        storage.write(original.copy(ciphertext = tamperedCt))
        try {
            manager.getOrCreateDatabasePassphrase()
            fail("Expected AEADBadTagException for tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun wrappedKeyBlobUsesContentEquality() {
        val a = WrappedKeyBlob(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6))
        val b = WrappedKeyBlob(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6))
        val c = WrappedKeyBlob(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 7))

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }

    // -------------------------------------------------------------------------
    // 3. Database Builder & SQLCipher Factory Wiring Invariants
    // -------------------------------------------------------------------------

    @Test
    fun databaseBuilderAndSqlCipherFactoryWiringInvariantsHold() {
        assertEquals(1, MoneflectDatabase.SCHEMA_VERSION)
        assertEquals("moneflect_encrypted.db", MoneflectDatabase.DATABASE_NAME)
        assertEquals("moneflect_db_master_key_v1", AndroidKeystoreKeyWrappingCipher.DEFAULT_KEY_ALIAS)
        assertEquals("moneflect_keystore_wrapped_db_key", SharedPreferencesKeyStorage.DEFAULT_PREFS_NAME)

        // Verify KSP-generated Room implementation exists and exposes all 12 DAO methods
        val implClass = Class.forName("com.moneflect.app.data.local.MoneflectDatabase_Impl")
        assertTrue(MoneflectDatabase::class.java.isAssignableFrom(implClass))

        val expectedDaoMethods = setOf(
            "accountDao",
            "transactionDao",
            "categoryDao",
            "merchantRuleDao",
            "creditCardDao",
            "fixedDepositDao",
            "cibilSnapshotDao",
            "budgetDao",
            "appSettingDao",
            "auditEventDao",
            "backupManifestDao",
            "insightsDao"
        )
        val actualMethodNames = MoneflectDatabase::class.java.methods.map { it.name }.toSet()
        for (daoMethod in expectedDaoMethods) {
            assertTrue("MoneflectDatabase missing DAO method '$daoMethod'", actualMethodNames.contains(daoMethod))
        }

        // Verify Companion factory methods exist with exact signatures
        val companionClass = MoneflectDatabase.Companion::class.java
        val createEncryptedMethod = companionClass.getMethod(
            "createEncrypted",
            Context::class.java,
            KeystoreKeyManager::class.java
        )
        assertEquals(MoneflectDatabase::class.java, createEncryptedMethod.returnType)

        val createInMemoryMethod = companionClass.getMethod(
            "createInMemoryForTest",
            Context::class.java
        )
        assertEquals(MoneflectDatabase::class.java, createInMemoryMethod.returnType)

        // Verify SQLCipher SupportOpenHelperFactory accepts a copied passphrase and tolerates caller zeroization
        val passphrase = ByteArray(KeystoreKeyManager.PASSPHRASE_LENGTH_BYTES) { (it + 1).toByte() }
        val factory = try {
            SupportOpenHelperFactory(passphrase.copyOf())
        } finally {
            KeystoreKeyManager.zeroize(passphrase)
        }
        assertNotNull(factory)
        assertTrue("Caller passphrase must be zeroized after factory construction", passphrase.all { it == 0.toByte() })
    }

    // -------------------------------------------------------------------------
    // Minimal RFC-8259 JSON parser (pure JVM, zero external dependencies)
    // -------------------------------------------------------------------------

    private class MinimalJsonParser(private val input: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos != input.length) {
                throw IllegalArgumentException("Unexpected trailing JSON content at index $pos")
            }
            return value
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= input.length) throw IllegalArgumentException("Unexpected end of JSON input")
            return when (val ch = input[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '$ch' at index $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expectChar('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expectChar(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (peek('}')) {
                    pos++
                    return map
                }
                expectChar(',')
            }
        }

        private fun parseArray(): List<Any?> {
            expectChar('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (peek(']')) {
                    pos++
                    return list
                }
                expectChar(',')
            }
        }

        private fun parseString(): String {
            expectChar('"')
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= input.length) throw IllegalArgumentException("Unterminated escape sequence")
                        when (val esc = input[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = input.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' at index $pos")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < input.length && input[pos] == '.') {
                isFloat = true
                pos++
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            val token = input.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun <T> expectLiteral(literal: String, value: T): T {
            if (!input.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at index $pos")
            }
            pos += literal.length
            return value
        }

        private fun expectChar(expected: Char) {
            if (pos >= input.length || input[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at index $pos")
            }
            pos++
        }

        private fun peek(expected: Char): Boolean = pos < input.length && input[pos] == expected

        private fun skipWhitespace() {
            while (pos < input.length && input[pos] in " \t\r\n") pos++
        }
    }
}
