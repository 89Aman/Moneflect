package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.moneflect.app.data.local.entity.AuditEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AuditEventDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: AuditEventEntity)

    @Query("SELECT * FROM audit_events ORDER BY created_at DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<AuditEventEntity>>

    @Query(
        """
        SELECT * FROM audit_events
        WHERE entity_type = :entityType AND entity_id = :entityId
        ORDER BY created_at DESC
        """
    )
    fun observeForEntity(entityType: String, entityId: String): Flow<List<AuditEventEntity>>

    @Query("SELECT * FROM audit_events ORDER BY created_at DESC")
    suspend fun getAll(): List<AuditEventEntity>

    @Query("SELECT COUNT(*) FROM audit_events")
    suspend fun count(): Int
}
