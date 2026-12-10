package com.moneflect.app.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CardStatementStatuses
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.FixedDepositRepository
import com.moneflect.app.data.repository.InsightsRepository
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.domain.engine.NetWorthCalculator
import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.domain.model.BalanceSnapshot
import com.moneflect.app.domain.model.BalanceSource
import com.moneflect.app.domain.model.Money
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val creditCardRepository: CreditCardRepository,
    private val fixedDepositRepository: FixedDepositRepository,
    private val insightsRepository: InsightsRepository,
    private val netWorthCalculator: NetWorthCalculator = NetWorthCalculator(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    private val selectedPeriodFlow = MutableStateFlow(HomePeriod.THIS_MONTH)

    private val nowMillis: Long
        get() = clockMs()

    private fun currentMonthRange(): Pair<Long, Long> = periodBounds(HomePeriod.THIS_MONTH)
    private fun lastMonthRange(): Pair<Long, Long> = periodBounds(HomePeriod.LAST_MONTH)
    private fun upcomingRange(): Pair<Long, Long> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val startOfToday = today
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
        val thirtyDaysLater = today
            .plusDays(30)
            .atTime(23, 59, 59)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        return startOfToday to thirtyDaysLater
    }

    private data class PortfolioSlice(
        val netWorth: HomeNetWorthUi,
        val accounts: List<HomeAccountSnapshotUi>,
        val cards: List<HomeCreditCardSnapshotUi>,
        val accountNameMap: Map<String, String>,
        val cardNameMap: Map<String, String>,
        val cardCurrencyMap: Map<String, String>,
    )

    private val portfolioFlow: Flow<PortfolioSlice> = combine(
        accountRepository.observeActiveAccounts(),
        accountRepository.observeAllAccounts(),
        creditCardRepository.observeActiveCards(),
        fixedDepositRepository.observeActiveDeposits(),
    ) { accounts, allAccounts, cards, deposits ->
        val snapshots = buildBalanceSnapshots(accounts, cards, deposits)
        val breakdown = netWorthCalculator.calculate(snapshots)

        val netWorthUi = HomeNetWorthUi(
            netWorthMinor = breakdown.netWorth.minorUnits,
            totalAssetsMinor = breakdown.totalAssets.minorUnits,
            totalLiabilitiesMinor = breakdown.totalLiabilities.minorUnits,
            bankAssetsMinor = breakdown.bankAssets.minorUnits,
            cashAssetsMinor = breakdown.cashAssets.minorUnits,
            fixedDepositAssetsMinor = breakdown.fixedDepositAssets.minorUnits,
            creditCardLiabilitiesMinor = breakdown.creditCardLiabilities.minorUnits,
            manualDebtLiabilitiesMinor = breakdown.manualDebtLiabilities.minorUnits,
            confidence = breakdown.confidence,
            lastUpdatedAt = breakdown.latestSnapshotAt?.toEpochMilli(),
        )

        val accountSnapshots = accounts.map { acct ->
            HomeAccountSnapshotUi(
                id = acct.id,
                nickname = acct.nickname,
                bankOrProvider = acct.bankOrProvider,
                accountType = acct.accountType,
                maskedIdentifier = acct.maskedIdentifier,
                balanceMinor = acct.effectiveBalanceMinor(),
                currency = acct.currency,
                confidence = acct.balanceConfidence,
            )
        }

        val cardSnapshots = cards.map { card ->
            val util = if (card.creditLimitMinor > 0L) {
                (card.currentOutstandingMinor.toDouble() * 100.0) / card.creditLimitMinor.toDouble()
            } else {
                0.0
            }
            HomeCreditCardSnapshotUi(
                id = card.id,
                issuer = card.issuer,
                nickname = card.nickname,
                maskedIdentifier = card.maskedIdentifier,
                outstandingMinor = card.currentOutstandingMinor,
                creditLimitMinor = card.creditLimitMinor,
                utilizationPercent = util,
                currency = card.currency,
            )
        }

        PortfolioSlice(
            netWorth = netWorthUi,
            accounts = accountSnapshots,
            cards = cardSnapshots,
            accountNameMap = allAccounts.associate { it.id to it.nickname },
            cardNameMap = cards.associate { it.id to it.nickname },
            cardCurrencyMap = cards.associate { it.id to it.currency },
        )
    }

    private val cashflowFlow: Flow<HomeCashflowUi> = selectedPeriodFlow.flatMapLatest { period ->
        val (from, to) = periodBounds(period)
        combine(
            transactionRepository.observePeriodIncomeMinor(from, to),
            transactionRepository.observePeriodNetExpenseMinor(from, to),
        ) { income, expense ->
            HomeCashflowUi(
                period = period,
                moneyInMinor = income,
                moneyOutMinor = expense,
                netFlowMinor = income - expense,
            )
        }
    }

    private val ledgerPreviewFlow = combine(
        transactionRepository.observeRecent(limit = 6),
        transactionRepository.observeAwaitingReview(),
    ) { recent, awaiting ->
        recent to awaiting.size
    }

    private val upcomingFlow: Flow<Pair<List<CardStatementEntity>, List<FixedDepositEntity>>> = flow {
        val range = upcomingRange()
        emitAll(
            combine(
                creditCardRepository.observeUpcomingStatements(range.first, range.second),
                fixedDepositRepository.observeUpcomingMaturities(range.first, range.second),
            ) { statements, deposits ->
                statements to deposits
            }
        )
    }

    private val insightFlow: Flow<HomeInsightUi?> = flow {
        val currentRange = currentMonthRange()
        val prevRange = lastMonthRange()
        emitAll(
            combine(
                insightsRepository.observeExplainableSpendingAlerts(
                    currentFrom = currentRange.first,
                    currentTo = currentRange.second,
                    previousFrom = prevRange.first,
                    previousTo = prevRange.second,
                ),
                insightsRepository.observeCategoryBreakdown(
                    fromDate = currentRange.first,
                    toDate = currentRange.second,
                ),
            ) { alerts, categories ->
        val topAlert = alerts.maxByOrNull { it.percentChange }
        if (topAlert != null) {
            HomeInsightUi(
                headline = "${topAlert.categoryName} spend rose ${kotlin.math.round(topAlert.percentChange).toInt()}%",
                detail = topAlert.explanation,
                isAlert = true,
                highlightAmountMinor = topAlert.currentPeriodMinor,
            )
        } else {
            val topCategory = categories.firstOrNull()
            if (topCategory != null) {
                HomeInsightUi(
                    headline = "Top category: ${topCategory.categoryName}",
                    detail = "Across ${topCategory.transactionCount} transaction${if (topCategory.transactionCount == 1) "" else "s"} this month.",
                    isAlert = false,
                    highlightAmountMinor = topCategory.totalAmountMinor,
                )
            } else {
                null
            }
        }
            }
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        portfolioFlow,
        cashflowFlow,
        ledgerPreviewFlow,
        upcomingFlow,
        insightFlow,
    ) { portfolio, cashflow, ledgerPreview, upcoming, insight ->
        val (recentEntities, awaitingCount) = ledgerPreview
        val (statements, deposits) = upcoming

        val recentUi = recentEntities.map { tx ->
            HomeRecentTransactionUi(
                id = tx.id,
                merchantOrDescription = tx.merchantOrDescription,
                accountName = portfolio.accountNameMap[tx.accountId] ?: "Account",
                transactionType = tx.transactionType,
                direction = tx.direction,
                amountMinor = tx.amountMinor,
                currency = tx.currency,
                transactionDate = tx.transactionDate,
                needsReview = tx.categorizationState == CategorizationStates.NEEDS_REVIEW,
            )
        }

        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val upcomingBills = statements
            .filter { it.status != CardStatementStatuses.PAID }
            .map { stmt ->
                val dueLocal = Instant.ofEpochMilli(stmt.dueDate).atZone(zoneId).toLocalDate()
                val days = ChronoUnit.DAYS.between(today, dueLocal).toInt()
                val remainingMinor = (stmt.statementBalanceMinor - stmt.paidAmountMinor).coerceAtLeast(0L)
                HomeUpcomingItemUi(
                    id = "stmt_${stmt.id}",
                    kind = UpcomingKind.CREDIT_CARD_BILL,
                    title = portfolio.cardNameMap[stmt.creditCardId] ?: "Credit Card Bill",
                    subtitle = if (stmt.paidAmountMinor > 0L) "Remaining due" else "Statement bill due",
                    amountMinor = remainingMinor,
                    currency = portfolio.cardCurrencyMap[stmt.creditCardId] ?: "INR",
                    dueDateMillis = stmt.dueDate,
                    daysRemaining = days,
                    statusLabel = when {
                        days < 0 -> "Overdue"
                        days == 0 -> "Due today"
                        days == 1 -> "Due tomorrow"
                        else -> "In $days days"
                    },
                )
            }

        val upcomingFds = deposits.map { fd ->
            val matLocal = Instant.ofEpochMilli(fd.maturityDate).atZone(zoneId).toLocalDate()
            val days = ChronoUnit.DAYS.between(today, matLocal).toInt()
            HomeUpcomingItemUi(
                id = "fd_${fd.id}",
                kind = UpcomingKind.FD_MATURITY,
                title = fd.nickname?.takeIf { it.isNotBlank() } ?: "${fd.bankOrProvider} FD",
                subtitle = "Fixed deposit maturity",
                amountMinor = fd.expectedMaturityValueMinor,
                currency = fd.currency,
                dueDateMillis = fd.maturityDate,
                daysRemaining = days,
                statusLabel = when {
                    days <= 0 -> "Matures today"
                    days == 1 -> "Matures tomorrow"
                    else -> "In $days days"
                },
            )
        }

        val sortedUpcoming = (upcomingBills + upcomingFds).sortedBy { it.dueDateMillis }

        HomeUiState(
            isLoading = false,
            netWorth = portfolio.netWorth,
            selectedPeriod = cashflow.period,
            cashflow = cashflow,
            awaitingReviewCount = awaitingCount,
            recentTransactions = recentUi,
            accountSnapshots = portfolio.accounts,
            creditCardSnapshots = portfolio.cards,
            upcomingItems = sortedUpcoming,
            insight = insight,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(),
    )

    fun selectPeriod(period: HomePeriod) {
        selectedPeriodFlow.value = period
    }

    private fun periodBounds(period: HomePeriod): Pair<Long, Long> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        return when (period) {
            HomePeriod.THIS_MONTH -> {
                val start = today.withDayOfMonth(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = today.atTime(23, 59, 59, 999_000_000).atZone(zoneId).toInstant().toEpochMilli()
                start to end
            }
            HomePeriod.LAST_MONTH -> {
                val lastMonth = today.minusMonths(1)
                val start = lastMonth.withDayOfMonth(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = lastMonth.withDayOfMonth(lastMonth.lengthOfMonth())
                    .atTime(23, 59, 59, 999_000_000)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                start to end
            }
            HomePeriod.LAST_90_DAYS -> {
                val start = today.minusDays(89).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = today.atTime(23, 59, 59, 999_000_000).atZone(zoneId).toInstant().toEpochMilli()
                start to end
            }
        }
    }

    private fun buildBalanceSnapshots(
        accounts: List<AccountEntity>,
        cards: List<CreditCardEntity>,
        deposits: List<FixedDepositEntity>,
    ): List<BalanceSnapshot> {
        val accountSnapshots = accounts.map { acct ->
            BalanceSnapshot(
                accountId = acct.id,
                accountType = mapAccountType(acct.accountType),
                balance = Money.ofMinor(acct.effectiveBalanceMinor(), acct.currency),
                confidence = mapConfidence(acct.balanceConfidence),
                source = mapBalanceSource(acct.balanceSource),
                asOf = Instant.ofEpochMilli(acct.lastSyncedAt ?: acct.updatedAt),
            )
        }
        val cardSnapshots = cards.map { card ->
            BalanceSnapshot(
                accountId = "cc_${card.id}",
                accountType = AccountType.CREDIT_CARD,
                balance = Money.ofMinor(card.currentOutstandingMinor, card.currency),
                confidence = mapConfidence(card.balanceConfidence),
                source = BalanceSource.CARD_STATEMENT,
                asOf = Instant.ofEpochMilli(card.lastUpdatedAt),
            )
        }
        val fdSnapshots = deposits.map { fd ->
            BalanceSnapshot(
                accountId = "fd_${fd.id}",
                accountType = AccountType.FIXED_DEPOSIT,
                balance = Money.ofMinor(fd.principalMinor, fd.currency),
                confidence = BalanceConfidence.CONFIRMED,
                source = BalanceSource.USER_CONFIRMED,
                asOf = Instant.ofEpochMilli(fd.updatedAt),
            )
        }
        return accountSnapshots + cardSnapshots + fdSnapshots
    }

    private fun AccountEntity.effectiveBalanceMinor(): Long =
        confirmedBalanceMinor ?: calculatedBalanceMinor

    private fun mapAccountType(type: String): AccountType = when (type) {
        AccountTypes.BANK_SAVINGS -> AccountType.BANK_SAVINGS
        AccountTypes.BANK_CURRENT -> AccountType.BANK_CURRENT
        AccountTypes.CASH, AccountTypes.WALLET -> AccountType.CASH
        AccountTypes.MANUAL_DEBT -> AccountType.MANUAL_DEBT
        else -> AccountType.BANK_SAVINGS
    }

    private fun mapConfidence(level: String): BalanceConfidence = when (level.uppercase()) {
        BalanceConfidenceLevel.CONFIRMED -> BalanceConfidence.CONFIRMED
        BalanceConfidenceLevel.STATEMENT_BASED -> BalanceConfidence.STATEMENT_BASED
        else -> BalanceConfidence.ESTIMATED
    }

    private fun mapBalanceSource(source: String): BalanceSource = when (source.uppercase()) {
        "USER_CONFIRMED" -> BalanceSource.USER_CONFIRMED
        "BANK_STATEMENT" -> BalanceSource.BANK_STATEMENT
        "CARD_STATEMENT" -> BalanceSource.CARD_STATEMENT
        "IMPORTED_ESTIMATE" -> BalanceSource.IMPORTED_ESTIMATE
        else -> BalanceSource.LEDGER_CALCULATED
    }
}
