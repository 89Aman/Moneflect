package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CardStatementStatuses
import com.moneflect.app.data.local.entity.CreditCardEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class CreditCardRepository(
    private val creditCardDao: CreditCardDao,
    private val auditEventDao: AuditEventDao,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    fun observeActiveCards(): Flow<List<CreditCardEntity>> = creditCardDao.observeActiveCards()

    fun observeTotalOutstandingMinor(): Flow<Long> = creditCardDao.observeTotalOutstandingMinor()

    fun observeStatementsForCard(cardId: String): Flow<List<CardStatementEntity>> =
        creditCardDao.observeStatementsForCard(cardId)

    fun observeUpcomingStatements(fromMillis: Long, toMillis: Long): Flow<List<CardStatementEntity>> =
        creditCardDao.observeUpcomingStatements(fromMillis, toMillis)

    fun observePaymentsForCard(cardId: String): Flow<List<CardPaymentEntity>> =
        creditCardDao.observePaymentsForCard(cardId)

    suspend fun upsertCard(card: CreditCardEntity): CreditCardEntity {
        val now = clockMs()
        val existing = creditCardDao.getCardById(card.id)
        val saved = card.copy(
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            lastUpdatedAt = now
        )
        creditCardDao.upsertCard(saved)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.CREDIT_CARD,
                entityId = saved.id,
                action = if (existing == null) AuditActions.CREATE else AuditActions.UPDATE,
                previousValueSummary = existing?.let { "limit=${it.creditLimitMinor},out=${it.currentOutstandingMinor}" },
                newValueSummary = "limit=${saved.creditLimitMinor},out=${saved.currentOutstandingMinor}",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return saved
    }

    suspend fun upsertStatement(statement: CardStatementEntity): CardStatementEntity {
        val now = clockMs()
        val saved = statement.copy(updatedAt = now)
        creditCardDao.upsertStatement(saved)
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.CARD_STATEMENT,
                entityId = saved.id,
                action = AuditActions.CREATE,
                newValueSummary = "card=${saved.creditCardId},balance=${saved.statementBalanceMinor},due=${saved.dueDate}",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return saved
    }

    /**
     * Records a card repayment (liability settlement).
     * Partial payments reduce outstanding and mark the linked statement PARTIALLY_PAID;
     * only when cumulative paid >= statement balance is the statement marked PAID.
     */
    suspend fun recordPayment(payment: CardPaymentEntity): CardPaymentEntity {
        require(payment.amountMinor > 0L) { "Card payment amountMinor must be positive." }
        val now = clockMs()
        val savedPayment = payment.copy(createdAt = now)
        creditCardDao.insertPayment(savedPayment)

        val card = creditCardDao.getCardById(payment.creditCardId)
        if (card != null) {
            val newOutstanding = (card.currentOutstandingMinor - payment.amountMinor).coerceAtLeast(0L)
            creditCardDao.updateOutstanding(card.id, newOutstanding, now)
        }

        val statementId = payment.statementId
        if (statementId != null) {
            val statement = creditCardDao.getStatementById(statementId)
            if (statement != null) {
                val newPaid = statement.paidAmountMinor + payment.amountMinor
                val newStatus = when {
                    newPaid >= statement.statementBalanceMinor -> CardStatementStatuses.PAID
                    newPaid > 0L -> CardStatementStatuses.PARTIALLY_PAID
                    else -> statement.status
                }
                creditCardDao.updateStatementPaymentProgress(
                    statementId = statement.id,
                    paidAmountMinor = newPaid,
                    status = newStatus,
                    updatedAt = now
                )
            }
        }

        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.CARD_PAYMENT,
                entityId = savedPayment.id,
                action = AuditActions.PAYMENT_RECORDED,
                newValueSummary = "card=${savedPayment.creditCardId},amount=${savedPayment.amountMinor},statement=${savedPayment.statementId}",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
        return savedPayment
    }
}
