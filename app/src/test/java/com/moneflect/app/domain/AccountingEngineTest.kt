package com.moneflect.app.domain

import com.moneflect.app.domain.engine.AccountingEngine
import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.LedgerTransaction
import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.TransactionDirection
import com.moneflect.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AccountingEngineTest {

    private val engine = AccountingEngine()
    private val sampleDate = LocalDate.of(2026, 12, 10)

    @Test
    fun `rule 2 - bank or UPI debit to merchant is recorded as expense`() {
        val tx = LedgerTransaction(
            id = "tx-upi-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.EXPENSE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("450.00"),
            date = sampleDate,
            merchantOrDescription = "Swiggy UPI",
        )

        val effect = engine.evaluate(tx)

        assertEquals(Money.ofMajor("450.00"), effect.expenseDelta)
        assertEquals(Money.zero(), effect.incomeDelta)
        assertFalse(effect.isInternalMovement)
        assertEquals(1, effect.accountDeltas.size)
        assertEquals("bank-hdfc", effect.accountDeltas[0].accountId)
        assertEquals(Money.ofMajor("-450.00"), effect.accountDeltas[0].delta)
    }

    @Test
    fun `rule 3 - salary or external incoming payment is recorded as income`() {
        val tx = LedgerTransaction(
            id = "tx-sal-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.INCOME,
            direction = TransactionDirection.CREDIT,
            amount = Money.ofMajor("125000.00"),
            date = sampleDate,
            merchantOrDescription = "Acme Corp Salary",
        )

        val effect = engine.evaluate(tx)

        assertEquals(Money.zero(), effect.expenseDelta)
        assertEquals(Money.ofMajor("125000.00"), effect.incomeDelta)
        assertEquals(Money.zero(), effect.interestIncomeDelta)
        assertFalse(effect.isInternalMovement)
        assertEquals(Money.ofMajor("125000.00"), effect.accountDeltas.single().delta)
    }

    @Test
    fun `rule 4 - transfer between own accounts has zero expense and zero income`() {
        val tx = LedgerTransaction(
            id = "tx-xfer-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.INTERNAL_TRANSFER,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("20000.00"),
            date = sampleDate,
            merchantOrDescription = "Self transfer to ICICI",
            counterAccountId = "bank-icici",
            counterAccountType = AccountType.BANK_SAVINGS,
        )

        val effect = engine.evaluate(tx)

        assertEquals(Money.zero(), effect.expenseDelta)
        assertEquals(Money.zero(), effect.incomeDelta)
        assertTrue(effect.isInternalMovement)
        assertEquals(2, effect.accountDeltas.size)
        assertEquals(Money.ofMajor("-20000.00"), effect.accountDeltas[0].delta)
        assertEquals("bank-hdfc", effect.accountDeltas[0].accountId)
        assertEquals(Money.ofMajor("20000.00"), effect.accountDeltas[1].delta)
        assertEquals("bank-icici", effect.accountDeltas[1].accountId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rule 4 - rejects self transfer to identical account id`() {
        val tx = LedgerTransaction(
            id = "tx-xfer-invalid",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.INTERNAL_TRANSFER,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("1000.00"),
            date = sampleDate,
            merchantOrDescription = "Invalid self transfer",
            counterAccountId = "bank-hdfc",
            counterAccountType = AccountType.BANK_SAVINGS,
        )

        engine.evaluate(tx)
    }

    @Test
    fun `rule 5 - credit card purchase records expense and increases card liability`() {
        val tx = LedgerTransaction(
            id = "tx-cc-buy-1",
            accountId = "cc-millennia",
            accountType = AccountType.CREDIT_CARD,
            type = TransactionType.CREDIT_CARD_PURCHASE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("3200.00"),
            date = sampleDate,
            merchantOrDescription = "Amazon India",
        )

        val effect = engine.evaluate(tx)

        assertEquals(Money.ofMajor("3200.00"), effect.expenseDelta)
        assertEquals(Money.zero(), effect.incomeDelta)
        assertFalse(effect.isInternalMovement)
        assertEquals("cc-millennia", effect.accountDeltas.single().accountId)
        assertEquals(AccountType.CREDIT_CARD, effect.accountDeltas.single().accountType)
        // Positive delta on liability account means outstanding liability increased.
        assertEquals(Money.ofMajor("3200.00"), effect.accountDeltas.single().delta)
    }

    @Test
    fun `rule 6 - credit card bill payment settles liability without adding a second expense`() {
        val purchase = LedgerTransaction(
            id = "tx-cc-buy-2",
            accountId = "cc-millennia",
            accountType = AccountType.CREDIT_CARD,
            type = TransactionType.CREDIT_CARD_PURCHASE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("5000.00"),
            date = sampleDate,
            merchantOrDescription = "Flight Ticket",
        )
        val payment = LedgerTransaction(
            id = "tx-cc-pay-2",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.CREDIT_CARD_PAYMENT,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("5000.00"),
            date = sampleDate.plusDays(10),
            merchantOrDescription = "HDFC CC Bill Payment",
            counterAccountId = "cc-millennia",
            counterAccountType = AccountType.CREDIT_CARD,
            linkedStatementId = "stmt-dec",
        )

        val paymentEffect = engine.evaluate(payment)
        assertEquals(Money.zero(), paymentEffect.expenseDelta)
        assertEquals(Money.zero(), paymentEffect.incomeDelta)
        assertTrue(paymentEffect.isInternalMovement)
        assertEquals(Money.ofMajor("-5000.00"), paymentEffect.accountDeltas[0].delta)
        assertEquals("bank-hdfc", paymentEffect.accountDeltas[0].accountId)
        assertEquals(Money.ofMajor("-5000.00"), paymentEffect.accountDeltas[1].delta)
        assertEquals("cc-millennia", paymentEffect.accountDeltas[1].accountId)

        // Combined period summary must count ₹5,000 expense exactly once, not ₹10,000.
        val summary = engine.summarizePeriod(listOf(purchase, payment))
        assertEquals(Money.ofMajor("5000.00"), summary.totalExpenses)
        assertEquals(Money.zero(), summary.totalIncome)
        assertEquals(Money.ofMajor("5000.00"), summary.creditCardSettlementVolume)
        assertEquals(Money.zero(), summary.accountBalanceDeltas["cc-millennia"])
        assertEquals(Money.ofMajor("-5000.00"), summary.accountBalanceDeltas["bank-hdfc"])
    }

    @Test
    fun `rule 7 - refund reverses original expense and never creates unrelated income`() {
        val original = LedgerTransaction(
            id = "tx-exp-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.EXPENSE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("1800.00"),
            date = sampleDate,
            merchantOrDescription = "Myntra",
        )
        val partialRefund = LedgerTransaction(
            id = "tx-ref-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.REFUND,
            direction = TransactionDirection.CREDIT,
            amount = Money.ofMajor("600.00"),
            date = sampleDate.plusDays(2),
            merchantOrDescription = "Myntra Refund",
            linkedTransactionId = "tx-exp-1",
        )

        assertTrue(engine.validateRefundAgainstOriginal(partialRefund, original))

        val refundEffect = engine.evaluate(partialRefund)
        assertEquals(Money.ofMajor("-600.00"), refundEffect.expenseDelta)
        assertEquals(Money.zero(), refundEffect.incomeDelta)
        assertEquals("tx-exp-1", refundEffect.adjustsExpenseTransactionId)
        assertEquals(Money.ofMajor("600.00"), refundEffect.accountDeltas.single().delta)

        val summary = engine.summarizePeriod(listOf(original, partialRefund))
        assertEquals(Money.ofMajor("1200.00"), summary.totalExpenses)
        assertEquals(Money.zero(), summary.totalIncome)
        assertEquals(Money.ofMajor("600.00"), summary.totalRefunds)
    }

    @Test
    fun `rule 7 - credit card refund reduces both expense and card liability`() {
        val ccRefund = LedgerTransaction(
            id = "tx-cc-ref-1",
            accountId = "cc-millennia",
            accountType = AccountType.CREDIT_CARD,
            type = TransactionType.REFUND,
            direction = TransactionDirection.CREDIT,
            amount = Money.ofMajor("1500.00"),
            date = sampleDate,
            merchantOrDescription = "Amazon Refund",
            linkedTransactionId = "tx-cc-buy-1",
        )

        val effect = engine.evaluate(ccRefund)

        assertEquals(Money.ofMajor("-1500.00"), effect.expenseDelta)
        assertEquals(Money.zero(), effect.incomeDelta)
        assertEquals(Money.ofMajor("-1500.00"), effect.accountDeltas.single().delta)
    }

    @Test
    fun `rule 8 - FD deposit moves asset from bank to FD and is never spending`() {
        val fdDeposit = LedgerTransaction(
            id = "tx-fd-open-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.FD_DEPOSIT,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("100000.00"),
            date = sampleDate,
            merchantOrDescription = "HDFC FD #101",
            counterAccountId = "fd-101",
            counterAccountType = AccountType.FIXED_DEPOSIT,
        )

        val effect = engine.evaluate(fdDeposit)

        assertEquals(Money.zero(), effect.expenseDelta)
        assertEquals(Money.zero(), effect.incomeDelta)
        assertTrue(effect.isInternalMovement)
        assertEquals(Money.ofMajor("-100000.00"), effect.accountDeltas[0].delta)
        assertEquals("bank-hdfc", effect.accountDeltas[0].accountId)
        assertEquals(Money.ofMajor("100000.00"), effect.accountDeltas[1].delta)
        assertEquals("fd-101", effect.accountDeltas[1].accountId)
    }

    @Test
    fun `rule 9 - FD maturity separates principal return from interest income`() {
        val principalReturn = LedgerTransaction(
            id = "tx-fd-mat-p1",
            accountId = "fd-101",
            accountType = AccountType.FIXED_DEPOSIT,
            type = TransactionType.FD_MATURITY_PRINCIPAL,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("100000.00"),
            date = sampleDate.plusYears(1),
            merchantOrDescription = "FD #101 Principal Return",
            counterAccountId = "bank-hdfc",
            counterAccountType = AccountType.BANK_SAVINGS,
        )
        val interestCredit = LedgerTransaction(
            id = "tx-fd-mat-i1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.FD_INTEREST,
            direction = TransactionDirection.CREDIT,
            amount = Money.ofMajor("7250.00"),
            date = sampleDate.plusYears(1),
            merchantOrDescription = "FD #101 Interest",
        )

        val pEffect = engine.evaluate(principalReturn)
        assertEquals(Money.zero(), pEffect.incomeDelta)
        assertEquals(Money.zero(), pEffect.expenseDelta)
        assertTrue(pEffect.isInternalMovement)

        val iEffect = engine.evaluate(interestCredit)
        assertEquals(Money.ofMajor("7250.00"), iEffect.incomeDelta)
        assertEquals(Money.ofMajor("7250.00"), iEffect.interestIncomeDelta)
        assertEquals(Money.zero(), iEffect.expenseDelta)
        assertFalse(iEffect.isInternalMovement)

        val summary = engine.summarizePeriod(listOf(principalReturn, interestCredit))
        assertEquals(Money.ofMajor("7250.00"), summary.totalIncome)
        assertEquals(Money.ofMajor("7250.00"), summary.interestIncome)
        assertEquals(Money.ofMajor("107250.00"), summary.accountBalanceDeltas["bank-hdfc"])
        assertEquals(Money.ofMajor("-100000.00"), summary.accountBalanceDeltas["fd-101"])
    }

    @Test
    fun `rule 10 - cash withdrawal transfers from bank to tracked cash without counting as expense`() {
        val atm = LedgerTransaction(
            id = "tx-atm-1",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.CASH_WITHDRAWAL,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("4000.00"),
            date = sampleDate,
            merchantOrDescription = "HDFC ATM Withdrawal",
            counterAccountId = "cash-wallet",
            counterAccountType = AccountType.CASH,
        )

        val effect = engine.evaluate(atm)

        assertEquals(Money.zero(), effect.expenseDelta)
        assertEquals(Money.zero(), effect.incomeDelta)
        assertTrue(effect.isInternalMovement)
        assertEquals(Money.ofMajor("-4000.00"), effect.accountDeltas[0].delta)
        assertEquals("bank-hdfc", effect.accountDeltas[0].accountId)
        assertEquals(Money.ofMajor("4000.00"), effect.accountDeltas[1].delta)
        assertEquals("cash-wallet", effect.accountDeltas[1].accountId)
    }

    @Test
    fun `rule 11 - bank fee and GST are recorded as expense linked to account`() {
        val smsFee = LedgerTransaction(
            id = "tx-fee-bank",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.BANK_FEE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("17.70"),
            date = sampleDate,
            merchantOrDescription = "SMS Alert Charge + GST",
        )
        val ccAnnualFee = LedgerTransaction(
            id = "tx-fee-cc",
            accountId = "cc-millennia",
            accountType = AccountType.CREDIT_CARD,
            type = TransactionType.BANK_FEE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("1180.00"),
            date = sampleDate,
            merchantOrDescription = "Annual Fee + GST",
        )

        val bankFeeEffect = engine.evaluate(smsFee)
        assertEquals(Money.ofMajor("17.70"), bankFeeEffect.expenseDelta)
        assertEquals(Money.ofMajor("-17.70"), bankFeeEffect.accountDeltas.single().delta)

        val ccFeeEffect = engine.evaluate(ccAnnualFee)
        assertEquals(Money.ofMajor("1180.00"), ccFeeEffect.expenseDelta)
        assertEquals(Money.ofMajor("1180.00"), ccFeeEffect.accountDeltas.single().delta)
    }

    @Test
    fun `soft-deleted transactions are ignored in period summary and balance calculation`() {
        val activeTx = LedgerTransaction(
            id = "tx-active",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.EXPENSE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("500.00"),
            date = sampleDate,
            merchantOrDescription = "Coffee",
        )
        val deletedTx = LedgerTransaction(
            id = "tx-deleted",
            accountId = "bank-hdfc",
            accountType = AccountType.BANK_SAVINGS,
            type = TransactionType.EXPENSE,
            direction = TransactionDirection.DEBIT,
            amount = Money.ofMajor("9999.00"),
            date = sampleDate,
            merchantOrDescription = "Duplicate deleted entry",
            isDeleted = true,
        )

        val balance = engine.calculateAccountBalance(
            openingBalance = Money.ofMajor("10000.00"),
            accountId = "bank-hdfc",
            transactions = listOf(activeTx, deletedTx),
        )
        val summary = engine.summarizePeriod(listOf(activeTx, deletedTx))

        assertEquals(Money.ofMajor("9500.00"), balance)
        assertEquals(Money.ofMajor("500.00"), summary.totalExpenses)
    }
}
