package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CreditCardDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCard(card: CreditCardEntity)

    @Update
    suspend fun updateCard(card: CreditCardEntity)

    @Query("SELECT * FROM credit_cards WHERE id = :id LIMIT 1")
    suspend fun getCardById(id: String): CreditCardEntity?

    @Query("SELECT * FROM credit_cards WHERE is_archived = 0 ORDER BY nickname ASC")
    fun observeActiveCards(): Flow<List<CreditCardEntity>>

    @Query("SELECT * FROM credit_cards ORDER BY is_archived ASC, nickname ASC")
    suspend fun getAllCards(): List<CreditCardEntity>

    @Query("SELECT COALESCE(SUM(current_outstanding_minor), 0) FROM credit_cards WHERE is_archived = 0")
    fun observeTotalOutstandingMinor(): Flow<Long>

    @Query(
        """
        UPDATE credit_cards
        SET current_outstanding_minor = :outstandingMinor,
            last_updated_at = :updatedAt,
            updated_at = :updatedAt
        WHERE id = :cardId
        """
    )
    suspend fun updateOutstanding(cardId: String, outstandingMinor: Long, updatedAt: Long)

    // Statements
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStatement(statement: CardStatementEntity)

    @Query("SELECT * FROM card_statements WHERE id = :statementId LIMIT 1")
    suspend fun getStatementById(statementId: String): CardStatementEntity?

    @Query("SELECT * FROM card_statements WHERE credit_card_id = :cardId ORDER BY statement_date DESC")
    fun observeStatementsForCard(cardId: String): Flow<List<CardStatementEntity>>

    @Query("SELECT * FROM card_statements ORDER BY statement_date DESC")
    suspend fun getAllStatements(): List<CardStatementEntity>

    @Query(
        """
        SELECT * FROM card_statements
        WHERE status != 'PAID' AND due_date >= :fromMillis AND due_date <= :toMillis
        ORDER BY due_date ASC
        """
    )
    fun observeUpcomingStatements(fromMillis: Long, toMillis: Long): Flow<List<CardStatementEntity>>

    @Query(
        """
        UPDATE card_statements
        SET paid_amount_minor = :paidAmountMinor,
            status = :status,
            updated_at = :updatedAt
        WHERE id = :statementId
        """
    )
    suspend fun updateStatementPaymentProgress(
        statementId: String,
        paidAmountMinor: Long,
        status: String,
        updatedAt: Long
    )

    // Payments
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPayment(payment: CardPaymentEntity)

    @Query("SELECT * FROM card_payments WHERE credit_card_id = :cardId ORDER BY payment_date DESC")
    fun observePaymentsForCard(cardId: String): Flow<List<CardPaymentEntity>>

    @Query("SELECT * FROM card_payments ORDER BY payment_date DESC")
    suspend fun getAllPayments(): List<CardPaymentEntity>
}
