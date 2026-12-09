package com.moneflect.app.ui.insights

import com.moneflect.app.data.local.dao.CategoryPeriodComparisonRow
import com.moneflect.app.data.local.dao.CategorySpendRow
import com.moneflect.app.data.local.dao.CreditUtilizationRow
import com.moneflect.app.data.local.dao.InsightsDao
import com.moneflect.app.data.local.dao.InterestIncomeRow
import com.moneflect.app.data.local.dao.MerchantSpendRow
import com.moneflect.app.data.local.dao.MonthlyCashflowRow
import com.moneflect.app.data.local.dao.RecurringItemRow
import com.moneflect.app.data.repository.InsightsRepository
import com.moneflect.app.ui.screens.insights.InsightsPeriod
import com.moneflect.app.ui.screens.insights.InsightsViewModel
import com.moneflect.app.ui.screens.insights.UtilizationStatus
import com.moneflect.app.ui.screens.insights.formatInrMinor
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val fixedNowMillis = LocalDate.of(2026, 6, 15)
        .atTime(12, 0)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialState_combinesAllInsightStreamsAndComputesAggregates() = runTest {
        val dao = FakeInsightsDao().apply {
            cashflowFlow.value = listOf(
                MonthlyCashflowRow("2026-05", totalIncomeMinor = 10_000_00L, totalExpenseMinor = 6_000_00L),
                MonthlyCashflowRow("2026-06", totalIncomeMinor = 12_000_00L, totalExpenseMinor = 5_000_00L),
            )
            categoryFlow.value = listOf(
                CategorySpendRow("cat-food", "Dining", totalAmountMinor = 7_500_00L, transactionCount = 10),
                CategorySpendRow("cat-travel", "Travel", totalAmountMinor = 2_500_00L, transactionCount = 4),
            )
            merchantFlow.value = listOf(
                MerchantSpendRow("Swiggy", totalAmountMinor = 4_000_00L, transactionCount = 6, lastTransactionDate = fixedNowMillis),
                MerchantSpendRow("Uber", totalAmountMinor = 1_000_00L, transactionCount = 2, lastTransactionDate = fixedNowMillis),
            )
            recurringFlow.value = listOf(
                RecurringItemRow("Netflix", averageAmountMinor = 649_00L, occurrenceCount = 3, lastTransactionDate = fixedNowMillis),
                RecurringItemRow("Spotify", averageAmountMinor = 119_00L, occurrenceCount = 3, lastTransactionDate = fixedNowMillis),
            )
            utilizationFlow.value = listOf(
                CreditUtilizationRow("cc-1", "HDFC Millennia", creditLimitMinor = 100_000_00L, currentOutstandingMinor = 20_000_00L, utilizationPercent = 20.0),
                CreditUtilizationRow("cc-2", "ICICI Amazon", creditLimitMinor = 100_000_00L, currentOutstandingMinor = 60_000_00L, utilizationPercent = 60.0),
            )
            interestFlow.value = listOf(
                InterestIncomeRow("2026-05", totalInterestMinor = 1_250_00L),
                InterestIncomeRow("2026-06", totalInterestMinor = 1_750_00L),
            )
            periodComparisonFlow.value = listOf(
                CategoryPeriodComparisonRow("cat-food", "Dining", currentPeriodMinor = 7_500_00L, previousPeriodMinor = 5_000_00L, currentCount = 10),
                CategoryPeriodComparisonRow("cat-travel", "Travel", currentPeriodMinor = 2_600_00L, previousPeriodMinor = 2_500_00L, currentCount = 4),
            )
        }

        val viewModel = InsightsViewModel(
            insightsRepository = InsightsRepository(dao),
            clockMillis = { fixedNowMillis },
            zoneId = ZoneOffset.UTC,
        )

        val collectJob = backgroundScope.launch(testDispatcher) {
            viewModel.uiState.collect {}
        }

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertTrue(state.hasAnyData)
        assertEquals(InsightsPeriod.SIX_MONTHS, state.selectedPeriod)

        // Monthly cashflow totals
        assertEquals(2, state.monthlyCashflow.size)
        assertEquals("May", state.monthlyCashflow[0].shortLabel)
        assertEquals("Jun", state.monthlyCashflow[1].shortLabel)
        assertEquals(22_000_00L, state.totalIncomeMinor)
        assertEquals(11_000_00L, state.totalExpenseMinor)
        assertEquals(11_000_00L, state.netSavingsMinor)
        assertEquals(50.0, state.savingsRatePercent!!, 0.01)

        // Category breakdown shares
        assertEquals(10_000_00L, state.totalCategorizedExpenseMinor)
        assertEquals(75f, state.categoryBreakdown[0].sharePercent, 0.01f)
        assertEquals(25f, state.categoryBreakdown[1].sharePercent, 0.01f)

        // Top merchants shares
        assertEquals(2, state.topMerchants.size)
        assertEquals(80f, state.topMerchants[0].sharePercent, 0.01f)

        // Recurring items
        assertEquals(768_00L, state.estimatedMonthlyRecurringMinor)

        // Credit utilization overall & per-card
        assertEquals(200_000_00L, state.totalCreditLimitMinor)
        assertEquals(80_000_00L, state.totalCreditOutstandingMinor)
        assertEquals(40.0, state.overallUtilizationPercent, 0.01)
        assertEquals(UtilizationStatus.MODERATE, state.overallUtilizationStatus)
        assertEquals(UtilizationStatus.HEALTHY, state.creditUtilization[0].status)
        assertEquals(UtilizationStatus.MODERATE, state.creditUtilization[1].status)

        // Interest income
        assertEquals(3_000_00L, state.totalInterestIncomeMinor)
        assertEquals(2, state.interestIncome.size)

        // Explainable alerts: Dining (+50%) included, Travel (+4%) excluded
        assertEquals(1, state.spendingAlerts.size)
        assertEquals("Dining", state.spendingAlerts[0].categoryName)
        assertEquals(50.0, state.spendingAlerts[0].percentChange, 0.01)
        assertTrue(state.spendingAlerts[0].explanation.contains("50%"))
        assertTrue(state.spendingAlerts[0].explanation.contains("10 transactions"))

        collectJob.cancel()
    }

    @Test
    fun selectPeriod_updatesDateWindowAndRequeriesRepository() = runTest {
        val dao = FakeInsightsDao()
        val viewModel = InsightsViewModel(
            insightsRepository = InsightsRepository(dao),
            clockMillis = { fixedNowMillis },
            zoneId = ZoneOffset.UTC,
        )

        val collectJob = backgroundScope.launch(testDispatcher) {
            viewModel.uiState.collect {}
        }

        val expectedSixMonthStart = LocalDate.of(2026, 1, 1)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(expectedSixMonthStart, dao.lastCashflowFrom)

        viewModel.selectPeriod(InsightsPeriod.THREE_MONTHS)
        val expectedThreeMonthStart = LocalDate.of(2026, 4, 1)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(InsightsPeriod.THREE_MONTHS, viewModel.uiState.value.selectedPeriod)
        assertEquals(expectedThreeMonthStart, dao.lastCashflowFrom)

        viewModel.selectPeriod(InsightsPeriod.TWELVE_MONTHS)
        val expectedTwelveMonthStart = LocalDate.of(2025, 7, 1)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(InsightsPeriod.TWELVE_MONTHS, viewModel.uiState.value.selectedPeriod)
        assertEquals(expectedTwelveMonthStart, dao.lastCashflowFrom)

        collectJob.cancel()
    }

    @Test
    fun emptyStreams_producesCalmEmptyStateWithZeroAggregates() = runTest {
        val dao = FakeInsightsDao()
        val viewModel = InsightsViewModel(
            insightsRepository = InsightsRepository(dao),
            clockMillis = { fixedNowMillis },
            zoneId = ZoneOffset.UTC,
        )

        val collectJob = backgroundScope.launch(testDispatcher) {
            viewModel.uiState.collect {}
        }

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.hasAnyData)
        assertEquals(0L, state.totalIncomeMinor)
        assertEquals(0L, state.totalExpenseMinor)
        assertEquals(0L, state.netSavingsMinor)
        assertNull(state.savingsRatePercent)
        assertEquals(0.0, state.overallUtilizationPercent, 0.001)
        assertEquals(UtilizationStatus.HEALTHY, state.overallUtilizationStatus)
        assertEquals(0L, state.totalInterestIncomeMinor)
        assertTrue(state.spendingAlerts.isEmpty())

        collectJob.cancel()
    }

    @Test
    fun creditUtilizationStatus_classifiesThresholdsAccurately() {
        assertEquals(UtilizationStatus.HEALTHY, InsightsViewModel.classifyUtilization(0.0))
        assertEquals(UtilizationStatus.HEALTHY, InsightsViewModel.classifyUtilization(29.9))
        assertEquals(UtilizationStatus.MODERATE, InsightsViewModel.classifyUtilization(30.0))
        assertEquals(UtilizationStatus.MODERATE, InsightsViewModel.classifyUtilization(69.9))
        assertEquals(UtilizationStatus.HIGH, InsightsViewModel.classifyUtilization(70.0))
        assertEquals(UtilizationStatus.HIGH, InsightsViewModel.classifyUtilization(95.5))
    }

    @Test
    fun formatInrMinor_formatsIndianNumberingAndPaise() {
        assertEquals("₹0", formatInrMinor(0L))
        assertEquals("₹950", formatInrMinor(950_00L))
        assertEquals("₹1,25,000", formatInrMinor(125_000_00L))
        assertEquals("₹1,25,000.50", formatInrMinor(125_000_50L))
        assertEquals("-₹4,200.05", formatInrMinor(-4_200_05L))
    }

    private class FakeInsightsDao : InsightsDao {
        val cashflowFlow = MutableStateFlow<List<MonthlyCashflowRow>>(emptyList())
        val categoryFlow = MutableStateFlow<List<CategorySpendRow>>(emptyList())
        val merchantFlow = MutableStateFlow<List<MerchantSpendRow>>(emptyList())
        val recurringFlow = MutableStateFlow<List<RecurringItemRow>>(emptyList())
        val utilizationFlow = MutableStateFlow<List<CreditUtilizationRow>>(emptyList())
        val interestFlow = MutableStateFlow<List<InterestIncomeRow>>(emptyList())
        val periodComparisonFlow = MutableStateFlow<List<CategoryPeriodComparisonRow>>(emptyList())

        var lastCashflowFrom: Long? = null
        var lastCashflowTo: Long? = null

        override fun observeMonthlyCashflow(fromDate: Long, toDate: Long): Flow<List<MonthlyCashflowRow>> {
            lastCashflowFrom = fromDate
            lastCashflowTo = toDate
            return cashflowFlow
        }

        override fun observeCategoryBreakdown(fromDate: Long, toDate: Long): Flow<List<CategorySpendRow>> =
            categoryFlow

        override fun observeMerchantSpending(fromDate: Long, toDate: Long, limit: Int): Flow<List<MerchantSpendRow>> =
            merchantFlow

        override fun observeRecurringItems(fromDate: Long, limit: Int): Flow<List<RecurringItemRow>> =
            recurringFlow

        override fun observeCreditUtilization(): Flow<List<CreditUtilizationRow>> =
            utilizationFlow

        override fun observeInterestIncome(fromDate: Long, toDate: Long): Flow<List<InterestIncomeRow>> =
            interestFlow

        override fun observeCategoryPeriodComparison(
            currentFrom: Long,
            currentTo: Long,
            previousFrom: Long,
            previousTo: Long,
        ): Flow<List<CategoryPeriodComparisonRow>> = periodComparisonFlow
    }
}
