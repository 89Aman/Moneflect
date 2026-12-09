package com.moneflect.part2.contracts

import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.CibilReportRecord
import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.FixedDepositNotice
import com.moneflect.part2.contracts.model.IngestionPermission
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.ReconciliationState
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.service.AiCategorySuggestion
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ContractsModelTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `user confirmed category always takes precedence over automated category`() {
        val tx = NormalizedTransaction(
            id = "tx-1",
            amountMinor = 45_000L,
            currency = "INR",
            direction = TransactionDirection.DEBIT,
            type = TransactionType.EXPENSE,
            merchant = "Swiggy",
            categoryId = "cat-ai-shopping",
            userConfirmedCategoryId = "cat-food",
            occurredAtEpochMillis = 1_700_000_000_000L,
            primarySourceType = SourceType.NOTIFICATION,
            categorizationState = CategorizationState.USER_CONFIRMED,
            reconciliationState = ReconciliationState.MATCHED,
            createdAtEpochMillis = 1_700_000_000_000L,
            updatedAtEpochMillis = 1_700_000_010_000L,
        )

        assertEquals("cat-food", tx.effectiveCategoryId)
        val roundTripped = json.decodeFromString<NormalizedTransaction>(json.encodeToString(tx))
        assertEquals(tx, roundTripped)
    }

    @Test
    fun `negative transaction amount is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            NormalizedTransaction(
                id = "tx-bad",
                amountMinor = -100L,
                direction = TransactionDirection.DEBIT,
                type = TransactionType.EXPENSE,
                merchant = "Store",
                occurredAtEpochMillis = 1_700_000_000_000L,
                primarySourceType = SourceType.MANUAL,
                createdAtEpochMillis = 1_700_000_000_000L,
                updatedAtEpochMillis = 1_700_000_000_000L,
            )
        }
    }

    @Test
    fun `ingestion permissions intentionally exclude SMS`() {
        val names = IngestionPermission.entries.map { it.name }
        assertFalse(names.any { it.contains("SMS") })
        assertEquals(4, names.size)
    }

    @Test
    fun `contract models validate invariants and serialize cleanly`() {
        val source = TransactionSource(
            id = "src-1",
            transactionId = "tx-1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail-msg-42",
            sourceOrigin = "alerts@hdfcbank.net",
            bankReferenceId = "UTR123456789",
            capturedAtEpochMillis = 1_700_000_000_000L,
        )
        val rule = MerchantRule(
            id = "rule-1",
            merchantPattern = "swiggy",
            categoryId = "cat-food",
            createdAtEpochMillis = 1_700_000_000_000L,
            updatedAtEpochMillis = 1_700_000_000_000L,
        )
        val category = Category(id = "cat-food", name = "Food & Dining")
        val audit = AuditEvent(
            id = "aud-1",
            entityType = "transaction",
            entityId = "tx-1",
            action = "CATEGORY_OVERRIDE",
            actor = "user",
            summary = "User set category to Food & Dining",
            createdAtEpochMillis = 1_700_000_010_000L,
        )
        val raw = RawFinancialEvent(
            eventId = "evt-1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif-1",
            sourceOrigin = "com.csam.icici.bank.imobile",
            subjectOrTitle = "Debit Alert",
            rawText = "Rs. 450.00 debited from A/c XX1234",
            receivedAtEpochMillis = 1_700_000_000_000L,
        )
        val candidate = ParsedEventCandidate(
            eventId = "evt-1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif-1",
            sourceOrigin = "com.csam.icici.bank.imobile",
            amountMinor = 45_000L,
            direction = TransactionDirection.DEBIT,
            merchant = "Swiggy",
            maskedAccountSuffix = "1234",
            referenceId = "UTR123456789",
            occurredAtEpochMillis = 1_700_000_000_000L,
            parserName = "icici-regex-v1",
        )
        val syncState = SourceSyncState(
            sourceType = SourceType.NOTIFICATION,
            isEnabled = true,
            permissionStatus = PermissionStatus.GRANTED,
            status = SyncStatus.SUCCEEDED,
            allowedPackageNames = setOf("com.csam.icici.bank.imobile"),
        )
        val dateRange = DateRange(1_700_000_000_000L, 1_700_100_000_000L)
        val cibil = CibilReportRecord(score = 785, retrievedAtEpochMillis = 1_700_000_000_000L, sourceFileName = "cibil.pdf")
        val fd = FixedDepositNotice(
            bankName = "HDFC Bank",
            principalMinor = 10_000_000L,
            interestRatePercent = 7.25,
            startEpochMillis = 1_700_000_000_000L,
            maturityEpochMillis = 1_731_536_000_000L,
        )
        val aiSuggestion = AiCategorySuggestion(
            categoryId = "cat-food",
            confidence = 0.88,
            rationale = "Merchant matches food delivery pattern",
        )

        assertEquals(source, json.decodeFromString<TransactionSource>(json.encodeToString(source)))
        assertEquals(rule, json.decodeFromString<MerchantRule>(json.encodeToString(rule)))
        assertEquals(category, json.decodeFromString<Category>(json.encodeToString(category)))
        assertEquals(audit, json.decodeFromString<AuditEvent>(json.encodeToString(audit)))
        assertEquals(raw, json.decodeFromString<RawFinancialEvent>(json.encodeToString(raw)))
        assertEquals(candidate, json.decodeFromString<ParsedEventCandidate>(json.encodeToString(candidate)))
        assertEquals(syncState, json.decodeFromString<SourceSyncState>(json.encodeToString(syncState)))
        assertEquals(dateRange, json.decodeFromString<DateRange>(json.encodeToString(dateRange)))
        assertEquals(cibil, json.decodeFromString<CibilReportRecord>(json.encodeToString(cibil)))
        assertEquals(fd, json.decodeFromString<FixedDepositNotice>(json.encodeToString(fd)))
        assertEquals(aiSuggestion, json.decodeFromString<AiCategorySuggestion>(json.encodeToString(aiSuggestion)))
    }

    @Test
    fun `invalid date range and out-of-range cibil score are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            DateRange(startEpochMillis = 200L, endEpochMillis = 100L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CibilReportRecord(score = 950, retrievedAtEpochMillis = 100L, sourceFileName = "bad.pdf")
        }
    }
}
