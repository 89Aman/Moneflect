package com.moneflect.app.ui.screens.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moneflect.app.data.local.dao.CategorySpendRow
import com.moneflect.app.data.local.dao.CreditUtilizationRow
import com.moneflect.app.data.local.dao.InterestIncomeRow
import com.moneflect.app.data.local.dao.MerchantSpendRow
import com.moneflect.app.data.local.dao.MonthlyCashflowRow
import com.moneflect.app.data.local.dao.RecurringItemRow
import com.moneflect.app.data.repository.ExplainableSpendingAlert
import com.moneflect.app.data.repository.InsightsRepository
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

data class InsightsDateWindow(
    val rangeFromMillis: Long,
    val rangeToMillis: Long,
    val currentAlertFromMillis: Long,
    val currentAlertToMillis: Long,
    val previousAlertFromMillis: Long,
    val previousAlertToMillis: Long,
)

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModel(
    private val insightsRepository: InsightsRepository,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    private val _selectedPeriod = MutableStateFlow(InsightsPeriod.SIX_MONTHS)

    val uiState: StateFlow<InsightsUiState> = _selectedPeriod
        .flatMapLatest { period ->
            val window = computeDateWindow(
                nowMillis = clockMillis(),
                period = period,
                zoneId = zoneId,
            )
            val spendingFlow = combine(
                insightsRepository.observeMonthlyCashflow(window.rangeFromMillis, window.rangeToMillis),
                insightsRepository.observeCategoryBreakdown(window.rangeFromMillis, window.rangeToMillis),
                insightsRepository.observeMerchantSpending(
                    fromDate = window.rangeFromMillis,
                    toDate = window.rangeToMillis,
                    limit = TOP_MERCHANTS_LIMIT,
                ),
                insightsRepository.observeRecurringItems(
                    fromDate = window.rangeFromMillis,
                    limit = RECURRING_ITEMS_LIMIT,
                ),
            ) { cashflow, categories, merchants, recurring ->
                SpendingBundle(
                    cashflow = cashflow,
                    categories = categories,
                    merchants = merchants,
                    recurring = recurring,
                )
            }

            val wealthAndAlertsFlow = combine(
                insightsRepository.observeCreditUtilization(),
                insightsRepository.observeInterestIncome(window.rangeFromMillis, window.rangeToMillis),
                insightsRepository.observeExplainableSpendingAlerts(
                    currentFrom = window.currentAlertFromMillis,
                    currentTo = window.currentAlertToMillis,
                    previousFrom = window.previousAlertFromMillis,
                    previousTo = window.previousAlertToMillis,
                ),
            ) { utilization, interest, alerts ->
                WealthAndAlertsBundle(
                    utilization = utilization,
                    interest = interest,
                    alerts = alerts,
                )
            }

            combine(spendingFlow, wealthAndAlertsFlow) { spending, wealthAndAlerts ->
                buildUiState(
                    period = period,
                    cashflowRows = spending.cashflow,
                    categoryRows = spending.categories,
                    merchantRows = spending.merchants,
                    recurringRows = spending.recurring,
                    utilizationRows = wealthAndAlerts.utilization,
                    interestRows = wealthAndAlerts.interest,
                    alertRows = wealthAndAlerts.alerts,
                )
            }
        }
        .catch {
            emit(
                InsightsUiState(
                    selectedPeriod = _selectedPeriod.value,
                    isLoading = false,
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = InsightsUiState(
                selectedPeriod = _selectedPeriod.value,
                isLoading = true,
            ),
        )

    fun selectPeriod(period: InsightsPeriod) {
        _selectedPeriod.value = period
    }

    private data class SpendingBundle(
        val cashflow: List<MonthlyCashflowRow>,
        val categories: List<CategorySpendRow>,
        val merchants: List<MerchantSpendRow>,
        val recurring: List<RecurringItemRow>,
    )

    private data class WealthAndAlertsBundle(
        val utilization: List<CreditUtilizationRow>,
        val interest: List<InterestIncomeRow>,
        val alerts: List<ExplainableSpendingAlert>,
    )

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val TOP_MERCHANTS_LIMIT = 8
        private const val RECURRING_ITEMS_LIMIT = 10
        private const val ALERT_WINDOW_DAYS = 30L
        private val SHORT_MONTH_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

        fun factory(insightsRepository: InsightsRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(InsightsViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    return InsightsViewModel(insightsRepository = insightsRepository) as T
                }
            }

        internal fun computeDateWindow(
            nowMillis: Long,
            period: InsightsPeriod,
            zoneId: ZoneId,
        ): InsightsDateWindow {
            val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
            val endOfTodayMillis = today.plusDays(1)
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli() - 1L

            val startMonth = YearMonth.from(today).minusMonths((period.monthsCount - 1).toLong())
            val rangeFromMillis = startMonth.atDay(1)
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()

            val currentAlertFromMillis = today.minusDays(ALERT_WINDOW_DAYS - 1L)
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()
            val previousAlertToMillis = currentAlertFromMillis - 1L
            val previousAlertFromMillis = today.minusDays(ALERT_WINDOW_DAYS * 2L - 1L)
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()

            return InsightsDateWindow(
                rangeFromMillis = rangeFromMillis,
                rangeToMillis = endOfTodayMillis,
                currentAlertFromMillis = currentAlertFromMillis,
                currentAlertToMillis = endOfTodayMillis,
                previousAlertFromMillis = previousAlertFromMillis,
                previousAlertToMillis = previousAlertToMillis,
            )
        }

        internal fun classifyUtilization(utilizationPercent: Double): UtilizationStatus = when {
            utilizationPercent >= 70.0 -> UtilizationStatus.HIGH
            utilizationPercent >= 30.0 -> UtilizationStatus.MODERATE
            else -> UtilizationStatus.HEALTHY
        }

        internal fun formatShortMonthLabel(yearMonth: String): String = try {
            YearMonth.parse(yearMonth).format(SHORT_MONTH_FORMATTER)
        } catch (_: Throwable) {
            yearMonth.takeLast(2)
        }

        private fun buildUiState(
            period: InsightsPeriod,
            cashflowRows: List<MonthlyCashflowRow>,
            categoryRows: List<CategorySpendRow>,
            merchantRows: List<MerchantSpendRow>,
            recurringRows: List<RecurringItemRow>,
            utilizationRows: List<CreditUtilizationRow>,
            interestRows: List<InterestIncomeRow>,
            alertRows: List<ExplainableSpendingAlert>,
        ): InsightsUiState {
            val cashflowPoints = cashflowRows.map { row ->
                val expense = row.totalExpenseMinor.coerceAtLeast(0L)
                MonthlyCashflowPoint(
                    yearMonth = row.yearMonth,
                    shortLabel = formatShortMonthLabel(row.yearMonth),
                    incomeMinor = row.totalIncomeMinor,
                    expenseMinor = expense,
                    netMinor = row.totalIncomeMinor - expense,
                )
            }
            val totalIncome = cashflowPoints.sumOf { it.incomeMinor }
            val totalExpense = cashflowPoints.sumOf { it.expenseMinor }
            val netSavings = totalIncome - totalExpense
            val savingsRate = if (totalIncome > 0L) {
                (netSavings.toDouble() / totalIncome.toDouble()) * 100.0
            } else {
                null
            }

            val totalCategorySpend = categoryRows.sumOf { it.totalAmountMinor.coerceAtLeast(0L) }
            val categories = categoryRows.map { row ->
                val amount = row.totalAmountMinor.coerceAtLeast(0L)
                val share = if (totalCategorySpend > 0L) {
                    (amount.toFloat() / totalCategorySpend.toFloat()) * 100f
                } else {
                    0f
                }
                CategoryBreakdownItem(
                    categoryId = row.categoryId,
                    categoryName = row.categoryName,
                    amountMinor = amount,
                    transactionCount = row.transactionCount,
                    sharePercent = share,
                )
            }

            val totalMerchantSpend = merchantRows.sumOf { it.totalAmountMinor.coerceAtLeast(0L) }
            val merchants = merchantRows.map { row ->
                val amount = row.totalAmountMinor.coerceAtLeast(0L)
                val share = if (totalMerchantSpend > 0L) {
                    (amount.toFloat() / totalMerchantSpend.toFloat()) * 100f
                } else {
                    0f
                }
                MerchantSpendItem(
                    merchantName = row.merchantName,
                    amountMinor = amount,
                    transactionCount = row.transactionCount,
                    lastTransactionDate = row.lastTransactionDate,
                    sharePercent = share,
                )
            }

            val recurring = recurringRows.map { row ->
                RecurringSpendItem(
                    merchantName = row.merchantName,
                    averageAmountMinor = row.averageAmountMinor,
                    occurrenceCount = row.occurrenceCount,
                    lastTransactionDate = row.lastTransactionDate,
                )
            }
            val estimatedMonthlyRecurring = recurring.sumOf { it.averageAmountMinor.coerceAtLeast(0L) }

            val creditItems = utilizationRows.map { row ->
                CreditUtilizationItem(
                    creditCardId = row.creditCardId,
                    nickname = row.nickname,
                    creditLimitMinor = row.creditLimitMinor,
                    currentOutstandingMinor = row.currentOutstandingMinor,
                    utilizationPercent = row.utilizationPercent,
                    status = classifyUtilization(row.utilizationPercent),
                )
            }
            val totalLimit = creditItems.sumOf { it.creditLimitMinor.coerceAtLeast(0L) }
            val totalOutstanding = creditItems.sumOf { it.currentOutstandingMinor.coerceAtLeast(0L) }
            val overallUtilization = if (totalLimit > 0L) {
                (totalOutstanding.toDouble() / totalLimit.toDouble()) * 100.0
            } else {
                0.0
            }

            val interestPoints = interestRows.map { row ->
                InterestIncomePoint(
                    yearMonth = row.yearMonth,
                    shortLabel = formatShortMonthLabel(row.yearMonth),
                    interestMinor = row.totalInterestMinor,
                )
            }
            val totalInterest = interestPoints.sumOf { it.interestMinor }

            val alerts = alertRows.map { alert ->
                SpendingAlertItem(
                    categoryId = alert.categoryId,
                    categoryName = alert.categoryName,
                    currentPeriodMinor = alert.currentPeriodMinor,
                    previousPeriodMinor = alert.previousPeriodMinor,
                    percentChange = alert.percentChange,
                    transactionCount = alert.transactionCount,
                    explanation = alert.explanation,
                )
            }

            return InsightsUiState(
                selectedPeriod = period,
                isLoading = false,
                monthlyCashflow = cashflowPoints,
                totalIncomeMinor = totalIncome,
                totalExpenseMinor = totalExpense,
                netSavingsMinor = netSavings,
                savingsRatePercent = savingsRate,
                categoryBreakdown = categories,
                totalCategorizedExpenseMinor = totalCategorySpend,
                topMerchants = merchants,
                recurringItems = recurring,
                estimatedMonthlyRecurringMinor = estimatedMonthlyRecurring,
                creditUtilization = creditItems,
                totalCreditLimitMinor = totalLimit,
                totalCreditOutstandingMinor = totalOutstanding,
                overallUtilizationPercent = overallUtilization,
                overallUtilizationStatus = classifyUtilization(overallUtilization),
                interestIncome = interestPoints,
                totalInterestIncomeMinor = totalInterest,
                spendingAlerts = alerts,
            )
        }
    }
}
