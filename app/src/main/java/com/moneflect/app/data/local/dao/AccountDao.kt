package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.moneflect.app.data.local.entity.AccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Update
    suspend fun update(account: AccountEntity)

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE is_archived = 0 ORDER BY nickname ASC")
    fun observeActiveAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY is_archived ASC, nickname ASC")
    fun observeAllAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY is_archived ASC, nickname ASC")
    suspend fun getAllAccounts(): List<AccountEntity>

    @Query(
        """
        SELECT COALESCE(SUM(COALESCE(confirmed_balance_minor, calculated_balance_minor)), 0)
        FROM accounts
        WHERE is_archived = 0 AND account_type != 'MANUAL_DEBT'
        """
    )
    fun observeTotalAssetAccountsBalanceMinor(): Flow<Long>

    @Query(
        """
        SELECT COALESCE(SUM(COALESCE(confirmed_balance_minor, calculated_balance_minor)), 0)
        FROM accounts
        WHERE is_archived = 0 AND account_type = 'MANUAL_DEBT'
        """
    )
    fun observeTotalManualDebtMinor(): Flow<Long>

    @Query(
        """
        UPDATE accounts
        SET calculated_balance_minor = :calculatedBalanceMinor,
            updated_at = :updatedAt
        WHERE id = :accountId
        """
    )
    suspend fun updateCalculatedBalance(
        accountId: String,
        calculatedBalanceMinor: Long,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE accounts
        SET confirmed_balance_minor = :confirmedBalanceMinor,
            balance_confidence = :confidence,
            balance_source = :source,
            last_synced_at = :syncedAt,
            updated_at = :syncedAt
        WHERE id = :accountId
        """
    )
    suspend fun confirmBalance(
        accountId: String,
        confirmedBalanceMinor: Long,
        confidence: String,
        source: String,
        syncedAt: Long
    )

    @Query("UPDATE accounts SET is_archived = :archived, updated_at = :updatedAt WHERE id = :accountId")
    suspend fun setArchived(accountId: String, archived: Boolean, updatedAt: Long)
}
