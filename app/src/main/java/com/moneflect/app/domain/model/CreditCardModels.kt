package com.moneflect.app.domain.model

import java.math.BigDecimal
import java.time.LocalDate

enum class StatementPaymentStatus {
    UNPAID,
    PARTIALLY_PAID,
    PAID,
    OVERPAID,
}

data class CreditCardRecord(
    val cardId: String,
    val creditLimit: Money,
    val currentOutstanding: Money,
) {
    init {
        require(cardId.isNotBlank()) { "Card id must not be blank" }
        require(!creditLimit.isNegative) { "Credit limit cannot be negative" }
        require(creditLimit.currencyCode == currentOutstanding.currencyCode) {
            "Credit limit and outstanding currency must match"
        }
    }
}

data class CreditCardStatement(
    val statementId: String,
    val cardId: String,
    val statementDate: LocalDate,
    val dueDate: LocalDate,
    val statementBalance: Money,
    val minimumDue: Money,
) {
    init {
        require(statementId.isNotBlank()) { "Statement id must not be blank" }
        require(cardId.isNotBlank()) { "Card id must not be blank" }
        require(!statementBalance.isNegative) { "Statement balance cannot be negative" }
        require(!minimumDue.isNegative) { "Minimum due cannot be negative" }
        require(minimumDue <= statementBalance) { "Minimum due cannot exceed statement balance" }
    }
}

data class CreditCardRepayment(
    val paymentId: String,
    val cardId: String,
    val sourceAccountId: String,
    val amount: Money,
    val paymentDate: LocalDate,
    val linkedStatementId: String? = null,
    val isConfirmed: Boolean = true,
) {
    init {
        require(paymentId.isNotBlank()) { "Payment id must not be blank" }
        require(cardId.isNotBlank()) { "Card id must not be blank" }
        require(sourceAccountId.isNotBlank()) { "Source account id must not be blank" }
        require(amount.isPositive) { "Repayment amount must be strictly positive" }
    }
}

data class CreditCardStatementStatus(
    val statementId: String,
    val statementBalance: Money,
    val minimumDue: Money,
    val totalPaid: Money,
    val remainingBalance: Money,
    val overpayment: Money,
    val status: StatementPaymentStatus,
    val isMinimumDueMet: Boolean,
    val isFullyPaid: Boolean,
)

data class CreditCardSummary(
    val cardId: String,
    val creditLimit: Money,
    val currentOutstanding: Money,
    val availableCredit: Money,
    val utilizationPercent: BigDecimal,
)
