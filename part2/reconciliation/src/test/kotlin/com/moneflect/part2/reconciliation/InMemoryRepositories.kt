package com.moneflect.part2.reconciliation

import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.FixedDepositNotice
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.CategoryRepository
import com.moneflect.part2.contracts.repository.MerchantRuleRepository
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.repository.TransactionSourceRepository
import com.moneflect.part2.contracts.service.AiCategorySuggestion
import com.moneflect.part2.contracts.service.LocalAiFallbackService
import com.moneflect.part2.reconciliation.categorization.CategorizationEngine
import com.moneflect.part2.reconciliation.categorization.DefaultCategories

class InMemoryTransactionRepository : TransactionRepository {
    private val store = linkedMapOf<String, NormalizedTransaction>()

    override suspend fun findById(id: String): NormalizedTransaction? = store[id]

    override suspend fun findByReferenceId(referenceId: String): List<NormalizedTransaction> =
        store.values.filter { !it.isSoftDeleted && it.referenceId.equals(referenceId, ignoreCase = true) }

    override suspend fun findByTimeWindow(startEpochMillis: Long, endEpochMillis: Long): List<NormalizedTransaction> =
        store.values.filter { !it.isSoftDeleted && it.occurredAtEpochMillis in startEpochMillis..endEpochMillis }

    override suspend fun findAllActive(): List<NormalizedTransaction> =
        store.values.filter { !it.isSoftDeleted }

    override suspend fun upsert(transaction: NormalizedTransaction) {
        store[transaction.id] = transaction
    }

    override suspend fun updateCategory(
        transactionId: String,
        categoryId: String,
        state: CategorizationState,
        isUserConfirmed: Boolean,
        updatedAtEpochMillis: Long,
    ) {
        val existing = store[transactionId] ?: return
        store[transactionId] = if (isUserConfirmed) {
            existing.copy(
                userConfirmedCategoryId = categoryId,
                categorizationState = state,
                updatedAtEpochMillis = updatedAtEpochMillis,
            )
        } else {
            existing.copy(
                categoryId = categoryId,
                categorizationState = state,
                updatedAtEpochMillis = updatedAtEpochMillis,
            )
        }
    }
}

class InMemoryTransactionSourceRepository : TransactionSourceRepository {
    private val sources = mutableListOf<TransactionSource>()

    override suspend fun findBySourceMessageId(sourceType: SourceType, sourceMessageId: String): TransactionSource? =
        sources.firstOrNull { it.sourceType == sourceType && it.sourceMessageId == sourceMessageId }

    override suspend fun findByTransactionId(transactionId: String): List<TransactionSource> =
        sources.filter { it.transactionId == transactionId }

    override suspend fun findByBankReferenceId(bankReferenceId: String): List<TransactionSource> =
        sources.filter { it.bankReferenceId.equals(bankReferenceId, ignoreCase = true) }

    override suspend fun insert(source: TransactionSource) {
        sources.add(source)
    }

    fun all(): List<TransactionSource> = sources.toList()
}

class InMemoryMerchantRuleRepository : MerchantRuleRepository {
    private val rules = linkedMapOf<String, MerchantRule>()

    override suspend fun findAll(): List<MerchantRule> = rules.values.toList()

    override suspend fun findMatching(normalizedMerchant: String): MerchantRule? =
        rules.values.firstOrNull {
            CategorizationEngine.normalizeMerchantKey(it.merchantPattern) == normalizedMerchant
        }

    override suspend fun upsert(rule: MerchantRule) {
        rules[rule.id] = rule
    }
}

class InMemoryCategoryRepository(
    initial: List<Category> = DefaultCategories.all,
) : CategoryRepository {
    private val categories = linkedMapOf<String, Category>().apply {
        initial.forEach { put(it.id, it) }
    }

    override suspend fun findAll(): List<Category> = categories.values.toList()

    override suspend fun findById(id: String): Category? = categories[id]

    override suspend fun upsert(category: Category) {
        categories[category.id] = category
    }
}

class InMemoryAuditEventRepository : AuditEventRepository {
    private val events = mutableListOf<AuditEvent>()

    override suspend fun record(event: AuditEvent) {
        events.add(event)
    }

    override suspend fun findByEntity(entityType: String, entityId: String): List<AuditEvent> =
        events.filter { it.entityType == entityType && it.entityId == entityId }

    override suspend fun findAll(): List<AuditEvent> = events.toList()
}

class FakeLocalAiFallbackService(
    var available: Boolean = true,
    var categorySuggestion: AiCategorySuggestion? = null,
    var parsedCandidate: ParsedEventCandidate? = null,
) : LocalAiFallbackService {
    var suggestCategoryCalls: Int = 0
    var parseAmbiguousCalls: Int = 0
    val receivedRedactedSummaries = mutableListOf<String>()

    override suspend fun isAvailable(): Boolean = available

    override suspend fun suggestCategory(
        merchant: String,
        amountMinor: Long,
        currency: String,
        direction: TransactionDirection,
        availableCategories: List<Category>,
    ): AiCategorySuggestion? {
        suggestCategoryCalls++
        return categorySuggestion
    }

    override suspend fun parseAmbiguousEvent(
        redactedSummary: String,
        sourceType: SourceType,
        receivedAtEpochMillis: Long,
    ): ParsedEventCandidate? {
        parseAmbiguousCalls++
        receivedRedactedSummaries.add(redactedSummary)
        return parsedCandidate
    }

    override suspend fun extractFixedDepositNotice(redactedText: String): FixedDepositNotice? = null
}
