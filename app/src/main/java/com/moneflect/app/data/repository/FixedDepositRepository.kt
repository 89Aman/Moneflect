package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class FixedDepositRepository(
    private val fixedDepositDao: FixedDepositDao,
    private val auditEventDao: AuditEventDao,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    fun observeActiveDeposits(): Flow<List<FixedDepositEntity>> = fixedDepositDao.observeActiveDeposits()

    fun observeAllDeposits(): Flow<List<FixedDepositEntity>> = fixedDepositDao.observeAllDeposits()

    fun observeUpcomingMaturities(fromMillis: Long, toMillis: Long): Flow<List<FixedDepositEntity>> =
        fixedDepositDao.observeUpcomingMaturities(fromMillis, toMillis)

    fun observeTotalActivePrincipalMinor(): Flow<Long> =
        fixedDepositDao.observeTotalActivePrincipalMinor()

    suspend fun getById(id: String): FixedDepositEntity? = fixedDepositDao.getById(id)

    suspend fun upsertDeposit(deposit: FixedDepositEntity): FixedDepositEntity {
        require(deposit.principalMinor > 0L) { "FD principalMinor must be positive." }
        require(deposit.annualInterestRateBps >= 0) { "FD interest rate must be non-negative." }
        val now = clockMs()
        val existing = fixedDepositDao.getById(deposit.id)
        val saved = deposit.copy(
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        fixedDepositDao.upsert(saved)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.FIXED_DEPOSIT,
                entityId = saved.id,
                action = if (existing == null) AuditActions.CREATE else AuditActions.UPDATE,
                previousValueSummary = existing?.let {
                    "principal=${it.principalMinor},rateBps=${it.annualInterestRateBps},status=${it.renewalStatus}"
                },
                newValueSummary = "principal=${saved.principalMinor},rateBps=${saved.annualInterestRateBps},status=${saved.renewalStatus}",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return saved
    }
}
