package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CibilSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: CibilSnapshotEntity)

    @Query("SELECT * FROM cibil_snapshots ORDER BY retrieved_at DESC")
    fun observeHistory(): Flow<List<CibilSnapshotEntity>>

    @Query("SELECT * FROM cibil_snapshots ORDER BY retrieved_at DESC LIMIT 1")
    fun observeLatest(): Flow<CibilSnapshotEntity?>

    @Query("SELECT * FROM cibil_snapshots ORDER BY retrieved_at DESC")
    suspend fun getAll(): List<CibilSnapshotEntity>

    @Query("DELETE FROM cibil_snapshots WHERE id = :id")
    suspend fun deleteById(id: String)
}
