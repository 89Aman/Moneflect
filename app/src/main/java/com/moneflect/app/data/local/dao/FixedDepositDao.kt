package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.moneflect.app.data.local.entity.FixedDepositEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FixedDepositDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(deposit: FixedDepositEntity)

    @Update
    suspend fun update(deposit: FixedDepositEntity)

    @Query("SELECT * FROM fixed_deposits WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FixedDepositEntity?

    @Query(
        """
        SELECT * FROM fixed_deposits
        WHERE renewal_status IN ('ACTIVE', 'AUTO_RENEW')
        ORDER BY maturity_date ASC
        """
    )
    fun observeActiveDeposits(): Flow<List<FixedDepositEntity>>

    @Query("SELECT * FROM fixed_deposits ORDER BY maturity_date ASC")
    fun observeAllDeposits(): Flow<List<FixedDepositEntity>>

    @Query("SELECT * FROM fixed_deposits ORDER BY maturity_date ASC")
    suspend fun getAllDeposits(): List<FixedDepositEntity>

    @Query(
        """
        SELECT * FROM fixed_deposits
        WHERE renewal_status IN ('ACTIVE', 'AUTO_RENEW')
          AND maturity_date >= :fromMillis
          AND maturity_date <= :toMillis
        ORDER BY maturity_date ASC
        """
    )
    fun observeUpcomingMaturities(fromMillis: Long, toMillis: Long): Flow<List<FixedDepositEntity>>

    @Query("SELECT COALESCE(SUM(principal_minor), 0) FROM fixed_deposits WHERE renewal_status IN ('ACTIVE', 'AUTO_RENEW')")
    fun observeTotalActivePrincipalMinor(): Flow<Long>

    @Query("DELETE FROM fixed_deposits WHERE id = :id")
    suspend fun deleteById(id: String)
}
