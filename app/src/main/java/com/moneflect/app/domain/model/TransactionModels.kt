package com.moneflect.app.domain.model

import java.time.LocalDate

enum class TransactionDirection {
    DEBIT,
    CREDIT,
}

enum class TransactionType {
    /** Bank or UPI debit to an external merchant. */
    EXPENSE,

    /** Salary or other external incoming payment. */
    INCOME,

    /** Transfer between two accounts owned by the user. */
    INTERNAL_TRANSFER,

    /** Purchase made on a credit card (expense + card liability increase). */
    CREDIT_CARD_PURCHASE,

    /** Repayment of a credit card bill (liability settlement, never a second expense). */
    CREDIT_CARD_PAYMENT,

    /** Refund or reversal that adjusts or reverses an original expense. */
    REFUND,

    /** Principal moved from a bank account into a fixed deposit asset. */
    FD_DEPOSIT,

    /** Principal returned from a matured fixed deposit to a bank account. */
    FD_MATURITY_PRINCIPAL,

    /** Interest credited from a fixed deposit (interest income). */
    FD_INTEREST,

    /** Cash withdrawal transferring value from bank to tracked cash. */
    CASH_WITHDRAWAL,

    /** Bank fee, charge, or GST linked to an account. */
    BANK_FEE,
}

data class LedgerTransaction(
    val id: String,
    val accountId: String,
    val accountType: AccountType,
    val type: TransactionType,
    val direction: TransactionDirection,
    val amount: Money,
    val date: LocalDate,
    val merchantOrDescription: String,
    val counterAccountId: String? = null,
    val counterAccountType: AccountType? = null,
    val linkedTransactionId: String? = null,
    val linkedStatementId: String? = null,
    val categoryId: String? = null,
    val isDeleted: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Transaction id must not be blank" }
        require(accountId.isNotBlank()) { "Account id must not be blank" }
        require(amount.isPositive) { "Transaction amount must be strictly positive, got $amount" }
    }
}

/**
 * Signed balance change applied to a single account.
 * For asset accounts, positive increases the asset balance and negative decreases it.
 * For liability accounts (e.g. credit cards), positive increases outstanding liability
 * and negative reduces outstanding liability.
 */
data class AccountDelta(
    val accountId: String,
    val accountType: AccountType,
    val delta: Money,
)

data class AccountingEffect(
    val transactionId: String,
    val transactionType: TransactionType,
    val expenseDelta: Money,
    val incomeDelta: Money,
    val interestIncomeDelta: Money,
    val accountDeltas: List<AccountDelta>,
    val isInternalMovement: Boolean,
    val adjustsExpenseTransactionId: String? = null,
    val notes: String = "",
)

data class PeriodSummary(
    val totalIncome: Money,
    val interestIncome: Money,
    val totalExpenses: Money,
    val totalRefunds: Money,
    val netCashFlow: Money,
    val internalTransferVolume: Money,
    val creditCardSettlementVolume: Money,
    val accountBalanceDeltas: Map<String, Money>,
)
