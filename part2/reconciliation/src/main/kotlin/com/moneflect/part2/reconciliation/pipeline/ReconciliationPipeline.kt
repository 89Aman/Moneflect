package com.moneflect.part2.reconciliation.pipeline

import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.repository.CategoryRepository
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.repository.TransactionSourceRepository
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.FinancialEventProcessor
import com.moneflect.part2.contracts.service.LocalAiFallbackService
import com.moneflect.part2.contracts.service.ProcessingOutcome
import com.moneflect.part2.reconciliation.categorization.CategorizationEngine
import com.moneflect.part2.reconciliation.categorization.CategorizationNotificationBuilder
import com.moneflect.part2.reconciliation.categorization.CategorizationNotificationPayload
import com.moneflect.part2.reconciliation.dedup.DeduplicationEngine
import com.moneflect.part2.reconciliation.dedup.DeduplicationResult
import com.moneflect.part2.reconciliation.filter.FilterDecision
import com.moneflect.part2.reconciliation.filter.LocalFinancialEventFilter
import com.moneflect.part2.reconciliation.filter.SensitiveDataGuard
import com.moneflect.part2.reconciliation.parser.DeterministicParserRegistry
import com.moneflect.part2.reconciliation.transfer.TransferAndCardMatcher
import java.util.UUID

/**
 * End-to-end Part 2 reconciliation pipeline implementing [FinancialEventProcessor].
 *
 * Strict execution order (docs/plan/02-part-2.md Section 3):
 *  1. Local financial event filter (discard non-financial & block OTP/PIN/password/CVV/auth codes)
 *  2. Deterministic Kotlin/regex parsers first (AI fallback only if deterministic parsing fails or is ambiguous)
 *  3. Transfer & credit card repayment matching
 *  4. Reference-based deduplication (1 NormalizedTransaction linked to N TransactionSource rows)
 *  5. Categorization & merchant_rules engine + privacy-safe notification payload emission
 */
class ReconciliationPipeline(
    private val eventFilter: LocalFinancialEventFilter,
    private val parserRegistry: DeterministicParserRegistry,
    private val transferAndCardMatcher: TransferAndCardMatcher,
    private val deduplicationEngine: DeduplicationEngine,
    private val categorizationEngine: CategorizationEngine,
    private val transactionRepository: TransactionRepository,
    private val transactionSourceRepository: TransactionSourceRepository,
    private val categoryRepository: CategoryRepository,
    private val notificationBuilder: CategorizationNotificationBuilder = CategorizationNotificationBuilder(),
    private val localAiFallbackService: LocalAiFallbackService? = null,
    private val askAfterEveryExpenseProvider: () -> Boolean = { false },
    private val onNotificationPayload: (CategorizationNotificationPayload) -> Unit = {},
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
) : FinancialEventProcessor {

    override suspend fun process(event: RawFinancialEvent): ProcessingOutcome {
        // Step 1: Local filter & strict sensitive-auth guard.
        val filtered = when (val decision = eventFilter.evaluate(event)) {
            is FilterDecision.Discarded -> return ProcessingOutcome.Discarded(decision.reason)
            is FilterDecision.Allowed -> decision
        }

        // Step 2: Deterministic parser first; local AI fallback only if deterministic parsing fails or is ambiguous.
        var candidate = parserRegistry.parse(
            event = event,
            sanitizedText = filtered.sanitizedText,
            sanitizedSubject = filtered.sanitizedSubject,
        )

        if (candidate == null || candidate.isAmbiguous) {
            val aiCandidate = tryAiFallbackParse(event, filtered)
            if (aiCandidate != null && !aiCandidate.isAmbiguous) {
                candidate = aiCandidate
            } else {
                return ProcessingOutcome.NeedsReview(
                    candidate = candidate ?: aiCandidate,
                    reason = "Deterministic parser could not unambiguously extract transaction fields",
                )
            }
        }

        // Defense-in-depth validation: never persist raw auth tokens or invalid financial fields.
        if (SensitiveDataGuard.containsSensitiveAuthData(candidate.merchant) ||
            (candidate.description != null && SensitiveDataGuard.containsSensitiveAuthData(candidate.description!!))
        ) {
            return ProcessingOutcome.Discarded("Blocked sensitive authentication content in parsed candidate")
        }

        val now = clock.nowEpochMillis()

        // Step 3: Resolve account and classify internal transfers / credit card repayments.
        val transferOutcome = transferAndCardMatcher.classifyAndMatch(candidate, now)

        // Step 4: Reference-based deduplication.
        when (val dedup = deduplicationEngine.evaluate(candidate, transferOutcome.resolvedAccountId, now)) {
            is DeduplicationResult.AlreadyIngested -> {
                return ProcessingOutcome.Accepted(
                    transactionId = dedup.existingTransaction.id,
                    sourceId = dedup.existingSource.id,
                    isMerged = true,
                )
            }

            is DeduplicationResult.MergeIntoExisting -> {
                val mergedTx = dedup.updatedTransaction
                transactionRepository.upsert(mergedTx)

                val newSource = TransactionSource(
                    id = "src_${UUID.randomUUID()}",
                    transactionId = mergedTx.id,
                    sourceType = candidate.sourceType,
                    sourceMessageId = candidate.sourceMessageId,
                    sourceOrigin = candidate.sourceOrigin,
                    bankReferenceId = candidate.referenceId,
                    capturedAtEpochMillis = now,
                )
                transactionSourceRepository.insert(newSource)

                return ProcessingOutcome.Accepted(
                    transactionId = mergedTx.id,
                    sourceId = newSource.id,
                    isMerged = true,
                )
            }

            DeduplicationResult.CreateNew -> {
                val txId = "tx_${UUID.randomUUID()}"
                val baseTransaction = NormalizedTransaction(
                    id = txId,
                    amountMinor = candidate.amountMinor,
                    currency = candidate.currency,
                    direction = candidate.direction,
                    type = transferOutcome.resolvedType,
                    merchant = candidate.merchant,
                    description = candidate.description,
                    accountId = transferOutcome.resolvedAccountId,
                    maskedAccountSuffix = candidate.maskedAccountSuffix,
                    counterpartyAccountId = transferOutcome.counterpartyAccountId,
                    referenceId = candidate.referenceId,
                    occurredAtEpochMillis = candidate.occurredAtEpochMillis,
                    primarySourceType = candidate.sourceType,
                    primarySourceReference = candidate.sourceMessageId,
                    reconciliationState = transferOutcome.reconciliationState,
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                )

                // Step 5: Categorization & merchant_rules engine.
                val categorized = categorizationEngine.categorize(baseTransaction).transaction

                // Persist linked counterpart update first (for internal transfers / card repayments).
                transferOutcome.linkedCounterpartTransaction?.let { counterpart ->
                    transactionRepository.upsert(counterpart)
                }

                transactionRepository.upsert(categorized)

                val source = TransactionSource(
                    id = "src_${UUID.randomUUID()}",
                    transactionId = categorized.id,
                    sourceType = candidate.sourceType,
                    sourceMessageId = candidate.sourceMessageId,
                    sourceOrigin = candidate.sourceOrigin,
                    bankReferenceId = candidate.referenceId,
                    capturedAtEpochMillis = now,
                )
                transactionSourceRepository.insert(source)

                // Emit privacy-safe categorization notification payload when needed.
                val notificationPayload = notificationBuilder.buildIfNeeded(
                    transaction = categorized,
                    availableCategories = categoryRepository.findAll(),
                    askAfterEveryExpense = askAfterEveryExpenseProvider(),
                )
                if (notificationPayload != null) {
                    onNotificationPayload(notificationPayload)
                }

                return ProcessingOutcome.Accepted(
                    transactionId = categorized.id,
                    sourceId = source.id,
                    isMerged = false,
                )
            }
        }
    }

    private suspend fun tryAiFallbackParse(
        event: RawFinancialEvent,
        filtered: FilterDecision.Allowed,
    ): ParsedEventCandidate? {
        if (localAiFallbackService == null || !localAiFallbackService.isAvailable()) return null
        val redactedSummary = buildString {
            if (!filtered.sanitizedSubject.isNullOrBlank()) {
                append(SensitiveDataGuard.redact(filtered.sanitizedSubject))
                append(" | ")
            }
            append(SensitiveDataGuard.redact(filtered.sanitizedText))
        }.take(512)

        return localAiFallbackService.parseAmbiguousEvent(
            redactedSummary = redactedSummary,
            sourceType = event.sourceType,
            receivedAtEpochMillis = event.receivedAtEpochMillis,
        )
    }
}
