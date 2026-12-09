package com.moneflect.app.data

import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MoneflectSchemaContractTest {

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

    @Test
    fun databaseDeclaresAll14EntitiesWithExportSchemaEnabled() {
        assertEquals(1, MoneflectDatabase.SCHEMA_VERSION)

        // Verify KSP generated the Room implementation class
        val implClass = Class.forName("com.moneflect.app.data.local.MoneflectDatabase_Impl")
        assertNotNull("Expected Room KSP-generated MoneflectDatabase_Impl", implClass)

        // Verify exported schema JSON (produced only when exportSchema = true) declares version 1 and exact 14 tables
        val content = locateSchemaFile().readText()
        assertTrue("Exported schema must declare version 1", content.contains("\"version\": 1"))

        val tableRegex = Regex("\"tableName\"\\s*:\\s*\"([^\"]+)\"")
        val actualTables = tableRegex.findAll(content).map { it.groupValues[1] }.toSet()
        assertEquals(14, actualTables.size)
        assertEquals(expectedTables, actualTables)
    }

    @Test
    fun transactionEntityNeverStoresRawMessageBodies() {
        val forbiddenTokens = listOf("raw_body", "rawbody", "raw_message", "rawmessage", "email_body", "sms_body", "message_body", "html_body")
        val fieldNames = TransactionEntity::class.java.declaredFields.map { it.name.lowercase() }
        for (forbidden in forbiddenTokens) {
            assertFalse(
                "TransactionEntity must not contain raw message body field '$forbidden'",
                fieldNames.any { it.contains(forbidden) }
            )
        }

        // Also assert against the exported SQLite schema for the transactions table
        val schemaContent = locateSchemaFile().readText().lowercase()
        for (forbidden in forbiddenTokens) {
            assertFalse(
                "Exported Room schema must not contain raw message body column '$forbidden'",
                schemaContent.contains(forbidden)
            )
        }
    }

    @Test
    fun defaultCategoriesCoverAllRequiredSystemCategories() {
        val names = DefaultCategories.seedList(0L).map { it.name }.toSet()
        val required = setOf(
            "Shopping", "Food & Dining", "Groceries", "Transport", "Entertainment",
            "Bills & Utilities", "Healthcare", "Education", "Travel", "Cash", "Fees", "Other"
        )
        assertTrue("Missing required default categories", names.containsAll(required))
    }

    @Test
    fun exportedRoomSchemaJsonExistsAndContainsAll14Tables() {
        val content = locateSchemaFile().readText()
        for (table in expectedTables) {
            assertTrue(
                "Exported schema JSON missing table '$table'",
                content.contains("\"tableName\": \"$table\"")
            )
        }
    }
}
