package com.moneflect.app.domain.engine

import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.domain.model.BalanceSnapshot
import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.NetWorthBreakdown

/**
 * Computes Net Worth = Total Assets - Total Liabilities across all account balance snapshots.
 *
 * Assets: verified bank balances, tracked cash, fixed deposits.
 * Liabilities: credit card outstanding and manually tracked debts.
 */
class NetWorthCalculator {

    fun calculate(
        snapshots: List<BalanceSnapshot>,
        currencyCode: String = Money.DEFAULT_CURRENCY,
    ): NetWorthBreakdown {
        val zero = Money.zero(currencyCode)
        var bankAssets = zero
        var cashAssets = zero
        var fixedDepositAssets = zero
        var creditCardLiabilities = zero
        var manualDebtLiabilities = zero

        for (snapshot in snapshots) {
            require(snapshot.balance.currencyCode == currencyCode) {
                "Snapshot for ${snapshot.accountId} uses ${snapshot.balance.currencyCode}, expected $currencyCode"
            }
            when (snapshot.accountType) {
                AccountType.BANK_SAVINGS,
                AccountType.BANK_CURRENT,
                -> bankAssets += snapshot.balance

                AccountType.CASH -> cashAssets += snapshot.balance
                AccountType.FIXED_DEPOSIT -> fixedDepositAssets += snapshot.balance
                AccountType.CREDIT_CARD -> creditCardLiabilities += snapshot.balance
                AccountType.MANUAL_DEBT -> manualDebtLiabilities += snapshot.balance
            }
        }

        val totalAssets = bankAssets + cashAssets + fixedDepositAssets
        val totalLiabilities = creditCardLiabilities + manualDebtLiabilities
        val netWorth = totalAssets - totalLiabilities

        val confidence = deriveOverallConfidence(snapshots)
        val oldestSnapshotAt = snapshots.minOfOrNull { it.asOf }
        val latestSnapshotAt = snapshots.maxOfOrNull { it.asOf }

        return NetWorthBreakdown(
            bankAssets = bankAssets,
            cashAssets = cashAssets,
            fixedDepositAssets = fixedDepositAssets,
            totalAssets = totalAssets,
            creditCardLiabilities = creditCardLiabilities,
            manualDebtLiabilities = manualDebtLiabilities,
            totalLiabilities = totalLiabilities,
            netWorth = netWorth,
            confidence = confidence,
            oldestSnapshotAt = oldestSnapshotAt,
            latestSnapshotAt = latestSnapshotAt,
        )
    }

    private fun deriveOverallConfidence(snapshots: List<BalanceSnapshot>): BalanceConfidence {
        if (snapshots.isEmpty()) return BalanceConfidence.ESTIMATED
        return when {
            snapshots.any { it.confidence == BalanceConfidence.ESTIMATED } ->
                BalanceConfidence.ESTIMATED
            snapshots.any { it.confidence == BalanceConfidence.STATEMENT_BASED } ->
                BalanceConfidence.STATEMENT_BASED
            else -> BalanceConfidence.CONFIRMED
        }
    }
}
