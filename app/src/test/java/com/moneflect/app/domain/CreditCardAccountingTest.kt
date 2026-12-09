package com.moneflect.app.domain

import com.moneflect.app.domain.engine.CreditCardAccounting
import com.moneflect.app.domain.model.CreditCardRecord
import com.moneflect.app.domain.model.CreditCardRepayment
import com.moneflect.app.domain.model.CreditCardStatement
import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.StatementPaymentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class CreditCardAccountingTest {

    private val ccAccounting = CreditCardAccounting()
    private val statementDate = LocalDate.of(2026, 12, 1)
    private val dueDate = LocalDate.of(2026, 12, 20)

    @Test
    fun `computes available credit and utilization accurately`() {
        val card = CreditCardRecord(
            cardId = "cc-1",
            creditLimit = Money.ofMajor("200000.00"),
            currentOutstanding = Money.ofMajor("50000.00"),
        )

        val summary = ccAccounting.summarizeCard(card)

        assertEquals(Money.ofMajor("150000.00"), summary.availableCredit)
        assertEquals(BigDecimal("25.00"), summary.utilizationPercent)
    }

    @Test
    fun `rule 6 - partial payment reduces outstanding without marking statement fully paid`() {
        val card = CreditCardRecord(
            cardId = "cc-1",
            creditLimit = Money.ofMajor("100000.00"),
            currentOutstanding = Money.ofMajor("20000.00"),
        )
        val statement = CreditCardStatement(
            statementId = "stmt-dec",
            cardId = "cc-1",
            statementDate = statementDate,
            dueDate = dueDate,
            statementBalance = Money.ofMajor("20000.00"),
            minimumDue = Money.ofMajor("2000.00"),
        )
        val partialPayment = CreditCardRepayment(
            paymentId = "pay-1",
            cardId = "cc-1",
            sourceAccountId = "bank-hdfc",
            amount = Money.ofMajor("8000.00"),
            paymentDate = LocalDate.of(2026, 12, 10),
            linkedStatementId = "stmt-dec",
            isConfirmed = true,
        )

        val updatedCard = ccAccounting.applyRepayment(card, partialPayment)
        val status = ccAccounting.evaluateStatementStatus(statement, listOf(partialPayment))

        assertEquals(Money.ofMajor("12000.00"), updatedCard.currentOutstanding)
        assertEquals(StatementPaymentStatus.PARTIALLY_PAID, status.status)
        assertFalse(status.isFullyPaid)
        assertTrue(status.isMinimumDueMet)
        assertEquals(Money.ofMajor("8000.00"), status.totalPaid)
        assertEquals(Money.ofMajor("12000.00"), status.remainingBalance)
        assertEquals(Money.zero(), status.overpayment)
    }

    @Test
    fun `multiple partial payments settling full balance mark statement paid`() {
        val statement = CreditCardStatement(
            statementId = "stmt-dec",
            cardId = "cc-1",
            statementDate = statementDate,
            dueDate = dueDate,
            statementBalance = Money.ofMajor("20000.00"),
            minimumDue = Money.ofMajor("2000.00"),
        )
        val payments = listOf(
            CreditCardRepayment("pay-1", "cc-1", "bank-hdfc", Money.ofMajor("8000.00"), LocalDate.of(2026, 12, 10), "stmt-dec", true),
            CreditCardRepayment("pay-2", "cc-1", "bank-hdfc", Money.ofMajor("12000.00"), LocalDate.of(2026, 12, 15), "stmt-dec", true),
        )

        val status = ccAccounting.evaluateStatementStatus(statement, payments)

        assertEquals(StatementPaymentStatus.PAID, status.status)
        assertTrue(status.isFullyPaid)
        assertTrue(status.isMinimumDueMet)
        assertEquals(Money.zero(), status.remainingBalance)
    }

    @Test
    fun `unconfirmed repayments are ignored until backed by transaction evidence`() {
        val card = CreditCardRecord("cc-1", Money.ofMajor("100000.00"), Money.ofMajor("15000.00"))
        val statement = CreditCardStatement(
            statementId = "stmt-dec",
            cardId = "cc-1",
            statementDate = statementDate,
            dueDate = dueDate,
            statementBalance = Money.ofMajor("15000.00"),
            minimumDue = Money.ofMajor("1500.00"),
        )
        val unconfirmed = CreditCardRepayment(
            paymentId = "pay-guess",
            cardId = "cc-1",
            sourceAccountId = "bank-hdfc",
            amount = Money.ofMajor("15000.00"),
            paymentDate = LocalDate.of(2026, 12, 12),
            linkedStatementId = "stmt-dec",
            isConfirmed = false,
        )

        val updatedCard = ccAccounting.applyRepayment(card, unconfirmed)
        val status = ccAccounting.evaluateStatementStatus(statement, listOf(unconfirmed))

        assertEquals(Money.ofMajor("15000.00"), updatedCard.currentOutstanding)
        assertEquals(StatementPaymentStatus.UNPAID, status.status)
        assertFalse(status.isFullyPaid)
        assertFalse(status.isMinimumDueMet)
    }

    @Test
    fun `purchase increases outstanding and refund decreases outstanding`() {
        val initial = CreditCardRecord("cc-1", Money.ofMajor("50000.00"), Money.ofMajor("1000.00"))
        val afterPurchase = ccAccounting.applyPurchase(initial, Money.ofMajor("4000.00"))
        val afterRefund = ccAccounting.applyRefund(afterPurchase, Money.ofMajor("1500.00"))

        assertEquals(Money.ofMajor("5000.00"), afterPurchase.currentOutstanding)
        assertEquals(Money.ofMajor("3500.00"), afterRefund.currentOutstanding)
    }
}
