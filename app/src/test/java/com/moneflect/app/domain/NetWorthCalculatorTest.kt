package com.moneflect.app.domain

import com.moneflect.app.domain.engine.NetWorthCalculator
import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.domain.model.BalanceSnapshot
import com.moneflect.app.domain.model.BalanceSource
import com.moneflect.app.domain.model.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class NetWorthCalculatorTest {

    private val calculator = NetWorthCalculator()

    @Test
    fun `rule 1 - net worth equals total assets minus total liabilities`() {
        val t1 = Instant.parse("2026-12-01T10:00:00Z")
        val t2 = Instant.parse("2026-12-05T10:00:00Z")
        val t3 = Instant.parse("2026-12-10T10:00:00Z")

        val snapshots = listOf(
            BalanceSnapshot("bank-1", AccountType.BANK_SAVINGS, Money.ofMajor("150000.00"), BalanceConfidence.CONFIRMED, BalanceSource.USER_CONFIRMED, t2),
            BalanceSnapshot("bank-2", AccountType.BANK_CURRENT, Money.ofMajor("50000.00"), BalanceConfidence.STATEMENT_BASED, BalanceSource.BANK_STATEMENT, t1),
            BalanceSnapshot("cash-1", AccountType.CASH, Money.ofMajor("8500.00"), BalanceConfidence.CONFIRMED, BalanceSource.USER_CONFIRMED, t3),
            BalanceSnapshot("fd-1", AccountType.FIXED_DEPOSIT, Money.ofMajor("200000.00"), BalanceConfidence.STATEMENT_BASED, BalanceSource.BANK_STATEMENT, t2),
            BalanceSnapshot("cc-1", AccountType.CREDIT_CARD, Money.ofMajor("24500.00"), BalanceConfidence.STATEMENT_BASED, BalanceSource.CARD_STATEMENT, t3),
            BalanceSnapshot("debt-1", AccountType.MANUAL_DEBT, Money.ofMajor("15000.00"), BalanceConfidence.CONFIRMED, BalanceSource.USER_CONFIRMED, t1),
        )

        val result = calculator.calculate(snapshots)

        assertEquals(Money.ofMajor("200000.00"), result.bankAssets)
        assertEquals(Money.ofMajor("8500.00"), result.cashAssets)
        assertEquals(Money.ofMajor("200000.00"), result.fixedDepositAssets)
        assertEquals(Money.ofMajor("408500.00"), result.totalAssets)
        assertEquals(Money.ofMajor("24500.00"), result.creditCardLiabilities)
        assertEquals(Money.ofMajor("15000.00"), result.manualDebtLiabilities)
        assertEquals(Money.ofMajor("39500.00"), result.totalLiabilities)
        assertEquals(Money.ofMajor("369000.00"), result.netWorth)
        assertEquals(BalanceConfidence.STATEMENT_BASED, result.confidence)
        assertEquals(t1, result.oldestSnapshotAt)
        assertEquals(t3, result.latestSnapshotAt)
    }

    @Test
    fun `net worth can be negative when liabilities exceed assets`() {
        val now = Instant.parse("2026-12-10T10:00:00Z")
        val snapshots = listOf(
            BalanceSnapshot("bank-1", AccountType.BANK_SAVINGS, Money.ofMajor("10000.00"), BalanceConfidence.CONFIRMED, BalanceSource.USER_CONFIRMED, now),
            BalanceSnapshot("cc-1", AccountType.CREDIT_CARD, Money.ofMajor("25000.00"), BalanceConfidence.ESTIMATED, BalanceSource.LEDGER_CALCULATED, now),
        )

        val result = calculator.calculate(snapshots)

        assertEquals(Money.ofMajor("-15000.00"), result.netWorth)
        assertEquals(BalanceConfidence.ESTIMATED, result.confidence)
    }

    @Test
    fun `overall confidence is confirmed only when all snapshots are confirmed`() {
        val now = Instant.parse("2026-12-10T10:00:00Z")
        val snapshots = listOf(
            BalanceSnapshot("bank-1", AccountType.BANK_SAVINGS, Money.ofMajor("50000.00"), BalanceConfidence.CONFIRMED, BalanceSource.USER_CONFIRMED, now),
            BalanceSnapshot("cash-1", AccountType.CASH, Money.ofMajor("2000.00"), BalanceConfidence.CONFIRMED, BalanceSource.USER_CONFIRMED, now),
        )

        val result = calculator.calculate(snapshots)

        assertEquals(BalanceConfidence.CONFIRMED, result.confidence)
    }

    @Test
    fun `empty snapshot list yields zero net worth and estimated confidence`() {
        val result = calculator.calculate(emptyList())

        assertEquals(Money.zero(), result.totalAssets)
        assertEquals(Money.zero(), result.totalLiabilities)
        assertEquals(Money.zero(), result.netWorth)
        assertEquals(BalanceConfidence.ESTIMATED, result.confidence)
        assertNull(result.oldestSnapshotAt)
        assertNull(result.latestSnapshotAt)
    }
}
