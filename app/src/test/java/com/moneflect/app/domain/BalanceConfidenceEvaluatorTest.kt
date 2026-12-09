package com.moneflect.app.domain

import com.moneflect.app.domain.engine.BalanceConfidenceEvaluator
import com.moneflect.app.domain.model.AccountBalanceInput
import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.domain.model.BalanceSource
import com.moneflect.app.domain.model.MismatchSeverity
import com.moneflect.app.domain.model.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class BalanceConfidenceEvaluatorTest {

    private val evaluator = BalanceConfidenceEvaluator()
    private val openingDate = LocalDate.of(2026, 1, 1)

    @Test
    fun `rule 12 - labels balance CONFIRMED when user confirmation is freshest`() {
        val ledgerTime = Instant.parse("2026-12-09T10:00:00Z")
        val confirmedTime = Instant.parse("2026-12-10T10:00:00Z")

        val result = evaluator.evaluate(
            AccountBalanceInput(
                accountId = "bank-hdfc",
                accountType = AccountType.BANK_SAVINGS,
                openingBalance = Money.ofMajor("50000.00"),
                openingBalanceDate = openingDate,
                ledgerBalance = Money.ofMajor("62000.00"),
                ledgerUpdatedAt = ledgerTime,
                lastConfirmedBalance = Money.ofMajor("62000.00"),
                lastConfirmedAt = confirmedTime,
            ),
        )

        assertEquals(BalanceConfidence.CONFIRMED, result.snapshot.confidence)
        assertEquals(BalanceSource.USER_CONFIRMED, result.snapshot.source)
        assertEquals(confirmedTime, result.snapshot.asOf)
        assertEquals(Money.ofMajor("62000.00"), result.snapshot.balance)
        assertNull(result.mismatch)
    }

    @Test
    fun `rule 12 - labels balance STATEMENT_BASED when statement is freshest and matches ledger`() {
        val ledgerTime = Instant.parse("2026-12-09T10:00:00Z")
        val stmtTime = Instant.parse("2026-12-10T00:00:00Z")

        val result = evaluator.evaluate(
            AccountBalanceInput(
                accountId = "cc-millennia",
                accountType = AccountType.CREDIT_CARD,
                openingBalance = Money.zero(),
                openingBalanceDate = openingDate,
                ledgerBalance = Money.ofMajor("14500.00"),
                ledgerUpdatedAt = ledgerTime,
                statementBalance = Money.ofMajor("14500.00"),
                statementAsOf = stmtTime,
            ),
        )

        assertEquals(BalanceConfidence.STATEMENT_BASED, result.snapshot.confidence)
        assertEquals(BalanceSource.CARD_STATEMENT, result.snapshot.source)
        assertEquals(stmtTime, result.snapshot.asOf)
        assertNull(result.mismatch)
    }

    @Test
    fun `rule 12 - labels balance ESTIMATED when newer ledger transactions exist after statement`() {
        val stmtTime = Instant.parse("2026-12-01T00:00:00Z")
        val ledgerTime = Instant.parse("2026-12-10T12:00:00Z")

        val result = evaluator.evaluate(
            AccountBalanceInput(
                accountId = "bank-hdfc",
                accountType = AccountType.BANK_SAVINGS,
                openingBalance = Money.ofMajor("10000.00"),
                openingBalanceDate = openingDate,
                ledgerBalance = Money.ofMajor("22500.00"),
                ledgerUpdatedAt = ledgerTime,
                statementBalance = Money.ofMajor("20000.00"),
                statementAsOf = stmtTime,
            ),
        )

        assertEquals(BalanceConfidence.ESTIMATED, result.snapshot.confidence)
        assertEquals(BalanceSource.LEDGER_CALCULATED, result.snapshot.source)
        assertEquals(ledgerTime, result.snapshot.asOf)
        assertEquals(Money.ofMajor("22500.00"), result.snapshot.balance)

        // Mismatch between ledger and statement must be flagged for review.
        val mismatch = result.mismatch
        assertNotNull(mismatch)
        assertTrue(mismatch!!.requiresReview)
        assertEquals(Money.ofMajor("2500.00"), mismatch.discrepancy)
        assertEquals(MismatchSeverity.SIGNIFICANT, mismatch.severity)
    }

    @Test
    fun `rule 12 - classifies small discrepancy as MINOR and respects tolerance`() {
        val now = Instant.parse("2026-12-10T12:00:00Z")

        val minorMismatch = evaluator.detectMismatch(
            accountId = "bank-hdfc",
            ledgerBalance = Money.ofMajor("10005.00"),
            ledgerAsOf = now,
            statementBalance = Money.ofMajor("10000.00"),
            statementAsOf = now,
            toleranceMinorUnits = 0L,
        )
        assertNotNull(minorMismatch)
        assertEquals(MismatchSeverity.MINOR, minorMismatch!!.severity)
        assertTrue(minorMismatch.requiresReview)

        val withinTolerance = evaluator.detectMismatch(
            accountId = "bank-hdfc",
            ledgerBalance = Money.ofMajor("10005.00"),
            ledgerAsOf = now,
            statementBalance = Money.ofMajor("10000.00"),
            statementAsOf = now,
            toleranceMinorUnits = 500L,
        )
        assertNull(withinTolerance)
    }
}
