package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {

    @Upsert
    suspend fun upsert(transaction: TransactionEntity)

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE is_deleted = 0
        ORDER BY transaction_date DESC, created_at DESC
        LIMIT :limit
        """
    )
    fun observeRecent(limit: Int = 20): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE is_deleted = 0
          AND (categorization_state = 'NEEDS_REVIEW' OR reconciliation_state IN ('DUPLICATE_SUSPECTED', 'MISMATCH'))
        ORDER BY transaction_date DESC
        """
    )
    fun observeAwaitingReview(): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE is_deleted = 0
          AND (:query IS NULL OR :query = ''
               OR LOWER(merchant_or_description) LIKE '%' || LOWER(:query) || '%'
               OR LOWER(COALESCE(notes, '')) LIKE '%' || LOWER(:query) || '%'
               OR LOWER(COALESCE(tags, '')) LIKE '%' || LOWER(:query) || '%')
          AND (:accountId IS NULL OR account_id = :accountId OR counterparty_account_id = :accountId)
          AND (:categoryId IS NULL OR category_id = :categoryId)
          AND (:transactionType IS NULL OR transaction_type = :transactionType)
          AND (:direction IS NULL OR direction = :direction)
          AND (:fromDate IS NULL OR transaction_date >= :fromDate)
          AND (:toDate IS NULL OR transaction_date <= :toDate)
        ORDER BY transaction_date DESC, created_at DESC
        """
    )
    fun searchFiltered(
        query: String? = null,
        accountId: String? = null,
        categoryId: String? = null,
        transactionType: String? = null,
        direction: String? = null,
        fromDate: Long? = null,
        toDate: Long? = null
    ): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE is_deleted = 0 AND (account_id = :accountId OR counterparty_account_id = :accountId)
        ORDER BY transaction_date DESC
        """
    )
    fun observeByAccount(accountId: String): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE is_deleted = 0 AND credit_card_id = :creditCardId
        ORDER BY transaction_date DESC
        """
    )
    fun observeByCreditCard(creditCardId: String): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT COALESCE(SUM(amount_minor), 0)
        FROM transactions
        WHERE is_deleted = 0
          AND transaction_type IN ('INCOME', 'FD_INTEREST')
          AND (category_id IS NULL OR category_id != 'cat_self_transfer')
          AND transaction_date >= :fromDate
          AND transaction_date <= :toDate
        """
    )
    fun observePeriodIncomeMinor(fromDate: Long, toDate: Long): Flow<Long>

    @Query(
        """
        SELECT COALESCE(
            SUM(
                CASE
                    WHEN transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE') THEN amount_minor
                    WHEN transaction_type = 'REFUND' THEN -amount_minor
                    ELSE 0
                END
            ),
            0
        )
        FROM transactions
        WHERE is_deleted = 0
          AND transaction_type != 'INTERNAL_TRANSFER'
          AND (category_id IS NULL OR category_id != 'cat_self_transfer')
          AND transaction_date >= :fromDate
          AND transaction_date <= :toDate
        """
    )
    fun observePeriodNetExpenseMinor(fromDate: Long, toDate: Long): Flow<Long>

    @Query("UPDATE transactions SET is_deleted = 1, updated_at = :updatedAt WHERE id = :id")
    suspend fun softDelete(id: String, updatedAt: Long)

    @Query("SELECT * FROM transactions WHERE is_deleted = 0 ORDER BY transaction_date DESC")
    suspend fun getAllActive(): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSource(source: TransactionSourceEntity)

    @Query("SELECT * FROM transaction_sources WHERE transaction_id = :transactionId ORDER BY source_timestamp ASC")
    suspend fun getSourcesForTransaction(transactionId: String): List<TransactionSourceEntity>

    @Query("SELECT * FROM transaction_sources WHERE source_type = :sourceType AND external_source_id = :externalSourceId LIMIT 1")
    suspend fun getSourceByExternalId(sourceType: String, externalSourceId: String): TransactionSourceEntity?

    @Query("SELECT * FROM transaction_sources WHERE LOWER(bank_reference_id) = LOWER(:bankReferenceId)")
    suspend fun getSourcesByBankReferenceId(bankReferenceId: String): List<TransactionSourceEntity>

    @Query("SELECT external_source_id FROM transaction_sources WHERE source_type = :sourceType AND external_source_id IS NOT NULL")
    suspend fun getAllExternalSourceIds(sourceType: String): List<String>
}
