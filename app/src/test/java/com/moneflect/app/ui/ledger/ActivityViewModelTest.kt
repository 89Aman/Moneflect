package com.moneflect.app.ui.ledger

import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.ReconciliationStates
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.ui.screens.activity.ActivityDateRange
import com.moneflect.app.ui.screens.activity.ActivityViewModel
import com.moneflect.app.ui.screens.activity.ManualTransactionTypeOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedZone = ZoneOffset.UTC
    private val fixedNowMillis = LocalDate.of(2026, 6, 15)
        .atTime(12, 0)
        .toInstant(fixedZone)
        .toEpochMilli()

    private lateinit var auditDao: ReactiveFakeAuditEventDao
    private lateinit var accountDao: ReactiveFakeAccountDao
    private lateinit var transactionDao: ReactiveFakeTransactionDao
    private lateinit var creditCardDao: ReactiveFakeCreditCardDao

    private lateinit var viewModel: ActivityViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        auditDao = ReactiveFakeAuditEventDao()
        accountDao = ReactiveFakeAccountDao()
        transactionDao = ReactiveFakeTransactionDao()
        creditCardDao = ReactiveFakeCreditCardDao()

        viewModel = ActivityViewModel(
            transactionRepository = TransactionRepository(transactionDao, auditDao) { fixedNowMillis },
            accountRepository = AccountRepository(accountDao, auditDao) { fixedNowMillis },
            creditCardRepository = CreditCardRepository(creditCardDao, auditDao) { fixedNowMillis },
            clockMs = { fixedNowMillis },
            zoneId = fixedZone,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun searchAndFiltersNarrowLedgerAndResetCleanly() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        seedAccountsAndCards()

        transactionDao.upsert(
            TransactionEntity(
                id = "tx_1",
                amountMinor = 450_00L,
                direction = TransactionDirections.DEBIT,
                transactionType = TransactionTypes.EXPENSE,
                merchantOrDescription = "Swiggy",
                categoryId = DefaultCategories.FOOD_DINING,
                accountId = "acct_hdfc",
                transactionDate = dayMillis(2026, 6, 10),
                categorizationState = CategorizationStates.NEEDS_REVIEW,
                reconciliationState = ReconciliationStates.UNRECONCILED,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        transactionDao.upsert(
            TransactionEntity(
                id = "tx_2",
                amountMinor = 95_000_00L,
                direction = TransactionDirections.CREDIT,
                transactionType = TransactionTypes.INCOME,
                merchantOrDescription = "Acme Corp Salary",
                categoryId = DefaultCategories.SALARY,
                accountId = "acct_hdfc",
                transactionDate = dayMillis(2026, 5, 2),
                categorizationState = CategorizationStates.USER_CONFIRMED,
                reconciliationState = ReconciliationStates.RECONCILED,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        transactionDao.upsert(
            TransactionEntity(
                id = "tx_3",
                amountMinor = 2_000_00L,
                direction = TransactionDirections.DEBIT,
                transactionType = TransactionTypes.CASH_WITHDRAWAL,
                merchantOrDescription = "ATM Withdrawal",
                categoryId = DefaultCategories.CASH,
                accountId = "acct_cash",
                transactionDate = dayMillis(2026, 6, 12),
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )

        advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.transactions.size)

        // Search query
        viewModel.updateSearchQuery("swiggy")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.transactions.size)
        assertEquals("tx_1", viewModel.uiState.value.transactions.first().entity.id)

        // Clear and filter by date range (LAST_MONTH -> May 2026)
        viewModel.clearFilters()
        viewModel.selectDateRange(ActivityDateRange.LAST_MONTH)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.transactions.size)
        assertEquals("tx_2", viewModel.uiState.value.transactions.first().entity.id)

        // Filter by account + needs review
        viewModel.clearFilters()
        viewModel.selectAccountFilter("acct_hdfc")
        viewModel.toggleOnlyNeedsReview()
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.transactions.size)
        assertEquals("tx_1", viewModel.uiState.value.transactions.first().entity.id)

        // Filter by merchant
        viewModel.clearFilters()
        viewModel.selectMerchantFilter("ATM Withdrawal")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.transactions.size)
        assertEquals("tx_3", viewModel.uiState.value.transactions.first().entity.id)

        // Reset restores all 3
        viewModel.clearFilters()
        advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.transactions.size)
        assertEquals(0, viewModel.uiState.value.filters.activeFilterCount)

        collectJob.cancel()
    }

    @Test
    fun manualCreationSupportsAllNineTypesAndWritesAuditEvents() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        seedAccountsAndCards()
        advanceUntilIdle()

        assertEquals(9, ManualTransactionTypeOption.entries.size)

        for (option in ManualTransactionTypeOption.entries) {
            viewModel.openCreateSheet()
            viewModel.selectDraftType(option.code)
            viewModel.updateDraft {
                it.copy(
                    amountInput = "1250.50",
                    merchantOrDescription = "Test ${option.label}",
                    accountId = "acct_hdfc",
                    counterpartyAccountId = if (option.requiresCounterparty) "acct_cash" else null,
                    creditCardId = if (option.usesCreditCard) "cc_hdfc" else null,
                )
            }
            viewModel.saveDraft()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.editorDraft)
        }

        assertEquals(9, viewModel.uiState.value.transactions.size)
        val createAudits = auditDao.events.filter { it.action == AuditActions.CREATE }
        assertEquals(9, createAudits.size)

        val refundRow = viewModel.uiState.value.transactions.first {
            it.entity.transactionType == TransactionTypes.REFUND
        }
        assertEquals(TransactionDirections.CREDIT, refundRow.entity.direction)
        assertEquals(125_050L, refundRow.entity.amountMinor)

        collectJob.cancel()
    }

    @Test
    fun editAndSoftDeletePersistChangesAndLogAuditTrail() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        seedAccountsAndCards()
        val original = TransactionEntity(
            id = "tx_edit",
            amountMinor = 500_00L,
            direction = TransactionDirections.DEBIT,
            transactionType = TransactionTypes.EXPENSE,
            merchantOrDescription = "Coffee Shop",
            categoryId = DefaultCategories.FOOD_DINING,
            accountId = "acct_hdfc",
            transactionDate = dayMillis(2026, 6, 14),
            createdAt = fixedNowMillis,
            updatedAt = fixedNowMillis,
        )
        transactionDao.upsert(original)
        advanceUntilIdle()

        // Edit transaction
        viewModel.openEditSheet(original)
        viewModel.updateDraft {
            it.copy(
                amountInput = "625.00",
                merchantOrDescription = "Blue Tokai Coffee",
                reconciliationState = ReconciliationStates.RECONCILED,
                auditReason = "Corrected receipt amount",
            )
        }
        viewModel.saveDraft()
        advanceUntilIdle()

        val updated = transactionDao.getById("tx_edit")
        assertNotNull(updated)
        assertEquals(62_500L, updated!!.amountMinor)
        assertEquals("Blue Tokai Coffee", updated.merchantOrDescription)
        assertEquals(ReconciliationStates.RECONCILED, updated.reconciliationState)
        assertTrue(auditDao.events.any { it.action == AuditActions.UPDATE && it.reason == "Corrected receipt amount" })

        // Soft-delete transaction
        viewModel.softDeleteTransaction("tx_edit", reason = "Duplicate entry")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.transactions.isEmpty())
        assertTrue(transactionDao.getById("tx_edit")!!.isDeleted)
        assertTrue(auditDao.events.any { it.action == AuditActions.SOFT_DELETE && it.reason == "Duplicate entry" })

        collectJob.cancel()
    }

    @Test
    fun saveDraftValidatesBlankMerchantAndInvalidAmount() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        seedAccountsAndCards()
        advanceUntilIdle()

        viewModel.openCreateSheet()
        viewModel.updateDraft { it.copy(amountInput = "100", merchantOrDescription = "   ") }
        viewModel.saveDraft()
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.editorDraft?.errorMessage)

        viewModel.updateDraft { it.copy(amountInput = "0", merchantOrDescription = "Valid Merchant") }
        viewModel.saveDraft()
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.editorDraft?.errorMessage)

        assertTrue(viewModel.uiState.value.transactions.isEmpty())
        collectJob.cancel()
    }

    private suspend fun seedAccountsAndCards() {
        accountDao.upsert(
            AccountEntity(
                id = "acct_hdfc",
                nickname = "HDFC Savings",
                bankOrProvider = "HDFC",
                accountType = AccountTypes.BANK_SAVINGS,
                openingBalanceEffectiveAt = fixedNowMillis,
                calculatedBalanceMinor = 100_000_00L,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        accountDao.upsert(
            AccountEntity(
                id = "acct_cash",
                nickname = "Cash Wallet",
                bankOrProvider = "Cash",
                accountType = AccountTypes.CASH,
                openingBalanceEffectiveAt = fixedNowMillis,
                calculatedBalanceMinor = 5_000_00L,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        creditCardDao.upsertCard(
            CreditCardEntity(
                id = "cc_1",
                issuer = "HDFC",
                nickname = "Millennia",
                creditLimitMinor = 150_000_00L,
                currentOutstandingMinor = 10_000_00L,
                lastUpdatedAt = fixedNowMillis,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
    }

    private fun dayMillis(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day)
            .atTime(12, 0)
            .toInstant(fixedZone)
            .toEpochMilli()
}
