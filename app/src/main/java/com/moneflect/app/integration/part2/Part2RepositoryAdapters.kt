package com.moneflect.app.integration.part2

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.CategoryRepository
import com.moneflect.part2.contracts.repository.MerchantRuleRepository
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.repository.TransactionSourceRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class Part2TransactionRepositoryAdapter(
    private val transactionDao: TransactionDao,
    private val accountDao: AccountDao,
) : TransactionRepository {

    override suspend fun findById(id: String): NormalizedTransaction? =
        transactionDao.getById(id)?.toPart2Model()

    override suspend fun findByReferenceId(referenceId: String): List<NormalizedTransaction> {
        val normalized = referenceId.trim()
        if (normalized.isEmpty()) return emptyList()
        return transactionDao.getAllActive()
            .filter { it.sourceReference.equals(normalized, ignoreCase = true) }
            .map { it.toPart2Model() }
    }

    override suspend fun findByTimeWindow(
        startEpochMillis: Long,
        endEpochMillis: Long,
    ): List<NormalizedTransaction> =
        transactionDao.getAllActive()
            .filter { it.transactionDate in startEpochMillis..endEpochMillis }
            .map { it.toPart2Model() }

    override suspend fun findAllActive(): List<NormalizedTransaction> =
        transactionDao.getAllActive().map { it.toPart2Model() }

    override suspend fun upsert(transaction: NormalizedTransaction) {
        val existing = transactionDao.getById(transaction.id)
        val resolvedAccountId = transaction.accountId?.takeIf { it.isNotBlank() }
            ?: existing?.accountId
            ?: accountDao.getAllAccounts().firstOrNull { !it.isArchived }?.id
            ?: throw IllegalStateException("Create at least one account before syncing transactions.")
        transactionDao.upsert(
            transaction.toPart1Entity(
                resolvedAccountId = resolvedAccountId,
                existing = existing,
            ),
        )
    }

    override suspend fun updateCategory(
        transactionId: String,
        categoryId: String,
        state: CategorizationState,
        isUserConfirmed: Boolean,
        updatedAtEpochMillis: Long,
    ) {
        val existing = transactionDao.getById(transactionId) ?: return
        val mappedState = when {
            isUserConfirmed -> CategorizationStates.USER_CONFIRMED
            state == CategorizationState.RULE_MATCHED -> CategorizationStates.AUTO_RULE
            state == CategorizationState.AI_SUGGESTED -> CategorizationStates.AI_SUGGESTED
            else -> CategorizationStates.NEEDS_REVIEW
        }
        transactionDao.upsert(
            existing.copy(
                categoryId = categoryId,
                categorizationState = mappedState,
                updatedAt = updatedAtEpochMillis,
            ),
        )
    }
}

internal class Part2TransactionSourceRepositoryAdapter(
    private val transactionDao: TransactionDao,
) : TransactionSourceRepository {

    override suspend fun findBySourceMessageId(
        sourceType: SourceType,
        sourceMessageId: String,
    ): TransactionSource? {
        val expectedType = mapPart2SourceToPart1(sourceType)
        for (tx in transactionDao.getAllActive()) {
            val match = transactionDao.getSourcesForTransaction(tx.id).firstOrNull {
                it.sourceType == expectedType && it.externalSourceId == sourceMessageId
            }
            if (match != null) return match.toPart2Model()
        }
        return null
    }

    override suspend fun findByTransactionId(transactionId: String): List<TransactionSource> =
        transactionDao.getSourcesForTransaction(transactionId).map { it.toPart2Model() }

    override suspend fun findByBankReferenceId(bankReferenceId: String): List<TransactionSource> {
        val normalized = bankReferenceId.trim()
        if (normalized.isEmpty()) return emptyList()
        val matches = mutableListOf<TransactionSource>()
        for (tx in transactionDao.getAllActive()) {
            transactionDao.getSourcesForTransaction(tx.id)
                .filter { it.bankReferenceId.equals(normalized, ignoreCase = true) }
                .mapTo(matches) { it.toPart2Model() }
        }
        return matches
    }

    override suspend fun insert(source: TransactionSource) {
        transactionDao.insertSource(source.toPart1Entity())
    }
}

internal class Part2MerchantRuleRepositoryAdapter(
    private val merchantRuleDao: MerchantRuleDao,
) : MerchantRuleRepository {

    override suspend fun findAll(): List<MerchantRule> =
        merchantRuleDao.getAll().map { it.toPart2Model() }

    override suspend fun findMatching(normalizedMerchant: String): MerchantRule? {
        val needle = normalizedMerchant.trim().lowercase()
        if (needle.isEmpty()) return null
        return merchantRuleDao.getAll()
            .firstOrNull { rule -> needle.contains(rule.merchantPattern.trim().lowercase()) }
            ?.toPart2Model()
    }

    override suspend fun upsert(rule: MerchantRule) {
        merchantRuleDao.upsert(rule.toPart1Entity())
    }
}

internal class Part2CategoryRepositoryAdapter(
    private val categoryDao: CategoryDao,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : CategoryRepository {

    override suspend fun findAll(): List<Category> =
        categoryDao.getAll().map { it.toPart2Model() }

    override suspend fun findById(id: String): Category? =
        categoryDao.getById(id)?.toPart2Model()

    override suspend fun upsert(category: Category) {
        categoryDao.upsert(category.toPart1Entity(clockMs()))
    }
}

internal class Part2AuditEventRepositoryAdapter(
    private val auditEventDao: AuditEventDao,
) : AuditEventRepository {

    override suspend fun record(event: AuditEvent) {
        auditEventDao.insert(event.toPart1Entity())
    }

    override suspend fun findByEntity(entityType: String, entityId: String): List<AuditEvent> =
        auditEventDao.getAll()
            .filter { it.entityType == entityType && it.entityId == entityId }
            .map { it.toPart2Model() }

    override suspend fun findAll(): List<AuditEvent> =
        auditEventDao.getAll().map { it.toPart2Model() }
}

internal class Part2SourceSyncStateRepositoryAdapter(
    private val settingsRepository: SettingsRepository,
) : SourceSyncStateRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun get(sourceType: SourceType): SourceSyncState? {
        val raw = settingsRepository.getSetting(keyFor(sourceType)) ?: return null
        return runCatching { json.decodeFromString<SourceSyncState>(raw) }.getOrNull()
    }

    override suspend fun getAll(): List<SourceSyncState> =
        SourceType.entries.mapNotNull { get(it) }

    override suspend fun upsert(state: SourceSyncState) {
        settingsRepository.setSetting(
            key = keyFor(state.sourceType),
            value = json.encodeToString(state),
            recordAudit = false,
        )
    }

    private fun keyFor(sourceType: SourceType): String = "part2_sync_state_${sourceType.name}"
}
