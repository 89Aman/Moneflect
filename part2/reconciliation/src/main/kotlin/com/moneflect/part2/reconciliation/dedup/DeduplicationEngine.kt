package com.moneflect.part2.reconciliation.dedup

import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.ReconciliationState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.repository.TransactionSourceRepository
import kotlin.math.abs

sealed interface DeduplicationResult {
    /** Exact same (sourceType, sourceMessageId) was already ingested; no new source row needed. */
    data class AlreadyIngested(
        val existingTransaction: NormalizedTransaction,
        val existingSource: TransactionSource,
    ) : DeduplicationResult

    /** Matched an existing transaction from another source (e.g., Gmail + Notification); caller attaches new source row. */
    data class MergeIntoExisting(
        val updatedTransaction: NormalizedTransaction,
        val matchReason: String,
    ) : DeduplicationResult

    /** No matching existing transaction found; caller creates a new NormalizedTransaction + TransactionSource. */
    data object CreateNew : DeduplicationResult
}

/**
 * Step 3 of the Part 2 reconciliation pipeline.
 * Matches overlapping Gmail, notification, and statement events using bank transaction ID / UTR,
 * source message ID, account identity, amount, currency, and timestamp.
 *
 * Explicitly avoids merging on amount + approximate time alone (Product Plan Section 05).
 */
class DeduplicationEngine(
    private val transactionRepository: TransactionRepository,
    private val sourceRepository: TransactionSourceRepository,
    private val realtimeWindowMillis: Long = 15L * 60L * 1000L, // 15 minutes for notification <-> email
    private val statementWindowMillis: Long = 48L * 60L * 60L * 1000L, // 48 hours for statement settlement lag
) {

    suspend fun evaluate(
        candidate: ParsedEventCandidate,
        resolvedAccountId: String?,
        nowEpochMillis: Long,
    ): DeduplicationResult {
        // 1. Exact source-message idempotency check.
        val existingSource = sourceRepository.findBySourceMessageId(candidate.sourceType, candidate.sourceMessageId)
        if (existingSource != null) {
            val existingTx = transactionRepository.findById(existingSource.transactionId)
            if (existingTx != null && !existingTx.isSoftDeleted) {
                return DeduplicationResult.AlreadyIngested(existingTx, existingSource)
            }
        }

        // 2. Strong bank reference / UTR match.
        val normalizedRef = candidate.referenceId?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (normalizedRef != null) {
            val byTxRef = transactionRepository.findByReferenceId(normalizedRef)
            val bySourceRef = sourceRepository.findByBankReferenceId(normalizedRef)
                .mapNotNull { transactionRepository.findById(it.transactionId) }

            val refMatches = (byTxRef + bySourceRef)
                .distinctBy { it.id }
                .filter { !it.isSoftDeleted }
                .filter { existing -> isSameEconomicLeg(existing, candidate, resolvedAccountId) }

            val bestRefMatch = refMatches.firstOrNull()
            if (bestRefMatch != null) {
                return DeduplicationResult.MergeIntoExisting(
                    updatedTransaction = mergeMetadata(bestRefMatch, candidate, resolvedAccountId, nowEpochMillis),
                    matchReason = "Matched by bank reference/UTR ($normalizedRef)",
                )
            }
        }

        // 3. Multi-signal composite match (requires account identity + amount + currency + direction + tight window).
        // Never merges on amount + time alone without account identity.
        val hasAccountIdentity = resolvedAccountId != null || !candidate.maskedAccountSuffix.isNullOrBlank()
        if (!hasAccountIdentity) {
            return DeduplicationResult.CreateNew
        }

        val maxWindow = maxOf(realtimeWindowMillis, statementWindowMillis)
        val nearby = transactionRepository.findByTimeWindow(
            startEpochMillis = candidate.occurredAtEpochMillis - maxWindow,
            endEpochMillis = candidate.occurredAtEpochMillis + maxWindow,
        ).filter { !it.isSoftDeleted }

        val compositeMatch = nearby.firstOrNull { existing ->
            isCompositeMatch(existing, candidate, resolvedAccountId)
        }

        if (compositeMatch != null) {
            return DeduplicationResult.MergeIntoExisting(
                updatedTransaction = mergeMetadata(compositeMatch, candidate, resolvedAccountId, nowEpochMillis),
                matchReason = "Matched by account identity, amount, currency, direction, and timestamp",
            )
        }

        return DeduplicationResult.CreateNew
    }

    private fun isSameEconomicLeg(
        existing: NormalizedTransaction,
        candidate: ParsedEventCandidate,
        resolvedAccountId: String?,
    ): Boolean {
        if (existing.amountMinor != candidate.amountMinor) return false
        if (!existing.currency.equals(candidate.currency, ignoreCase = true)) return false
        // Opposing direction with same reference is a transfer/card-repayment counterpart leg, NOT a duplicate!
        if (existing.direction != candidate.direction) return false

        // If both specify an account or suffix, they must agree so two distinct accounts aren't merged.
        if (existing.accountId != null && resolvedAccountId != null && existing.accountId != resolvedAccountId) {
            return false
        }
        if (existing.maskedAccountSuffix != null &&
            candidate.maskedAccountSuffix != null &&
            existing.maskedAccountSuffix != candidate.maskedAccountSuffix
        ) {
            return false
        }
        return true
    }

    private fun isCompositeMatch(
        existing: NormalizedTransaction,
        candidate: ParsedEventCandidate,
        resolvedAccountId: String?,
    ): Boolean {
        if (existing.amountMinor != candidate.amountMinor) return false
        if (!existing.currency.equals(candidate.currency, ignoreCase = true)) return false
        if (existing.direction != candidate.direction) return false

        // If both have distinct non-null bank references, they are distinct transactions.
        if (!existing.referenceId.isNullOrBlank() &&
            !candidate.referenceId.isNullOrBlank() &&
            !existing.referenceId.equals(candidate.referenceId, ignoreCase = true)
        ) {
            return false
        }

        // Account identity MUST match explicitly.
        val sameAccountId = existing.accountId != null && resolvedAccountId != null &&
            existing.accountId == resolvedAccountId
        val sameSuffix = !existing.maskedAccountSuffix.isNullOrBlank() &&
            !candidate.maskedAccountSuffix.isNullOrBlank() &&
            existing.maskedAccountSuffix == candidate.maskedAccountSuffix
        if (!sameAccountId && !sameSuffix) return false

        // Time window depends on whether either record is from a statement (which has settlement lag).
        val involvesStatement = existing.primarySourceType in setOf(SourceType.STATEMENT_CSV, SourceType.STATEMENT_PDF) ||
            candidate.sourceType in setOf(SourceType.STATEMENT_CSV, SourceType.STATEMENT_PDF)
        val allowedWindow = if (involvesStatement) statementWindowMillis else realtimeWindowMillis
        val timeDelta = abs(existing.occurredAtEpochMillis - candidate.occurredAtEpochMillis)
        if (timeDelta > allowedWindow) return false

        // Merchant compatibility check when both merchants are specific.
        return merchantsCompatible(existing.merchant, candidate.merchant)
    }

    private fun merchantsCompatible(a: String, b: String): Boolean {
        val generic = setOf("upi payment", "hdfc transaction", "icici transaction", "sbi transaction", "bank statement entry")
        val normA = normalizeTokens(a)
        val normB = normalizeTokens(b)
        if (a.lowercase() in generic || b.lowercase() in generic) return true
        if (normA.isEmpty() || normB.isEmpty()) return true
        return normA.any { tokenA ->
            normB.any { tokenB -> tokenA == tokenB || tokenA.contains(tokenB) || tokenB.contains(tokenA) }
        }
    }

    private fun normalizeTokens(merchant: String): Set<String> =
        merchant.lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 3 }
            .toSet()

    private fun mergeMetadata(
        existing: NormalizedTransaction,
        candidate: ParsedEventCandidate,
        resolvedAccountId: String?,
        nowEpochMillis: Long,
    ): NormalizedTransaction {
        // Enrich missing metadata while preserving user-confirmed category and existing primary identity.
        val nextReconciliationState = if (existing.reconciliationState == ReconciliationState.TRANSFER_LINKED) {
            ReconciliationState.TRANSFER_LINKED
        } else {
            ReconciliationState.DUPLICATE_MERGED
        }
        return existing.copy(
            accountId = existing.accountId ?: resolvedAccountId,
            maskedAccountSuffix = existing.maskedAccountSuffix ?: candidate.maskedAccountSuffix,
            referenceId = existing.referenceId ?: candidate.referenceId?.uppercase(),
            reconciliationState = nextReconciliationState,
            updatedAtEpochMillis = nowEpochMillis,
        )
    }
}
