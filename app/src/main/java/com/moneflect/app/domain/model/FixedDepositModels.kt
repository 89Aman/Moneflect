package com.moneflect.app.domain.model

import java.math.BigDecimal
import java.time.LocalDate

enum class CompoundingFrequency(val periodsPerYear: Int) {
    MONTHLY(12),
    QUARTERLY(4),
    HALF_YEARLY(2),
    ANNUALLY(1),
    SIMPLE(0),
}

enum class FdPayoutType {
    /** Interest compounds and is paid out together with principal at maturity. */
    CUMULATIVE,

    /** Interest is paid periodically; maturity returns only the principal. */
    NON_CUMULATIVE,
}

data class FixedDepositSpec(
    val fdId: String,
    val principal: Money,
    val annualInterestRatePercent: BigDecimal,
    val startDate: LocalDate,
    val maturityDate: LocalDate,
    val compounding: CompoundingFrequency = CompoundingFrequency.QUARTERLY,
    val payoutType: FdPayoutType = FdPayoutType.CUMULATIVE,
    val sourceBankAccountId: String,
    val receivingBankAccountId: String = sourceBankAccountId,
) {
    init {
        require(fdId.isNotBlank()) { "FD id must not be blank" }
        require(principal.isPositive) { "FD principal must be strictly positive" }
        require(annualInterestRatePercent >= BigDecimal.ZERO) {
            "Interest rate cannot be negative"
        }
        require(!maturityDate.isBefore(startDate)) {
            "Maturity date ($maturityDate) cannot precede start date ($startDate)"
        }
        require(sourceBankAccountId.isNotBlank()) { "Source bank account id must not be blank" }
        require(receivingBankAccountId.isNotBlank()) { "Receiving bank account id must not be blank" }
    }
}

data class FixedDepositProjection(
    val fdId: String,
    val principal: Money,
    val totalInterestEarned: Money,
    val maturityPayout: Money,
    val totalValue: Money,
    val tenureDays: Long,
)

data class FixedDepositMaturityResult(
    val fdId: String,
    val principalReturnTransaction: LedgerTransaction,
    val interestIncomeTransaction: LedgerTransaction?,
    val accountingEffects: List<AccountingEffect>,
)
