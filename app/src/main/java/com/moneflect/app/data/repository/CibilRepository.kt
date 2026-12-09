package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/**
 * Manages manually entered or user-imported CIBIL credit score snapshots.
 * Never fabricates scores from spending data.
 */
class CibilRepository(
    private val cibilSnapshotDao: CibilSnapshotDao,
    private val auditEventDao: AuditEventDao,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    fun observeHistory(): Flow<List<CibilSnapshotEntity>> = cibilSnapshotDao.observeHistory()

    fun observeLatest(): Flow<CibilSnapshotEntity?> = cibilSnapshotDao.observeLatest()

    suspend fun recordSnapshot(snapshot: CibilSnapshotEntity): CibilSnapshotEntity {
        require(snapshot.score in MIN_CIBIL_SCORE..MAX_CIBIL_SCORE) {
            "CIBIL score must be between $MIN_CIBIL_SCORE and $MAX_CIBIL_SCORE."
        }
        val now = clockMs()
        val saved = snapshot.copy(createdAt = now)
        cibilSnapshotDao.upsert(saved)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.CIBIL_SNAPSHOT,
                entityId = saved.id,
                action = AuditActions.CREATE,
                newValueSummary = "score=${saved.score},source=${saved.source},retrievedAt=${saved.retrievedAt}",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return saved
    }

    suspend fun deleteSnapshot(id: String) {
        val now = clockMs()
        cibilSnapshotDao.deleteById(id)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.CIBIL_SNAPSHOT,
                entityId = id,
                action = AuditActions.SOFT_DELETE,
                actor = AuditActors.USER,
                createdAt = now
            )
        )
    }

    companion object {
        const val MIN_CIBIL_SCORE = 300
        const val MAX_CIBIL_SCORE = 900
    }
}
