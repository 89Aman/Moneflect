package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class AccountRepository(
    private val accountDao: AccountDao,
    private val auditEventDao: AuditEventDao,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    fun observeActiveAccounts(): Flow<List<AccountEntity>> = accountDao.observeActiveAccounts()

    fun observeAllAccounts(): Flow<List<AccountEntity>> = accountDao.observeAllAccounts()

    fun observeTotalAssetAccountsBalanceMinor(): Flow<Long> =
        accountDao.observeTotalAssetAccountsBalanceMinor()

    fun observeTotalManualDebtMinor(): Flow<Long> = accountDao.observeTotalManualDebtMinor()

    suspend fun getById(id: String): AccountEntity? = accountDao.getById(id)

    suspend fun createAccount(account: AccountEntity): AccountEntity {
        val now = clockMs()
        val toSave = account.copy(createdAt = now, updatedAt = now)
        accountDao.upsert(toSave)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.ACCOUNT,
                entityId = toSave.id,
                action = AuditActions.CREATE,
                newValueSummary = "nickname=${toSave.nickname},type=${toSave.accountType},opening=${toSave.openingBalanceMinor}",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return toSave
    }

    suspend fun updateAccount(account: AccountEntity, reason: String? = null): AccountEntity {
        val now = clockMs()
        val previous = accountDao.getById(account.id)
        val updated = account.copy(updatedAt = now)
        accountDao.upsert(updated)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.ACCOUNT,
                entityId = updated.id,
                action = AuditActions.UPDATE,
                previousValueSummary = previous?.let {
                    "nickname=${it.nickname},opening=${it.openingBalanceMinor},calc=${it.calculatedBalanceMinor}"
                },
                newValueSummary = "nickname=${updated.nickname},opening=${updated.openingBalanceMinor},calc=${updated.calculatedBalanceMinor}",
                reason = reason,
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return updated
    }

    suspend fun confirmBalance(
        accountId: String,
        confirmedBalanceMinor: Long,
        confidence: String,
        source: String
    ) {
        val now = clockMs()
        val previous = accountDao.getById(accountId)
        accountDao.confirmBalance(
            accountId = accountId,
            confirmedBalanceMinor = confirmedBalanceMinor,
            confidence = confidence,
            source = source,
            syncedAt = now
        )
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.ACCOUNT,
                entityId = accountId,
                action = AuditActions.BALANCE_CONFIRMED,
                previousValueSummary = previous?.confirmedBalanceMinor?.toString(),
                newValueSummary = "confirmed=$confirmedBalanceMinor,confidence=$confidence,source=$source",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
    }

    suspend fun archiveAccount(accountId: String, archived: Boolean) {
        val now = clockMs()
        accountDao.setArchived(accountId, archived, now)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.ACCOUNT,
                entityId = accountId,
                action = AuditActions.UPDATE,
                newValueSummary = "archived=$archived",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
    }
}
