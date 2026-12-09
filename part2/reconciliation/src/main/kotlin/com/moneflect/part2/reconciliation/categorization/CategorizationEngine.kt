package com.moneflect.part2.reconciliation.categorization

import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.CategoryRepository
import com.moneflect.part2.contracts.repository.MerchantRuleRepository
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.LocalAiFallbackService
import java.util.UUID

data class CategorizationResult(
    val transaction: NormalizedTransaction,
    val matchedRuleId: String? = null,
    val usedAiFallback: Boolean = false,
)

/**
 * Step 5 of the Part 2 reconciliation pipeline.
 * Enforces strict categorization precedence:
 *   1. Existing user-confirmed category (`userConfirmedCategoryId`) — never overwritten by rules or AI.
 *   2. Saved user `merchant_rules` — always outrank local AI.
 *   3. Local AI fallback (only when available and no merchant rule matched) — sets `categoryId` only.
 *   4. Otherwise marks `NEEDS_USER_INPUT`.
 */
class CategorizationEngine(
    private val transactionRepository: TransactionRepository,
    private val merchantRuleRepository: MerchantRuleRepository,
    private val categoryRepository: CategoryRepository,
    private val auditEventRepository: AuditEventRepository,
    private val localAiFallbackService: LocalAiFallbackService? = null,
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
) {

    suspend fun categorize(transaction: NormalizedTransaction): CategorizationResult {
        // 1. User-confirmed category is immutable to automated passes.
        if (transaction.userConfirmedCategoryId != null) {
            return CategorizationResult(
                transaction = transaction.copy(categorizationState = CategorizationState.USER_CONFIRMED),
            )
        }

        // Non-expense accounting movements (internal transfers, card repayments) do not require expense categorization.
        if (transaction.type in setOf(
                TransactionType.INTERNAL_TRANSFER,
                TransactionType.CREDIT_CARD_REPAYMENT,
                TransactionType.FD_DEPOSIT,
                TransactionType.FD_MATURITY,
            )
        ) {
            return CategorizationResult(transaction = transaction)
        }

        val normalizedMerchant = normalizeMerchantKey(transaction.merchant)

        // 2. Saved merchant rules always outrank AI.
        val matchedRule = findBestMerchantRule(normalizedMerchant)
        if (matchedRule != null) {
            val now = clock.nowEpochMillis()
            val updated = transaction.copy(
                categoryId = matchedRule.categoryId,
                categorizationState = CategorizationState.RULE_MATCHED,
                updatedAtEpochMillis = now,
            )
            return CategorizationResult(
                transaction = updated,
                matchedRuleId = matchedRule.id,
                usedAiFallback = false,
            )
        }

        // 3. On-device AI fallback only when no rule matched and AI is available.
        if (localAiFallbackService != null && localAiFallbackService.isAvailable()) {
            val availableCategories = categoryRepository.findAll()
            if (availableCategories.isNotEmpty()) {
                val suggestion = localAiFallbackService.suggestCategory(
                    merchant = transaction.merchant,
                    amountMinor = transaction.amountMinor,
                    currency = transaction.currency,
                    direction = transaction.direction,
                    availableCategories = availableCategories,
                )
                if (suggestion != null && availableCategories.any { it.id == suggestion.categoryId }) {
                    val now = clock.nowEpochMillis()
                    val updated = transaction.copy(
                        categoryId = suggestion.categoryId,
                        categorizationState = CategorizationState.AI_SUGGESTED,
                        updatedAtEpochMillis = now,
                    )
                    return CategorizationResult(
                        transaction = updated,
                        usedAiFallback = true,
                    )
                }
            }
        }

        // 4. Unknown category -> needs user input.
        return CategorizationResult(
            transaction = transaction.copy(
                categorizationState = CategorizationState.NEEDS_USER_INPUT,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            ),
        )
    }

    /**
     * Persists an explicit user category correction separately in `userConfirmedCategoryId`,
     * writes an audit event, and optionally saves a user-approved `MerchantRule`.
     */
    suspend fun applyUserCorrection(
        transactionId: String,
        newCategoryId: String,
        rememberMerchantRule: Boolean,
        actor: String = "user",
    ): NormalizedTransaction {
        val existing = requireNotNull(transactionRepository.findById(transactionId)) {
            "Transaction not found: $transactionId"
        }
        requireNotNull(categoryRepository.findById(newCategoryId)) {
            "Category not found: $newCategoryId"
        }

        val now = clock.nowEpochMillis()
        val previousCategory = existing.effectiveCategoryId ?: "UNCATEGORIZED"

        transactionRepository.updateCategory(
            transactionId = transactionId,
            categoryId = newCategoryId,
            state = CategorizationState.USER_CONFIRMED,
            isUserConfirmed = true,
            updatedAtEpochMillis = now,
        )

        val updated = existing.copy(
            userConfirmedCategoryId = newCategoryId,
            categorizationState = CategorizationState.USER_CONFIRMED,
            updatedAtEpochMillis = now,
        )

        auditEventRepository.record(
            AuditEvent(
                id = "audit_${UUID.randomUUID()}",
                entityType = "transaction",
                entityId = transactionId,
                action = "USER_CATEGORY_OVERRIDE",
                actor = actor,
                summary = "Category changed from $previousCategory to $newCategoryId",
                createdAtEpochMillis = now,
            ),
        )

        if (rememberMerchantRule) {
            val merchantKey = normalizeMerchantKey(existing.merchant)
            val existingRule = merchantRuleRepository.findMatching(merchantKey)
            val rule = if (existingRule != null) {
                existingRule.copy(
                    categoryId = newCategoryId,
                    isUserApproved = true,
                    priority = maxOf(existingRule.priority, USER_RULE_PRIORITY),
                    updatedAtEpochMillis = now,
                )
            } else {
                MerchantRule(
                    id = "rule_${UUID.randomUUID()}",
                    merchantPattern = merchantKey,
                    categoryId = newCategoryId,
                    isUserApproved = true,
                    priority = USER_RULE_PRIORITY,
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                )
            }
            merchantRuleRepository.upsert(rule)
            auditEventRepository.record(
                AuditEvent(
                    id = "audit_${UUID.randomUUID()}",
                    entityType = "merchant_rule",
                    entityId = rule.id,
                    action = "MERCHANT_RULE_SAVED",
                    actor = actor,
                    summary = "Remembered merchant '$merchantKey' -> $newCategoryId",
                    createdAtEpochMillis = now,
                ),
            )
        }

        return updated
    }

    /**
     * Attempts to apply an AI suggestion to an existing transaction.
     * Strictly refuses to overwrite an explicit user-confirmed category or a user-approved merchant rule.
     */
    suspend fun applyAiSuggestionIfAllowed(
        transactionId: String,
        suggestedCategoryId: String,
    ): NormalizedTransaction {
        val existing = requireNotNull(transactionRepository.findById(transactionId)) {
            "Transaction not found: $transactionId"
        }
        // Invariant: AI NEVER overwrites user corrections or user-approved merchant rules.
        if (existing.userConfirmedCategoryId != null ||
            existing.categorizationState == CategorizationState.USER_CONFIRMED ||
            existing.categorizationState == CategorizationState.RULE_MATCHED
        ) {
            return existing
        }

        val normalizedMerchant = normalizeMerchantKey(existing.merchant)
        if (findBestMerchantRule(normalizedMerchant) != null) {
            return existing
        }

        val now = clock.nowEpochMillis()
        transactionRepository.updateCategory(
            transactionId = transactionId,
            categoryId = suggestedCategoryId,
            state = CategorizationState.AI_SUGGESTED,
            isUserConfirmed = false,
            updatedAtEpochMillis = now,
        )
        return existing.copy(
            categoryId = suggestedCategoryId,
            categorizationState = CategorizationState.AI_SUGGESTED,
            updatedAtEpochMillis = now,
        )
    }

    private suspend fun findBestMerchantRule(normalizedMerchant: String): MerchantRule? {
        val direct = merchantRuleRepository.findMatching(normalizedMerchant)
        val allRules = merchantRuleRepository.findAll()
        val matching = allRules.filter { rule ->
            val pattern = normalizeMerchantKey(rule.merchantPattern)
            pattern.isNotBlank() && (normalizedMerchant == pattern || normalizedMerchant.contains(pattern))
        }
        val candidates = listOfNotNull(direct) + matching
        return candidates
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<MerchantRule> { it.isUserApproved }
                    .thenByDescending { it.priority }
                    .thenByDescending { it.merchantPattern.length },
            )
            .firstOrNull()
    }

    companion object {
        const val USER_RULE_PRIORITY: Int = 1000

        fun normalizeMerchantKey(merchant: String): String {
            return merchant.lowercase()
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
    }
}
