package com.moneflect.app.domain.engine

import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.CompoundingFrequency
import com.moneflect.app.domain.model.FdPayoutType
import com.moneflect.app.domain.model.FixedDepositMaturityResult
import com.moneflect.app.domain.model.FixedDepositProjection
import com.moneflect.app.domain.model.FixedDepositSpec
import com.moneflect.app.domain.model.LedgerTransaction
import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.TransactionDirection
import com.moneflect.app.domain.model.TransactionType
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/**
 * Pure Kotlin Fixed Deposit calculator and ledger transaction generator.
 *
 * Ensures:
 * - FD deposit is recorded as an asset transfer (bank -> FD), never spending.
 * - FD maturity splits principal return (asset movement, not income) from interest income.
 */
class FixedDepositCalculator {

    fun projectMaturity(spec: FixedDepositSpec): FixedDepositProjection {
        val tenureDays = ChronoUnit.DAYS.between(spec.startDate, spec.maturityDate)
        val currency = spec.principal.currencyCode

        if (tenureDays == 0L || spec.annualInterestRatePercent.compareTo(BigDecimal.ZERO) == 0) {
            val zero = Money.zero(currency)
            return FixedDepositProjection(
                fdId = spec.fdId,
                principal = spec.principal,
                totalInterestEarned = zero,
                maturityPayout = spec.principal,
                totalValue = spec.principal,
                tenureDays = tenureDays,
            )
        }

        val principalMajor = spec.principal.toMajorBigDecimal()
        val rateDecimal = spec.annualInterestRatePercent
            .divide(ONE_HUNDRED, MathContext.DECIMAL128)
        val years = BigDecimal.valueOf(tenureDays)
            .divide(DAYS_IN_YEAR, MathContext.DECIMAL128)

        val interestMajor = if (
            spec.compounding == CompoundingFrequency.SIMPLE ||
            spec.payoutType == FdPayoutType.NON_CUMULATIVE
        ) {
            principalMajor.multiply(rateDecimal, MathContext.DECIMAL128)
                .multiply(years, MathContext.DECIMAL128)
        } else {
            val n = spec.compounding.periodsPerYear.toDouble()
            val r = rateDecimal.toDouble()
            val t = years.toDouble()
            val compoundFactor = (1.0 + r / n).pow(n * t)
            val maturityMajor = principalMajor.multiply(
                BigDecimal.valueOf(compoundFactor),
                MathContext.DECIMAL128,
            )
            maturityMajor.subtract(principalMajor, MathContext.DECIMAL128)
        }

        val interestMoney = Money.ofMajor(
            interestMajor.setScale(Money.MINOR_UNIT_SCALE, RoundingMode.HALF_UP),
            currency,
        )

        val maturityPayout = when (spec.payoutType) {
            FdPayoutType.CUMULATIVE -> spec.principal + interestMoney
            FdPayoutType.NON_CUMULATIVE -> spec.principal
        }

        return FixedDepositProjection(
            fdId = spec.fdId,
            principal = spec.principal,
            totalInterestEarned = interestMoney,
            maturityPayout = maturityPayout,
            totalValue = spec.principal + interestMoney,
            tenureDays = tenureDays,
        )
    }

    fun createDepositTransaction(
        spec: FixedDepositSpec,
        transactionId: String,
        sourceAccountType: AccountType = AccountType.BANK_SAVINGS,
        description: String = "Fixed Deposit opened (${spec.fdId})",
    ): LedgerTransaction {
        require(sourceAccountType.isBankAccount) {
            "FD deposit source account must be a bank account, got $sourceAccountType"
        }
        return LedgerTransaction(
            id = transactionId,
            accountId = spec.sourceBankAccountId,
            accountType = sourceAccountType,
            type = TransactionType.FD_DEPOSIT,
            direction = TransactionDirection.DEBIT,
            amount = spec.principal,
            date = spec.startDate,
            merchantOrDescription = description,
            counterAccountId = spec.fdId,
            counterAccountType = AccountType.FIXED_DEPOSIT,
        )
    }

    fun createMaturitySettlement(
        spec: FixedDepositSpec,
        actualInterest: Money,
        principalTransactionId: String,
        interestTransactionId: String,
        receivingAccountType: AccountType = AccountType.BANK_SAVINGS,
        accountingEngine: AccountingEngine = AccountingEngine(),
    ): FixedDepositMaturityResult {
        require(!actualInterest.isNegative) {
            "FD interest cannot be negative, got $actualInterest"
        }
        require(receivingAccountType.isBankAccount) {
            "FD receiving account must be a bank account, got $receivingAccountType"
        }
        require(actualInterest.currencyCode == spec.principal.currencyCode) {
            "FD interest currency must match principal currency"
        }

        val principalTx = LedgerTransaction(
            id = principalTransactionId,
            accountId = spec.fdId,
            accountType = AccountType.FIXED_DEPOSIT,
            type = TransactionType.FD_MATURITY_PRINCIPAL,
            direction = TransactionDirection.DEBIT,
            amount = spec.principal,
            date = spec.maturityDate,
            merchantOrDescription = "FD maturity principal (${spec.fdId})",
            counterAccountId = spec.receivingBankAccountId,
            counterAccountType = receivingAccountType,
        )

        val interestTx = if (actualInterest.isPositive) {
            LedgerTransaction(
                id = interestTransactionId,
                accountId = spec.receivingBankAccountId,
                accountType = receivingAccountType,
                type = TransactionType.FD_INTEREST,
                direction = TransactionDirection.CREDIT,
                amount = actualInterest,
                date = spec.maturityDate,
                merchantOrDescription = "FD interest credited (${spec.fdId})",
            )
        } else {
            null
        }

        val effects = buildList {
            add(accountingEngine.evaluate(principalTx))
            if (interestTx != null) {
                add(accountingEngine.evaluate(interestTx))
            }
        }

        return FixedDepositMaturityResult(
            fdId = spec.fdId,
            principalReturnTransaction = principalTx,
            interestIncomeTransaction = interestTx,
            accountingEffects = effects,
        )
    }

    companion object {
        private val ONE_HUNDRED = BigDecimal("100")
        private val DAYS_IN_YEAR = BigDecimal("365")
    }
}
