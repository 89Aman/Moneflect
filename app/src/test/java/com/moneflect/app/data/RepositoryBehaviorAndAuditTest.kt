package com.moneflect.app.data

import com.moneflect.app.data.local.dao.CategoryPeriodComparisonRow
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CardStatementStatuses
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.CibilRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.InsightsRepository
import com.moneflect.app.data.repository.LocalExportRepository
import com.moneflect.app.data.repository.TransactionRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RepositoryBehaviorAndAuditTest {

    @Test
    fun transactionCrudAndCategoryOverrideWriteAuditEventsAndMerchantRule() = runBlocking {
        val txDao = FakeTransactionDao()
        val auditDao = FakeAuditEventDao()
        val ruleDao = FakeMerchantRuleDao()
        val repo = TransactionRepository(txDao, auditDao, ruleDao, clockMs = { 1_700_000_000_000L })

        val tx = TransactionEntity(
            id = "tx-1",
            amountMinor = 45_000L,
            direction = TransactionDirections.DEBIT,
            transactionType = TransactionTypes.EXPENSE,
            merchantOrDescription = "Blue Tokai Coffee",
            categoryId = DefaultCategories.OTHER,
            accountId = "acct-1",
            transactionDate = 1_700_000_000_000L,
            categorizationState = CategorizationStates.AI_SUGGESTED,
            createdAt = 0L,
            updatedAt = 0L
        )
        repo.createTransaction(tx)
        repo.updateTransaction(tx.copy(amountMinor = 47_500L), reason = "Corrected tip")
        val overridden = repo.overrideCategory(
            transactionId = "tx-1",
            newCategoryId = DefaultCategories.FOOD_DINING,
            rememberMerchantRule = true,
            reason = "Coffee shop"
        )
        repo.softDeleteTransaction("tx-1", reason = "Duplicate entry")

        assertEquals(DefaultCategories.FOOD_DINING, overridden.categoryId)
        assertEquals(CategorizationStates.USER_CONFIRMED, overridden.categorizationState)
        assertTrue(txDao.getById("tx-1")!!.isDeleted)
        assertEquals(1, ruleDao.getAll().size)
        assertEquals("blue tokai coffee", ruleDao.getAll().first().merchantPattern)

        val actions = auditDao.getAll().map { it.action }
        assertTrue(actions.contains(AuditActions.CREATE))
        assertTrue(actions.contains(AuditActions.UPDATE))
        assertTrue(actions.contains(AuditActions.CATEGORY_OVERRIDE))
        assertTrue(actions.contains(AuditActions.SOFT_DELETE))
    }

    @Test
    fun creditCardPartialPaymentDoesNotMarkStatementPaidUntilSettled() = runBlocking {
        val cardDao = FakeCreditCardDao()
        val auditDao = FakeAuditEventDao()
        val repo = CreditCardRepository(cardDao, auditDao, clockMs = { 1_700_000_000_000L })

        repo.upsertCard(
            CreditCardEntity(
                id = "cc-1",
                issuer = "HDFC",
                nickname = "Millennia",
                creditLimitMinor = 20_000_000L,
                currentOutstandingMinor = 5_000_000L,
                lastUpdatedAt = 0L,
                createdAt = 0L,
                updatedAt = 0L
            )
        )
        repo.upsertStatement(
            CardStatementEntity(
                id = "stmt-1",
                creditCardId = "cc-1",
                statementDate = 1_699_000_000_000L,
                statementBalanceMinor = 5_000_000L,
                minimumDueMinor = 250_000L,
                dueDate = 1_701_000_000_000L,
                createdAt = 0L,
                updatedAt = 0L
            )
        )

        // Partial payment of 20,000.00 INR (2,000,000 paise)
        repo.recordPayment(
            CardPaymentEntity(
                id = "pay-1",
                creditCardId = "cc-1",
                statementId = "stmt-1",
                amountMinor = 2_000_000L,
                paymentDate = 1_700_000_000_000L,
                createdAt = 0L
            )
        )
        assertEquals(3_000_000L, cardDao.getCardById("cc-1")!!.currentOutstandingMinor)
        assertEquals(CardStatementStatuses.PARTIALLY_PAID, cardDao.getStatementById("stmt-1")!!.status)

        // Remaining payment of 30,000.00 INR (3,000,000 paise)
        repo.recordPayment(
            CardPaymentEntity(
                id = "pay-2",
                creditCardId = "cc-1",
                statementId = "stmt-1",
                amountMinor = 3_000_000L,
                paymentDate = 1_700_100_000_000L,
                createdAt = 0L
            )
        )
        assertEquals(0L, cardDao.getCardById("cc-1")!!.currentOutstandingMinor)
        assertEquals(CardStatementStatuses.PAID, cardDao.getStatementById("stmt-1")!!.status)
    }

    @Test
    fun cibilRejectsOutOfRangeScoresAndAuditsValidScores() = runBlocking {
        val cibilDao = FakeCibilSnapshotDao()
        val auditDao = FakeAuditEventDao()
        val repo = CibilRepository(cibilDao, auditDao, clockMs = { 1_700_000_000_000L })

        try {
            repo.recordSnapshot(CibilSnapshotEntity("bad", 950, 1_700_000_000_000L, createdAt = 0L))
            fail("Expected IllegalArgumentException for score > 900")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        repo.recordSnapshot(CibilSnapshotEntity("ok", 785, 1_700_000_000_000L, createdAt = 0L))
        assertEquals(1, cibilDao.getAll().size)
        assertEquals(AuditEntityTypes.CIBIL_SNAPSHOT, auditDao.getAll().first().entityType)
    }

    @Test
    fun insightsExplainableAlertsFlagSignificantCategoryIncreases() {
        val alerts = InsightsRepository.computeAlerts(
            listOf(
                CategoryPeriodComparisonRow(DefaultCategories.FOOD_DINING, "Food & Dining", 150_000L, 100_000L, 6),
                CategoryPeriodComparisonRow(DefaultCategories.GROCERIES, "Groceries", 110_000L, 100_000L, 4)
            ),
            increaseThresholdRatio = 0.25
        )
        assertEquals(1, alerts.size)
        assertEquals("Food & Dining", alerts.first().categoryName)
        assertTrue(alerts.first().explanation.contains("50%"))
        assertTrue(alerts.first().explanation.contains("6 transactions"))
    }

    @Test
    fun localExportProducesValidJsonAndEscapedCsvWithoutSecrets() = runBlocking {
        val accountDao = FakeAccountDao()
        val txDao = FakeTransactionDao()
        val catDao = FakeCategoryDao()
        val cardDao = FakeCreditCardDao()
        val fdDao = FakeFixedDepositDao()
        val cibilDao = FakeCibilSnapshotDao()
        val budgetDao = FakeBudgetDao()
        val auditDao = FakeAuditEventDao()

        accountDao.upsert(
            AccountEntity(
                id = "acct-1",
                nickname = "Primary Savings",
                bankOrProvider = "HDFC",
                accountType = AccountTypes.BANK_SAVINGS,
                maskedIdentifier = "XX1234",
                openingBalanceEffectiveAt = 1_700_000_000_000L,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_000_000L
            )
        )
        txDao.upsert(
            TransactionEntity(
                id = "tx-1",
                amountMinor = 12_500L,
                direction = TransactionDirections.DEBIT,
                transactionType = TransactionTypes.EXPENSE,
                merchantOrDescription = "Cafe, \"Roasters\"",
                categoryId = DefaultCategories.FOOD_DINING,
                accountId = "acct-1",
                transactionDate = 1_700_000_000_000L,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_000_000L
            )
        )

        val exportRepo = LocalExportRepository(
            accountDao, txDao, catDao, cardDao, fdDao, cibilDao, budgetDao, auditDao,
            clockMs = { 1_700_000_000_000L }
        )

        val json = exportRepo.exportJson()
        val csv = exportRepo.exportTransactionsCsv()

        assertTrue(json.contains("\"schemaVersion\":1"))
        assertTrue(json.contains("Primary Savings"))
        assertFalse(json.contains("passphrase", ignoreCase = true))
        assertFalse(json.contains("raw_message", ignoreCase = true))

        assertTrue(csv.contains("\"Cafe, \"\"Roasters\"\"\""))
        assertEquals(2, auditDao.count())
        assertTrue(auditDao.getAll().all { it.action == AuditActions.EXPORT })
    }
}
