package com.moneflect.app.domain

import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.sumMoney
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class MoneyTest {

    @Test
    fun `creates exact minor units from major amounts`() {
        val fromLong = Money.ofMajor(1500L)
        val fromString = Money.ofMajor("1500.75")
        val fromBigDecimal = Money.ofMajor(BigDecimal("12.345")) // HALF_UP -> 12.35

        assertEquals(150000L, fromLong.minorUnits)
        assertEquals(150075L, fromString.minorUnits)
        assertEquals(1235L, fromBigDecimal.minorUnits)
        assertEquals(BigDecimal("1500.75"), fromString.toMajorBigDecimal())
    }

    @Test
    fun `supports exact arithmetic and comparisons`() {
        val a = Money.ofMajor("100.50")
        val b = Money.ofMajor("49.50")

        assertEquals(Money.ofMajor("150.00"), a + b)
        assertEquals(Money.ofMajor("51.00"), a - b)
        assertEquals(Money.ofMajor("-100.50"), -a)
        assertEquals(a, (-a).abs())
        assertTrue(a > b)
        assertTrue(Money.zero().isZero)
        assertTrue(a.isPositive)
        assertTrue((-a).isNegative)
        assertFalse(a.isNegative)
        assertEquals(Money.zero(), (-a).coerceAtLeastZero())
    }

    @Test
    fun `sums iterable of money values`() {
        val total = listOf(
            Money.ofMajor("10.25"),
            Money.ofMajor("20.75"),
            Money.ofMajor("5.00"),
        ).sumMoney()

        assertEquals(Money.ofMajor("36.00"), total)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects arithmetic across different currencies`() {
        Money.ofMajor(100L, "INR") + Money.ofMajor(100L, "USD")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects invalid currency code`() {
        Money(100L, "inr")
    }
}
