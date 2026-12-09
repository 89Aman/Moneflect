package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

data class TransactionFilter(
    val query: String? = null,
    val accountId: String? = null,
    val categoryId: String? = null,
    val transactionType: String? = null,
    val direction: String? = null,
    val fromDate: Long? = null,
    val toDate: Long? = null
)

class TransactionRepository(
    private val transactionDao: TransactionDao,
    private val auditEventDao: AuditEventDao,
    private val merchantRuleDao: MerchantRuleDao? = null,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    fun observeRecent(limit: Int = 20): Flow<List<TransactionEntity>> =
        transactionDao.observeRecent(limit)

    fun observeAwaitingReview(): Flow<List<TransactionEntity>> =
        transactionDao.observeAwaitingReview()

    fun observeFiltered(filter: TransactionFilter): Flow<List<TransactionEntity>> =
        transactionDao.searchFiltered(
            query = filter.query,
            accountId = filter.accountId,
            categoryId = filter.categoryId,
            transactionType = filter.transactionType,
            direction = filter.direction,
            fromDate = filter.fromDate,
            toDate = filter.toDate
        )

    fun observeByAccount(accountId: String): Flow<List<TransactionEntity>> =
        transactionDao.observeByAccount(accountId)

    fun observeByCreditCard(creditCardId: String): Flow<List<TransactionEntity>> =
        transactionDao.observeByCreditCard(creditCardId)

    fun observePeriodIncomeMinor(fromDate: Long, toDate: Long): Flow<Long> =
        transactionDao.observePeriodIncomeMinor(fromDate, toDate)

    fun observePeriodNetExpenseMinor(fromDate: Long, toDate: Long): Flow<Long> =
        transactionDao.observePeriodNetExpenseMinor(fromDate, toDate)

    suspend fun getById(id: String): TransactionEntity? = transactionDao.getById(id)

    suspend fun getSourcesForTransaction(transactionId: String): List<TransactionSourceEntity> =
        transactionDao.getSourcesForTransaction(transactionId)

    suspend fun createTransaction(
        transaction: TransactionEntity,
        source: TransactionSourceEntity? = null
    ): TransactionEntity {
        require(transaction.amountMinor >= 0L) { "Transaction amountMinor must be non-negative." }
        val now = clockMs()
        val toSave = transaction.copy(createdAt = now, updatedAt = now, isDeleted = false)
        transactionDao.upsert(toSave)
        if (source != null) {
            transactionDao.insertSource(source.copy(transactionId = toSave.id))
        }
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.TRANSACTION,
                entityId = toSave.id,
                action = AuditActions.CREATE,
                newValueSummary = summarize(toSave),
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return toSave
    }

    suspend fun updateTransaction(
        updated: TransactionEntity,
        reason: String? = null
    ): TransactionEntity {
        require(updated.amountMinor >= 0L) { "Transaction amountMinor must be non-negative." }
        val now = clockMs()
        val previous = transactionDao.getById(updated.id)
        val saved = updated.copy(updatedAt = now)
        transactionDao.upsert(saved)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.TRANSACTION,
                entityId = saved.id,
                action = AuditActions.UPDATE,
                previousValueSummary = previous?.let(::summarize),
                newValueSummary = summarize(saved),
                reason = reason,
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return saved
    }

    suspend fun overrideCategory(
        transactionId: String,
        newCategoryId: String,
        rememberMerchantRule: Boolean = false,
        reason: String? = null
    ): TransactionEntity {
        val existing = requireNotNull(transactionDao.getById(transactionId)) {
            "Transaction $transactionId not found."
        }
        val now = clockMs()
        val updated = existing.copy(
            categoryId = newCategoryId,
            categorizationState = CategorizationStates.USER_CONFIRMED,
            updatedAt = now
        )
        transactionDao.upsert(updated)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.TRANSACTION,
                entityId = transactionId,
                action = AuditActions.CATEGORY_OVERRIDE,
                previousValueSummary = "category=${existing.categoryId},state=${existing.categorizationState}",
                newValueSummary = "category=$newCategoryId,state=${CategorizationStates.USER_CONFIRMED}",
                reason = reason,
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        if (rememberMerchantRule && merchantRuleDao != null) {
            val pattern = existing.merchantOrDescription.trim().lowercase()
            if (pattern.isNotEmpty()) {
                val existingRule = merchantRuleDao.getByPattern(pattern)
                val rule = MerchantRuleEntity(
                    id = existingRule?.id ?: UUID.randomUUID().toString(),
                    merchantPattern = pattern,
                    matchType = "CONTAINS",
                    categoryId = newCategoryId,
                    defaultTransactionType = existing.transactionType,
                    isUserApproved = true,
                    priority = 10,
                    createdAt = existingRule?.createdAt ?: now,
                    updatedAt = now
                )
                merchantRuleDao.upsert(rule)
                auditEventDao.insert(
                    AuditEventEntity(
                        id = UUID.randomUUID().toString(),
                        entityType = AuditEntityTypes.MERCHANT_RULE,
                        entityId = rule.id,
                        action = if (existingRule == null) AuditActions.CREATE else AuditActions.UPDATE,
                        newValueSummary = "pattern=$pattern,category=$newCategoryId",
                        actor = AuditActors.USER,
                        createdAt = now
                    )
                )
            }
        }
        return updated
    }

    suspend fun softDeleteTransaction(transactionId: String, reason: String? = null) {
        val now = clockMs()
        val previous = transactionDao.getById(transactionId)
        transactionDao.softDelete(transactionId, now)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.TRANSACTION,
                entityId = transactionId,
                action = AuditActions.SOFT_DELETE,
                previousValueSummary = previous?.let(::summarize),
                newValueSummary = "isDeleted=true",
                reason = reason,
                actor = AuditActors.USER,
                createdAt = now
            )
        )
    }

    private fun summarize(tx: TransactionEntity): String =
        "amount=${tx.amountMinor}${tx.currency},type=${tx.transactionType},dir=${tx.direction}," +
            "merchant=${tx.merchantOrDescription},cat=${tx.categoryId},acct=${tx.accountId}"
}
