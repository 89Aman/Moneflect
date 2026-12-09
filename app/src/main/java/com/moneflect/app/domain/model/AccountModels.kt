package com.moneflect.app.domain.model

import java.time.Instant
import java.time.LocalDate

enum class AccountType {
    BANK_SAVINGS,
    BANK_CURRENT,
    CASH,
    FIXED_DEPOSIT,
    CREDIT_CARD,
    MANUAL_DEBT;

    val isBankAccount: Boolean
        get() = this == BANK_SAVINGS || this == BANK_CURRENT

    val isAsset: Boolean
        get() = this == BANK_SAVINGS || this == BANK_CURRENT || this == CASH || this == FIXED_DEPOSIT

    val isLiability: Boolean
        get() = this == CREDIT_CARD || this == MANUAL_DEBT
}

enum class BalanceConfidence {
    CONFIRMED,
    STATEMENT_BASED,
    ESTIMATED,
}

enum class BalanceSource {
    USER_CONFIRMED,
    BANK_STATEMENT,
    CARD_STATEMENT,
    LEDGER_CALCULATED,
    IMPORTED_ESTIMATE,
}

enum class MismatchSeverity {
    NONE,
    MINOR,
    SIGNIFICANT,
}

data class BalanceSnapshot(
    val accountId: String,
    val accountType: AccountType,
    val balance: Money,
    val confidence: BalanceConfidence,
    val source: BalanceSource,
    val asOf: Instant,
)

data class AccountBalanceInput(
    val accountId: String,
    val accountType: AccountType,
    val openingBalance: Money,
    val openingBalanceDate: LocalDate,
    val ledgerBalance: Money,
    val ledgerUpdatedAt: Instant,
    val lastConfirmedBalance: Money? = null,
    val lastConfirmedAt: Instant? = null,
    val statementBalance: Money? = null,
    val statementAsOf: Instant? = null,
)

data class LedgerMismatch(
    val accountId: String,
    val ledgerBalance: Money,
    val statementBalance: Money,
    val discrepancy: Money,
    val statementAsOf: Instant,
    val ledgerAsOf: Instant,
    val severity: MismatchSeverity,
    val requiresReview: Boolean,
)

data class BalanceEvaluationResult(
    val snapshot: BalanceSnapshot,
    val mismatch: LedgerMismatch?,
)
