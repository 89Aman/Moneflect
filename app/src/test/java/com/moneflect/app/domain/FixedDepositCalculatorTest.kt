package com.moneflect.app.domain

import com.moneflect.app.domain.engine.AccountingEngine
import com.moneflect.app.domain.engine.FixedDepositCalculator
import com.moneflect.app.domain.model.CompoundingFrequency
import com.moneflect.app.domain.model.FdPayoutType
import com.moneflect.app.domain.model.FixedDepositSpec
import com.moneflect.app.domain.model.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class FixedDepositCalculatorTest {

    private val fdCalculator = FixedDepositCalculator()
    private val accountingEngine = AccountingEngine()

    @Test
    fun `projects quarterly cumulative maturity accurately`() {
        // 100,000 at 8.00% p.a. compounded quarterly for 365 days (1 year):
        // A = 100000 * (1 + 0.08 / 4)^4 = 100000 * 1.02^4 = 108243.216 -> 108243.22
        val spec = FixedDepositSpec(
            fdId = "fd-qtr-1",
            principal = Money.ofMajor("100000.00"),
            annualInterestRatePercent = BigDecimal("8.00"),
            startDate = LocalDate.of(2026, 1, 1),
            maturityDate = LocalDate.of(2027, 1, 1),
            compounding = CompoundingFrequency.QUARTERLY,
            payoutType = FdPayoutType.CUMULATIVE,
            sourceBankAccountId = "bank-hdfc",
        )

        val projection = fdCalculator.projectMaturity(spec)

        assertEquals(365L, projection.tenureDays)
        assertEquals(Money.ofMajor("8243.22"), projection.totalInterestEarned)
        assertEquals(Money.ofMajor("108243.22"), projection.maturityPayout)
        assertEquals(Money.ofMajor("108243.22"), projection.totalValue)
    }

    @Test
    fun `projects non-cumulative FD with principal-only maturity payout`() {
        val spec = FixedDepositSpec(
            fdId = "fd-noncum-1",
            principal = Money.ofMajor("100000.00"),
            annualInterestRatePercent = BigDecimal("7.00"),
            startDate = LocalDate.of(2026, 1, 1),
            maturityDate = LocalDate.of(2027, 1, 1),
            compounding = CompoundingFrequency.QUARTERLY,
            payoutType = FdPayoutType.NON_CUMULATIVE,
            sourceBankAccountId = "bank-hdfc",
        )

        val projection = fdCalculator.projectMaturity(spec)

        assertEquals(Money.ofMajor("7000.00"), projection.totalInterestEarned)
        assertEquals(Money.ofMajor("100000.00"), projection.maturityPayout)
        assertEquals(Money.ofMajor("107000.00"), projection.totalValue)
    }

    @Test
    fun `rules 8 and 9 - full FD lifecycle never counts principal as spending or income`() {
        val spec = FixedDepositSpec(
            fdId = "fd-life-1",
            principal = Money.ofMajor("50000.00"),
            annualInterestRatePercent = BigDecimal("7.50"),
            startDate = LocalDate.of(2026, 1, 1),
            maturityDate = LocalDate.of(2027, 1, 1),
            sourceBankAccountId = "bank-hdfc",
        )

        val depositTx = fdCalculator.createDepositTransaction(spec, "tx-fd-dep")
        val depositEffect = accountingEngine.evaluate(depositTx)

        assertEquals(Money.zero(), depositEffect.expenseDelta)
        assertEquals(Money.zero(), depositEffect.incomeDelta)
        assertTrue(depositEffect.isInternalMovement)

        val maturity = fdCalculator.createMaturitySettlement(
            spec = spec,
            actualInterest = Money.ofMajor("3856.00"),
            principalTransactionId = "tx-fd-prin",
            interestTransactionId = "tx-fd-int",
            accountingEngine = accountingEngine,
        )

        assertNotNull(maturity.interestIncomeTransaction)
        assertEquals(2, maturity.accountingEffects.size)

        val fullLifecycleSummary = accountingEngine.summarizePeriod(
            listOfNotNull(depositTx, maturity.principalReturnTransaction, maturity.interestIncomeTransaction),
        )

        assertEquals(Money.zero(), fullLifecycleSummary.totalExpenses)
        assertEquals(Money.ofMajor("3856.00"), fullLifecycleSummary.totalIncome)
        assertEquals(Money.ofMajor("3856.00"), fullLifecycleSummary.interestIncome)
        assertEquals(Money.ofMajor("3856.00"), fullLifecycleSummary.accountBalanceDeltas["bank-hdfc"])
        assertEquals(Money.zero(), fullLifecycleSummary.accountBalanceDeltas["fd-life-1"])
    }
}
