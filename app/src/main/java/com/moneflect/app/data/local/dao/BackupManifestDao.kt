package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.moneflect.app.data.local.entity.BackupManifestEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BackupManifestDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(manifest: BackupManifestEntity)

    @Query("SELECT * FROM backup_manifest ORDER BY created_at DESC")
    fun observeAll(): Flow<List<BackupManifestEntity>>

    @Query(
        """
        SELECT * FROM backup_manifest
        WHERE verification_state = 'VERIFIED'
        ORDER BY created_at DESC
        LIMIT 1
        """
    )
    suspend fun getLatestVerified(): BackupManifestEntity?

    @Query(
        """
        UPDATE backup_manifest
        SET verification_state = :state, verified_at = :verifiedAt
        WHERE id = :id
        """
    )
    suspend fun updateVerificationState(id: String, state: String, verifiedAt: Long)

    @Query("DELETE FROM backup_manifest")
    suspend fun deleteAll()
}
