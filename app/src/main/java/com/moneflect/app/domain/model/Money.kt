package com.moneflect.app.domain.model

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/**
 * Immutable monetary value represented in minor units (e.g. paise for INR, cents for USD)
 * to guarantee exact deterministic arithmetic without floating-point rounding drift.
 */
data class Money(
    val minorUnits: Long,
    val currencyCode: String = DEFAULT_CURRENCY,
) : Comparable<Money> {

    init {
        require(currencyCode.length == 3 && currencyCode.all { it.isUpperCase() }) {
            "Currency code must be a 3-letter uppercase ISO 4217 code, got '$currencyCode'"
        }
    }

    val isZero: Boolean get() = minorUnits == 0L
    val isPositive: Boolean get() = minorUnits > 0L
    val isNegative: Boolean get() = minorUnits < 0L

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return copy(minorUnits = Math.addExact(minorUnits, other.minorUnits))
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return copy(minorUnits = Math.subtractExact(minorUnits, other.minorUnits))
    }

    operator fun unaryMinus(): Money = copy(minorUnits = Math.negateExact(minorUnits))

    fun abs(): Money = if (minorUnits < 0L) -this else this

    fun coerceAtLeastZero(): Money = if (minorUnits < 0L) zero(currencyCode) else this

    fun toMajorBigDecimal(): BigDecimal =
        BigDecimal.valueOf(minorUnits, MINOR_UNIT_SCALE)

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return minorUnits.compareTo(other.minorUnits)
    }

    private fun requireSameCurrency(other: Money) {
        require(currencyCode == other.currencyCode) {
            "Currency mismatch: cannot combine $currencyCode with ${other.currencyCode}"
        }
    }

    companion object {
        const val DEFAULT_CURRENCY = "INR"
        const val MINOR_UNIT_SCALE = 2
        const val MINOR_UNITS_PER_MAJOR = 100L

        fun zero(currencyCode: String = DEFAULT_CURRENCY): Money =
            Money(0L, currencyCode)

        fun ofMinor(minorUnits: Long, currencyCode: String = DEFAULT_CURRENCY): Money =
            Money(minorUnits, currencyCode)

        fun ofMajor(majorUnits: Long, currencyCode: String = DEFAULT_CURRENCY): Money =
            Money(Math.multiplyExact(majorUnits, MINOR_UNITS_PER_MAJOR), currencyCode)

        fun ofMajor(amount: BigDecimal, currencyCode: String = DEFAULT_CURRENCY): Money {
            val scaled = amount
                .setScale(MINOR_UNIT_SCALE, RoundingMode.HALF_UP)
                .movePointRight(MINOR_UNIT_SCALE)
            return Money(scaled.longValueExact(), currencyCode)
        }

        fun ofMajor(amount: String, currencyCode: String = DEFAULT_CURRENCY): Money =
            ofMajor(BigDecimal(amount), currencyCode)

        fun absDiff(a: Money, b: Money): Money {
            require(a.currencyCode == b.currencyCode) {
                "Currency mismatch: cannot compare ${a.currencyCode} with ${b.currencyCode}"
            }
            return Money(abs(Math.subtractExact(a.minorUnits, b.minorUnits)), a.currencyCode)
        }
    }
}

fun Iterable<Money>.sumMoney(currencyCode: String = Money.DEFAULT_CURRENCY): Money =
    fold(Money.zero(currencyCode)) { acc, value -> acc + value }
