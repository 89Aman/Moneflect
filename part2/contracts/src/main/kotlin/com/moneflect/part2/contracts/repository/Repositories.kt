package com.moneflect.part2.contracts.repository

import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionSource

interface TransactionRepository {
    suspend fun findById(id: String): NormalizedTransaction?
    suspend fun findByReferenceId(referenceId: String): List<NormalizedTransaction>
    suspend fun findByTimeWindow(startEpochMillis: Long, endEpochMillis: Long): List<NormalizedTransaction>
    suspend fun findAllActive(): List<NormalizedTransaction>
    suspend fun upsert(transaction: NormalizedTransaction)
    suspend fun updateCategory(
        transactionId: String,
        categoryId: String,
        state: CategorizationState,
        isUserConfirmed: Boolean,
        updatedAtEpochMillis: Long,
    )
}

interface TransactionSourceRepository {
    suspend fun findBySourceMessageId(sourceType: SourceType, sourceMessageId: String): TransactionSource?
    suspend fun findByTransactionId(transactionId: String): List<TransactionSource>
    suspend fun findByBankReferenceId(bankReferenceId: String): List<TransactionSource>
    suspend fun insert(source: TransactionSource)
}

interface MerchantRuleRepository {
    suspend fun findAll(): List<MerchantRule>
    suspend fun findMatching(normalizedMerchant: String): MerchantRule?
    suspend fun upsert(rule: MerchantRule)
}

interface CategoryRepository {
    suspend fun findAll(): List<Category>
    suspend fun findById(id: String): Category?
    suspend fun upsert(category: Category)
}

interface AuditEventRepository {
    suspend fun record(event: AuditEvent)
    suspend fun findByEntity(entityType: String, entityId: String): List<AuditEvent>
    suspend fun findAll(): List<AuditEvent>
}

interface SourceSyncStateRepository {
    suspend fun get(sourceType: SourceType): SourceSyncState?
    suspend fun getAll(): List<SourceSyncState>
    suspend fun upsert(state: SourceSyncState)
}
