package com.moneflect.app.ui.screens.home

import com.moneflect.app.domain.model.BalanceConfidence

enum class HomePeriod(val label: String) {
    THIS_MONTH("This Month"),
    LAST_MONTH("Last Month"),
    LAST_90_DAYS("90 Days"),
}

enum class UpcomingKind {
    CREDIT_CARD_BILL,
    FD_MATURITY,
}

data class HomeNetWorthUi(
    val netWorthMinor: Long = 0L,
    val totalAssetsMinor: Long = 0L,
    val totalLiabilitiesMinor: Long = 0L,
    val bankAssetsMinor: Long = 0L,
    val cashAssetsMinor: Long = 0L,
    val fixedDepositAssetsMinor: Long = 0L,
    val creditCardLiabilitiesMinor: Long = 0L,
    val manualDebtLiabilitiesMinor: Long = 0L,
    val confidence: BalanceConfidence = BalanceConfidence.ESTIMATED,
    val lastUpdatedAt: Long? = null,
    val currency: String = "INR",
)

data class HomeCashflowUi(
    val period: HomePeriod = HomePeriod.THIS_MONTH,
    val moneyInMinor: Long = 0L,
    val moneyOutMinor: Long = 0L,
    val netFlowMinor: Long = 0L,
    val currency: String = "INR",
)

data class HomeRecentTransactionUi(
    val id: String,
    val merchantOrDescription: String,
    val accountName: String,
    val transactionType: String,
    val direction: String,
    val amountMinor: Long,
    val currency: String,
    val transactionDate: Long,
    val needsReview: Boolean,
)

data class HomeAccountSnapshotUi(
    val id: String,
    val nickname: String,
    val bankOrProvider: String,
    val accountType: String,
    val maskedIdentifier: String?,
    val balanceMinor: Long,
    val currency: String,
    val confidence: String,
)

data class HomeCreditCardSnapshotUi(
    val id: String,
    val issuer: String,
    val nickname: String,
    val maskedIdentifier: String?,
    val outstandingMinor: Long,
    val creditLimitMinor: Long,
    val utilizationPercent: Double,
    val currency: String,
)

data class HomeUpcomingItemUi(
    val id: String,
    val kind: UpcomingKind,
    val title: String,
    val subtitle: String,
    val amountMinor: Long,
    val currency: String,
    val dueDateMillis: Long,
    val daysRemaining: Int,
    val statusLabel: String,
)

data class HomeInsightUi(
    val headline: String,
    val detail: String,
    val isAlert: Boolean,
    val highlightAmountMinor: Long? = null,
    val currency: String = "INR",
)

data class HomeUiState(
    val isLoading: Boolean = true,
    val netWorth: HomeNetWorthUi = HomeNetWorthUi(),
    val selectedPeriod: HomePeriod = HomePeriod.THIS_MONTH,
    val cashflow: HomeCashflowUi = HomeCashflowUi(),
    val awaitingReviewCount: Int = 0,
    val recentTransactions: List<HomeRecentTransactionUi> = emptyList(),
    val accountSnapshots: List<HomeAccountSnapshotUi> = emptyList(),
    val creditCardSnapshots: List<HomeCreditCardSnapshotUi> = emptyList(),
    val upcomingItems: List<HomeUpcomingItemUi> = emptyList(),
    val insight: HomeInsightUi? = null,
)
