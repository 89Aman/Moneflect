package com.moneflect.app.domain.engine

import com.moneflect.app.domain.model.CreditCardRecord
import com.moneflect.app.domain.model.CreditCardRepayment
import com.moneflect.app.domain.model.CreditCardStatement
import com.moneflect.app.domain.model.CreditCardStatementStatus
import com.moneflect.app.domain.model.CreditCardSummary
import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.StatementPaymentStatus
import com.moneflect.app.domain.model.sumMoney
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure Kotlin credit card accounting rules:
 * - Tracks outstanding, available credit, and utilization percentage.
 * - Handles partial repayments by reducing outstanding without marking the statement fully paid.
 * - Derives payment status strictly from confirmed transaction evidence.
 */
class CreditCardAccounting {

    fun summarizeCard(card: CreditCardRecord): CreditCardSummary {
        val positiveOutstanding = card.currentOutstanding.coerceAtLeastZero()
        val availableCredit = (card.creditLimit - positiveOutstanding).coerceAtLeastZero()

        val utilizationPercent = if (card.creditLimit.minorUnits <= 0L || positiveOutstanding.isZero) {
            BigDecimal.ZERO.setScale(UTILIZATION_SCALE, RoundingMode.HALF_UP)
        } else {
            BigDecimal.valueOf(positiveOutstanding.minorUnits)
                .multiply(ONE_HUNDRED)
                .divide(
                    BigDecimal.valueOf(card.creditLimit.minorUnits),
                    UTILIZATION_SCALE,
                    RoundingMode.HALF_UP,
                )
        }

        return CreditCardSummary(
            cardId = card.cardId,
            creditLimit = card.creditLimit,
            currentOutstanding = card.currentOutstanding,
            availableCredit = availableCredit,
            utilizationPercent = utilizationPercent,
        )
    }

    fun evaluateStatementStatus(
        statement: CreditCardStatement,
        repayments: List<CreditCardRepayment>,
    ): CreditCardStatementStatus {
        val currency = statement.statementBalance.currencyCode
        val confirmedLinkedPayments = repayments.filter { repayment ->
            repayment.isConfirmed &&
                repayment.cardId == statement.cardId &&
                repayment.linkedStatementId == statement.statementId
        }

        val totalPaid = confirmedLinkedPayments
            .map { it.amount }
            .sumMoney(currency)

        val remainingBalance = (statement.statementBalance - totalPaid).coerceAtLeastZero()
        val overpayment = (totalPaid - statement.statementBalance).coerceAtLeastZero()

        val status = when {
            statement.statementBalance.isZero && totalPaid.isZero -> StatementPaymentStatus.PAID
            totalPaid.isZero -> StatementPaymentStatus.UNPAID
            totalPaid < statement.statementBalance -> StatementPaymentStatus.PARTIALLY_PAID
            totalPaid == statement.statementBalance -> StatementPaymentStatus.PAID
            else -> StatementPaymentStatus.OVERPAID
        }

        val isMinimumDueMet = statement.statementBalance.isZero || totalPaid >= statement.minimumDue
        val isFullyPaid = totalPaid >= statement.statementBalance

        return CreditCardStatementStatus(
            statementId = statement.statementId,
            statementBalance = statement.statementBalance,
            minimumDue = statement.minimumDue,
            totalPaid = totalPaid,
            remainingBalance = remainingBalance,
            overpayment = overpayment,
            status = status,
            isMinimumDueMet = isMinimumDueMet,
            isFullyPaid = isFullyPaid,
        )
    }

    fun applyPurchase(card: CreditCardRecord, purchaseAmount: Money): CreditCardRecord {
        require(purchaseAmount.isPositive) { "Purchase amount must be strictly positive" }
        return card.copy(currentOutstanding = card.currentOutstanding + purchaseAmount)
    }

    fun applyRefund(card: CreditCardRecord, refundAmount: Money): CreditCardRecord {
        require(refundAmount.isPositive) { "Refund amount must be strictly positive" }
        return card.copy(currentOutstanding = card.currentOutstanding - refundAmount)
    }

    fun applyRepayment(card: CreditCardRecord, repayment: CreditCardRepayment): CreditCardRecord {
        require(repayment.cardId == card.cardId) {
            "Repayment cardId ${repayment.cardId} does not match card ${card.cardId}"
        }
        if (!repayment.isConfirmed) {
            return card
        }
        return card.copy(currentOutstanding = card.currentOutstanding - repayment.amount)
    }

    companion object {
        private const val UTILIZATION_SCALE = 2
        private val ONE_HUNDRED = BigDecimal("100")
    }
}
