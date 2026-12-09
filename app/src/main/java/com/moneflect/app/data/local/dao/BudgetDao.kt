package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.moneflect.app.data.local.entity.BudgetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)

    @Query("SELECT * FROM budgets WHERE effective_month = :effectiveMonth AND is_active = 1 ORDER BY category_id ASC")
    fun observeForMonth(effectiveMonth: String): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets ORDER BY effective_month DESC, category_id ASC")
    suspend fun getAll(): List<BudgetEntity>

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteById(id: String)
}
