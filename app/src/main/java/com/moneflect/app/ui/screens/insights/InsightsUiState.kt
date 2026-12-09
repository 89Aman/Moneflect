package com.moneflect.app.ui.screens.insights

import androidx.compose.runtime.Immutable

enum class InsightsPeriod(
    val label: String,
    val monthsCount: Int,
) {
    THREE_MONTHS("3M", 3),
    SIX_MONTHS("6M", 6),
    TWELVE_MONTHS("12M", 12),
}

enum class UtilizationStatus(val label: String) {
    HEALTHY("Healthy"),
    MODERATE("Moderate"),
    HIGH("High"),
}

@Immutable
data class MonthlyCashflowPoint(
    val yearMonth: String,
    val shortLabel: String,
    val incomeMinor: Long,
    val expenseMinor: Long,
    val netMinor: Long,
)

@Immutable
data class CategoryBreakdownItem(
    val categoryId: String?,
    val categoryName: String,
    val amountMinor: Long,
    val transactionCount: Int,
    val sharePercent: Float,
)

@Immutable
data class MerchantSpendItem(
    val merchantName: String,
    val amountMinor: Long,
    val transactionCount: Int,
    val lastTransactionDate: Long,
    val sharePercent: Float,
)

@Immutable
data class RecurringSpendItem(
    val merchantName: String,
    val averageAmountMinor: Long,
    val occurrenceCount: Int,
    val lastTransactionDate: Long,
)

@Immutable
data class CreditUtilizationItem(
    val creditCardId: String,
    val nickname: String,
    val creditLimitMinor: Long,
    val currentOutstandingMinor: Long,
    val utilizationPercent: Double,
    val status: UtilizationStatus,
)

@Immutable
data class InterestIncomePoint(
    val yearMonth: String,
    val shortLabel: String,
    val interestMinor: Long,
)

@Immutable
data class SpendingAlertItem(
    val categoryId: String?,
    val categoryName: String,
    val currentPeriodMinor: Long,
    val previousPeriodMinor: Long,
    val percentChange: Double,
    val transactionCount: Int,
    val explanation: String,
)

@Immutable
data class InsightsUiState(
    val selectedPeriod: InsightsPeriod = InsightsPeriod.SIX_MONTHS,
    val isLoading: Boolean = true,
    val monthlyCashflow: List<MonthlyCashflowPoint> = emptyList(),
    val totalIncomeMinor: Long = 0L,
    val totalExpenseMinor: Long = 0L,
    val netSavingsMinor: Long = 0L,
    val savingsRatePercent: Double? = null,
    val categoryBreakdown: List<CategoryBreakdownItem> = emptyList(),
    val totalCategorizedExpenseMinor: Long = 0L,
    val topMerchants: List<MerchantSpendItem> = emptyList(),
    val recurringItems: List<RecurringSpendItem> = emptyList(),
    val estimatedMonthlyRecurringMinor: Long = 0L,
    val creditUtilization: List<CreditUtilizationItem> = emptyList(),
    val totalCreditLimitMinor: Long = 0L,
    val totalCreditOutstandingMinor: Long = 0L,
    val overallUtilizationPercent: Double = 0.0,
    val overallUtilizationStatus: UtilizationStatus = UtilizationStatus.HEALTHY,
    val interestIncome: List<InterestIncomePoint> = emptyList(),
    val totalInterestIncomeMinor: Long = 0L,
    val spendingAlerts: List<SpendingAlertItem> = emptyList(),
) {
    val hasAnyData: Boolean
        get() = monthlyCashflow.isNotEmpty() ||
            categoryBreakdown.isNotEmpty() ||
            topMerchants.isNotEmpty() ||
            recurringItems.isNotEmpty() ||
            creditUtilization.isNotEmpty() ||
            interestIncome.isNotEmpty() ||
            spendingAlerts.isNotEmpty()
}
