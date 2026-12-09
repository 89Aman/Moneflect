package com.moneflect.app.domain.engine

import com.moneflect.app.domain.model.AccountBalanceInput
import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.domain.model.BalanceEvaluationResult
import com.moneflect.app.domain.model.BalanceSnapshot
import com.moneflect.app.domain.model.BalanceSource
import com.moneflect.app.domain.model.LedgerMismatch
import com.moneflect.app.domain.model.MismatchSeverity
import com.moneflect.app.domain.model.Money
import java.time.Instant
import kotlin.math.abs

/**
 * Evaluates balance confidence (CONFIRMED, STATEMENT_BASED, ESTIMATED) with timestamps
 * and flags mismatches between ledger-derived balances and statement balances for review.
 */
class BalanceConfidenceEvaluator(
    private val minorMismatchThresholdMinorUnits: Long = DEFAULT_MINOR_MISMATCH_THRESHOLD_MINOR_UNITS,
) {

    fun evaluate(
        input: AccountBalanceInput,
        mismatchToleranceMinorUnits: Long = 0L,
    ): BalanceEvaluationResult {
        require(mismatchToleranceMinorUnits >= 0L) {
            "Mismatch tolerance must be non-negative"
        }

        val snapshot = resolveBestSnapshot(input)
        val mismatch = if (input.statementBalance != null && input.statementAsOf != null) {
            detectMismatch(
                accountId = input.accountId,
                ledgerBalance = input.ledgerBalance,
                ledgerAsOf = input.ledgerUpdatedAt,
                statementBalance = input.statementBalance,
                statementAsOf = input.statementAsOf,
                toleranceMinorUnits = mismatchToleranceMinorUnits,
            )
        } else {
            null
        }

        return BalanceEvaluationResult(
            snapshot = snapshot,
            mismatch = mismatch,
        )
    }

    fun detectMismatch(
        accountId: String,
        ledgerBalance: Money,
        ledgerAsOf: Instant,
        statementBalance: Money,
        statementAsOf: Instant,
        toleranceMinorUnits: Long = 0L,
    ): LedgerMismatch? {
        require(toleranceMinorUnits >= 0L) {
            "Mismatch tolerance must be non-negative"
        }
        val discrepancy = ledgerBalance - statementBalance
        val absDiff = abs(discrepancy.minorUnits)
        if (absDiff <= toleranceMinorUnits) {
            return null
        }

        val severity = if (absDiff <= minorMismatchThresholdMinorUnits) {
            MismatchSeverity.MINOR
        } else {
            MismatchSeverity.SIGNIFICANT
        }

        return LedgerMismatch(
            accountId = accountId,
            ledgerBalance = ledgerBalance,
            statementBalance = statementBalance,
            discrepancy = discrepancy,
            statementAsOf = statementAsOf,
            ledgerAsOf = ledgerAsOf,
            severity = severity,
            requiresReview = true,
        )
    }

    private fun resolveBestSnapshot(input: AccountBalanceInput): BalanceSnapshot {
        val confirmedAt = input.lastConfirmedAt
        val confirmedBalance = input.lastConfirmedBalance
        val statementAt = input.statementAsOf
        val statementBalance = input.statementBalance

        val isConfirmedFreshest = confirmedBalance != null &&
            confirmedAt != null &&
            !confirmedAt.isBefore(input.ledgerUpdatedAt) &&
            (statementAt == null || !confirmedAt.isBefore(statementAt))

        if (isConfirmedFreshest) {
            return BalanceSnapshot(
                accountId = input.accountId,
                accountType = input.accountType,
                balance = confirmedBalance!!,
                confidence = BalanceConfidence.CONFIRMED,
                source = BalanceSource.USER_CONFIRMED,
                asOf = confirmedAt!!,
            )
        }

        val isStatementFreshest = statementBalance != null &&
            statementAt != null &&
            !statementAt.isBefore(input.ledgerUpdatedAt)

        if (isStatementFreshest) {
            val source = if (input.accountType == AccountType.CREDIT_CARD) {
                BalanceSource.CARD_STATEMENT
            } else {
                BalanceSource.BANK_STATEMENT
            }
            return BalanceSnapshot(
                accountId = input.accountId,
                accountType = input.accountType,
                balance = statementBalance!!,
                confidence = BalanceConfidence.STATEMENT_BASED,
                source = source,
                asOf = statementAt!!,
            )
        }

        return BalanceSnapshot(
            accountId = input.accountId,
            accountType = input.accountType,
            balance = input.ledgerBalance,
            confidence = BalanceConfidence.ESTIMATED,
            source = BalanceSource.LEDGER_CALCULATED,
            asOf = input.ledgerUpdatedAt,
        )
    }

    companion object {
        /** ₹10.00 (1000 paise) default boundary between MINOR and SIGNIFICANT mismatch. */
        const val DEFAULT_MINOR_MISMATCH_THRESHOLD_MINOR_UNITS = 1000L
    }
}
