package com.moneflect.app.ui.ledger

import com.moneflect.app.data.local.dao.CategoryPeriodComparisonRow
import com.moneflect.app.data.local.dao.CategorySpendRow
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.FixedDepositRepository
import com.moneflect.app.data.repository.InsightsRepository
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.ui.screens.home.HomePeriod
import com.moneflect.app.ui.screens.home.HomeViewModel
import com.moneflect.app.ui.screens.home.UpcomingKind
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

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
    private lateinit var fixedDepositDao: ReactiveFakeFixedDepositDao
    private lateinit var insightsDao: ReactiveFakeInsightsDao

    private lateinit var viewModel: HomeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        auditDao = ReactiveFakeAuditEventDao()
        accountDao = ReactiveFakeAccountDao()
        transactionDao = ReactiveFakeTransactionDao()
        creditCardDao = ReactiveFakeCreditCardDao()
        fixedDepositDao = ReactiveFakeFixedDepositDao()
        insightsDao = ReactiveFakeInsightsDao()

        viewModel = HomeViewModel(
            accountRepository = AccountRepository(accountDao, auditDao) { fixedNowMillis },
            transactionRepository = TransactionRepository(transactionDao, auditDao) { fixedNowMillis },
            creditCardRepository = CreditCardRepository(creditCardDao, auditDao) { fixedNowMillis },
            fixedDepositRepository = FixedDepositRepository(fixedDepositDao, auditDao) { fixedNowMillis },
            insightsRepository = InsightsRepository(insightsDao),
            clockMs = { fixedNowMillis },
            zoneId = fixedZone,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun netWorthAndSnapshotsAggregateAssetsLiabilitiesAndConfidence() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        accountDao.upsert(
            AccountEntity(
                id = "acct_bank",
                nickname = "HDFC Savings",
                bankOrProvider = "HDFC",
                accountType = AccountTypes.BANK_SAVINGS,
                maskedIdentifier = "XX1234",
                openingBalanceEffectiveAt = fixedNowMillis,
                calculatedBalanceMinor = 500_000_00L,
                confirmedBalanceMinor = 500_000_00L,
                balanceConfidence = BalanceConfidenceLevel.CONFIRMED,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        accountDao.upsert(
            AccountEntity(
                id = "acct_cash",
                nickname = "Wallet Cash",
                bankOrProvider = "Cash",
                accountType = AccountTypes.CASH,
                openingBalanceEffectiveAt = fixedNowMillis,
                calculatedBalanceMinor = 10_000_00L,
                balanceConfidence = BalanceConfidenceLevel.CONFIRMED,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        fixedDepositDao.upsert(
            FixedDepositEntity(
                id = "fd_1",
                bankOrProvider = "SBI",
                nickname = "Tax Saver FD",
                principalMinor = 200_000_00L,
                annualInterestRateBps = 725,
                tenureDays = 365,
                startDate = dayMillis(2025, 6, 20),
                maturityDate = dayMillis(2026, 6, 25),
                expectedMaturityValueMinor = 214_900_00L,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        creditCardDao.upsertCard(
            CreditCardEntity(
                id = "cc_1",
                issuer = "ICICI",
                nickname = "Amazon Pay",
                creditLimitMinor = 100_000_00L,
                currentOutstandingMinor = 25_000_00L,
                balanceConfidence = BalanceConfidenceLevel.STATEMENT_BASED,
                lastUpdatedAt = fixedNowMillis,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(710_000_00L, state.netWorth.totalAssetsMinor)
        assertEquals(25_000_00L, state.netWorth.totalLiabilitiesMinor)
        assertEquals(685_000_00L, state.netWorth.netWorthMinor)
        assertEquals(BalanceConfidence.STATEMENT_BASED, state.netWorth.confidence)
        assertEquals(2, state.accountSnapshots.size)
        assertEquals(1, state.creditCardSnapshots.size)
        assertEquals(25.0, state.creditCardSnapshots.first().utilizationPercent, 0.01)

        collectJob.cancel()
    }

    @Test
    fun periodSelectorSwitchesMoneyInOutAndNetFlow() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // June 2026 (This Month): income 100,000, expense 30,000, refund 5,000 => net out 25,000
        transactionDao.upsert(
            sampleTx("tx_june_in", 100_000_00L, TransactionDirections.CREDIT, TransactionTypes.INCOME, dayMillis(2026, 6, 2)),
        )
        transactionDao.upsert(
            sampleTx("tx_june_out", 30_000_00L, TransactionDirections.DEBIT, TransactionTypes.EXPENSE, dayMillis(2026, 6, 5)),
        )
        transactionDao.upsert(
            sampleTx("tx_june_refund", 5_000_00L, TransactionDirections.CREDIT, TransactionTypes.REFUND, dayMillis(2026, 6, 6)),
        )
        // Transfer should not be counted in income or expense
        transactionDao.upsert(
            sampleTx("tx_june_transfer", 40_000_00L, TransactionDirections.DEBIT, TransactionTypes.INTERNAL_TRANSFER, dayMillis(2026, 6, 7)),
        )

        // May 2026 (Last Month): income 80,000, expense 50,000
        transactionDao.upsert(
            sampleTx("tx_may_in", 80_000_00L, TransactionDirections.CREDIT, TransactionTypes.INCOME, dayMillis(2026, 5, 3)),
        )
        transactionDao.upsert(
            sampleTx("tx_may_out", 50_000_00L, TransactionDirections.DEBIT, TransactionTypes.EXPENSE, dayMillis(2026, 5, 10)),
        )

        advanceUntilIdle()
        var state = viewModel.uiState.value
        assertEquals(HomePeriod.THIS_MONTH, state.selectedPeriod)
        assertEquals(100_000_00L, state.cashflow.moneyInMinor)
        assertEquals(25_000_00L, state.cashflow.moneyOutMinor)
        assertEquals(75_000_00L, state.cashflow.netFlowMinor)

        viewModel.selectPeriod(HomePeriod.LAST_MONTH)
        advanceUntilIdle()
        state = viewModel.uiState.value
        assertEquals(HomePeriod.LAST_MONTH, state.selectedPeriod)
        assertEquals(80_000_00L, state.cashflow.moneyInMinor)
        assertEquals(50_000_00L, state.cashflow.moneyOutMinor)
        assertEquals(30_000_00L, state.cashflow.netFlowMinor)

        viewModel.selectPeriod(HomePeriod.LAST_90_DAYS)
        advanceUntilIdle()
        state = viewModel.uiState.value
        assertEquals(HomePeriod.LAST_90_DAYS, state.selectedPeriod)
        assertEquals(180_000_00L, state.cashflow.moneyInMinor)
        assertEquals(75_000_00L, state.cashflow.moneyOutMinor)
        assertEquals(105_000_00L, state.cashflow.netFlowMinor)

        collectJob.cancel()
    }

    @Test
    fun upcomingBillsFdsAwaitingReviewAndInsightArePopulated() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        creditCardDao.upsertCard(
            CreditCardEntity(
                id = "cc_hdfc",
                issuer = "HDFC",
                nickname = "Regalia",
                creditLimitMinor = 300_000_00L,
                currentOutstandingMinor = 18_000_00L,
                lastUpdatedAt = fixedNowMillis,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        creditCardDao.upsertStatement(
            CardStatementEntity(
                id = "stmt_1",
                creditCardId = "cc_hdfc",
                statementDate = dayMillis(2026, 6, 1),
                statementBalanceMinor = 18_000_00L,
                minimumDueMinor = 900_00L,
                dueDate = dayMillis(2026, 6, 20),
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        fixedDepositDao.upsert(
            FixedDepositEntity(
                id = "fd_2",
                bankOrProvider = "Axis",
                nickname = "Emergency FD",
                principalMinor = 100_000_00L,
                annualInterestRateBps = 700,
                tenureDays = 180,
                startDate = dayMillis(2025, 12, 25),
                maturityDate = dayMillis(2026, 6, 25),
                expectedMaturityValueMinor = 103_500_00L,
                createdAt = fixedNowMillis,
                updatedAt = fixedNowMillis,
            ),
        )
        transactionDao.upsert(
            sampleTx(
                id = "tx_review",
                amountMinor = 1_200_00L,
                direction = TransactionDirections.DEBIT,
                type = TransactionTypes.EXPENSE,
                dateMillis = dayMillis(2026, 6, 14),
                categorizationState = CategorizationStates.NEEDS_REVIEW,
            ),
        )

        // First test fallback to top category when no alert exists
        insightsDao.categoryBreakdownFlow.value = listOf(
            CategorySpendRow(DefaultCategories.FOOD_DINING, "Food & Dining", 12_000_00L, 8),
        )
        advanceUntilIdle()

        var state = viewModel.uiState.value
        assertEquals(1, state.awaitingReviewCount)
        assertEquals(2, state.upcomingItems.size)
        assertEquals(UpcomingKind.CREDIT_CARD_BILL, state.upcomingItems[0].kind)
        assertEquals("Regalia", state.upcomingItems[0].title)
        assertEquals(UpcomingKind.FD_MATURITY, state.upcomingItems[1].kind)
        assertNotNull(state.insight)
        assertFalse(state.insight!!.isAlert)
        assertTrue(state.insight!!.headline.contains("Food & Dining"))

        // Now trigger an explainable spending alert (>= 25% rise)
        insightsDao.periodComparisonFlow.value = listOf(
            CategoryPeriodComparisonRow(
                categoryId = DefaultCategories.SHOPPING,
                categoryName = "Shopping",
                currentPeriodMinor = 20_000_00L,
                previousPeriodMinor = 10_000_00L,
                currentCount = 4,
            ),
        )
        advanceUntilIdle()

        state = viewModel.uiState.value
        assertNotNull(state.insight)
        assertTrue(state.insight!!.isAlert)
        assertTrue(state.insight!!.headline.contains("Shopping"))
        assertTrue(state.insight!!.headline.contains("100%"))

        collectJob.cancel()
    }

    private fun dayMillis(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day)
            .atTime(12, 0)
            .toInstant(fixedZone)
            .toEpochMilli()

    private fun sampleTx(
        id: String,
        amountMinor: Long,
        direction: String,
        type: String,
        dateMillis: Long,
        categorizationState: String = CategorizationStates.USER_CONFIRMED,
    ): TransactionEntity = TransactionEntity(
        id = id,
        amountMinor = amountMinor,
        direction = direction,
        transactionType = type,
        merchantOrDescription = "Merchant $id",
        categoryId = DefaultCategories.OTHER,
        accountId = "acct_bank",
        transactionDate = dateMillis,
        categorizationState = categorizationState,
        createdAt = dateMillis,
        updatedAt = dateMillis,
    )
}
