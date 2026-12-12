package com.moneflect.app.ui.ledger

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CategoryPeriodComparisonRow
import com.moneflect.app.data.local.dao.CategorySpendRow
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.CreditUtilizationRow
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.dao.InsightsDao
import com.moneflect.app.data.local.dao.InterestIncomeRow
import com.moneflect.app.data.local.dao.MerchantSpendRow
import com.moneflect.app.data.local.dao.MonthlyCashflowRow
import com.moneflect.app.data.local.dao.RecurringItemRow
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class ReactiveFakeAuditEventDao : AuditEventDao {
    val events = mutableListOf<AuditEventEntity>()
    private val flow = MutableStateFlow<List<AuditEventEntity>>(emptyList())

    override suspend fun insert(event: AuditEventEntity) {
        events.add(event)
        flow.value = events.sortedByDescending { it.createdAt }
    }

    override fun observeRecent(limit: Int): Flow<List<AuditEventEntity>> = flow.map { it.take(limit) }

    override fun observeForEntity(entityType: String, entityId: String): Flow<List<AuditEventEntity>> =
        flow.map { list -> list.filter { it.entityType == entityType && it.entityId == entityId } }

    override suspend fun getAll(): List<AuditEventEntity> = events.toList()

    override suspend fun count(): Int = events.size
}

internal class ReactiveFakeAccountDao : AccountDao {
    private val store = LinkedHashMap<String, AccountEntity>()
    private val flow = MutableStateFlow<List<AccountEntity>>(emptyList())

    private fun refresh() {
        flow.value = store.values.filter { !it.isArchived }.sortedBy { it.nickname }
    }

    override suspend fun upsert(account: AccountEntity) {
        store[account.id] = account
        refresh()
    }

    override suspend fun update(account: AccountEntity) = upsert(account)

    override suspend fun getById(id: String): AccountEntity? = store[id]

    override fun observeActiveAccounts(): Flow<List<AccountEntity>> = flow
    override fun observeAllAccounts(): Flow<List<AccountEntity>> = flow

    override suspend fun getAllAccounts(): List<AccountEntity> = store.values.toList()

    override fun observeTotalAssetAccountsBalanceMinor(): Flow<Long> = flow.map { list ->
        list.filter { it.accountType != "MANUAL_DEBT" }
            .sumOf { it.confirmedBalanceMinor ?: it.calculatedBalanceMinor }
    }

    override fun observeTotalManualDebtMinor(): Flow<Long> = flow.map { list ->
        list.filter { it.accountType == "MANUAL_DEBT" }
            .sumOf { it.confirmedBalanceMinor ?: it.calculatedBalanceMinor }
    }

    override suspend fun updateCalculatedBalance(accountId: String, calculatedBalanceMinor: Long, updatedAt: Long) {
        val current = store[accountId] ?: return
        upsert(current.copy(calculatedBalanceMinor = calculatedBalanceMinor, updatedAt = updatedAt))
    }

    override suspend fun confirmBalance(
        accountId: String,
        confirmedBalanceMinor: Long,
        confidence: String,
        source: String,
        syncedAt: Long,
    ) {
        val current = store[accountId] ?: return
        upsert(
            current.copy(
                confirmedBalanceMinor = confirmedBalanceMinor,
                balanceConfidence = confidence,
                balanceSource = source,
                lastSyncedAt = syncedAt,
                updatedAt = syncedAt,
            ),
        )
    }

    override suspend fun setArchived(accountId: String, archived: Boolean, updatedAt: Long) {
        val current = store[accountId] ?: return
        upsert(current.copy(isArchived = archived, updatedAt = updatedAt))
    }
}

internal class ReactiveFakeTransactionDao : TransactionDao {
    val items = LinkedHashMap<String, TransactionEntity>()
    val sources = mutableListOf<TransactionSourceEntity>()
    private val flow = MutableStateFlow<List<TransactionEntity>>(emptyList())

    private fun refresh() {
        flow.value = items.values
            .filter { !it.isDeleted }
            .sortedWith(compareByDescending<TransactionEntity> { it.transactionDate }.thenByDescending { it.createdAt })
    }

    override suspend fun upsert(transaction: TransactionEntity) {
        items[transaction.id] = transaction
        refresh()
    }

    override suspend fun update(transaction: TransactionEntity) = upsert(transaction)

    override suspend fun getById(id: String): TransactionEntity? = items[id]

    override fun observeRecent(limit: Int): Flow<List<TransactionEntity>> = flow.map { it.take(limit) }

    override fun observeAwaitingReview(): Flow<List<TransactionEntity>> = flow.map { list ->
        list.filter {
            it.categorizationState == "NEEDS_REVIEW" ||
                it.reconciliationState in setOf("DUPLICATE_SUSPECTED", "MISMATCH")
        }
    }

    override fun searchFiltered(
        query: String?,
        accountId: String?,
        categoryId: String?,
        transactionType: String?,
        direction: String?,
        fromDate: Long?,
        toDate: Long?,
    ): Flow<List<TransactionEntity>> = flow.map { list ->
        list.filter { tx ->
            (
                query.isNullOrBlank() ||
                    tx.merchantOrDescription.contains(query, ignoreCase = true) ||
                    (tx.notes?.contains(query, ignoreCase = true) == true) ||
                    (tx.tags?.contains(query, ignoreCase = true) == true)
                ) &&
                (accountId == null || tx.accountId == accountId || tx.counterpartyAccountId == accountId) &&
                (categoryId == null || tx.categoryId == categoryId) &&
                (transactionType == null || tx.transactionType == transactionType) &&
                (direction == null || tx.direction == direction) &&
                (fromDate == null || tx.transactionDate >= fromDate) &&
                (toDate == null || tx.transactionDate <= toDate)
        }
    }

    override fun observeByAccount(accountId: String): Flow<List<TransactionEntity>> = flow.map { list ->
        list.filter { it.accountId == accountId || it.counterpartyAccountId == accountId }
    }

    override fun observeByCreditCard(creditCardId: String): Flow<List<TransactionEntity>> = flow.map { list ->
        list.filter { it.creditCardId == creditCardId }
    }

    override fun observePeriodIncomeMinor(fromDate: Long, toDate: Long): Flow<Long> = flow.map { list ->
        list.filter {
            it.transactionDate in fromDate..toDate &&
                it.transactionType in setOf("INCOME", "FD_INTEREST")
        }.sumOf { it.amountMinor }
    }

    override fun observePeriodNetExpenseMinor(fromDate: Long, toDate: Long): Flow<Long> = flow.map { list ->
        list.filter { it.transactionDate in fromDate..toDate }.sumOf {
            when (it.transactionType) {
                "EXPENSE", "CREDIT_CARD_PURCHASE", "BANK_FEE" -> it.amountMinor
                "REFUND" -> -it.amountMinor
                else -> 0L
            }
        }
    }

    override suspend fun softDelete(id: String, updatedAt: Long) {
        val existing = items[id] ?: return
        items[id] = existing.copy(isDeleted = true, updatedAt = updatedAt)
        refresh()
    }

    override suspend fun getAllActive(): List<TransactionEntity> = items.values.filter { !it.isDeleted }

    override suspend fun insertSource(source: TransactionSourceEntity) {
        sources.add(source)
    }

    override suspend fun getSourcesForTransaction(transactionId: String): List<TransactionSourceEntity> =
        sources.filter { it.transactionId == transactionId }

    override suspend fun getSourceByExternalId(sourceType: String, externalSourceId: String): TransactionSourceEntity? =
        sources.firstOrNull { it.sourceType == sourceType && it.externalSourceId == externalSourceId }

    override suspend fun getSourcesByBankReferenceId(bankReferenceId: String): List<TransactionSourceEntity> =
        sources.filter { it.bankReferenceId.equals(bankReferenceId, ignoreCase = true) }

    override suspend fun getAllExternalSourceIds(sourceType: String): List<String> =
        sources.filter { it.sourceType == sourceType }.mapNotNull { it.externalSourceId }
}

internal class ReactiveFakeCreditCardDao : CreditCardDao {
    private val cards = LinkedHashMap<String, CreditCardEntity>()
    private val statements = LinkedHashMap<String, CardStatementEntity>()
    private val payments = mutableListOf<CardPaymentEntity>()

    private val cardsFlow = MutableStateFlow<List<CreditCardEntity>>(emptyList())
    private val statementsFlow = MutableStateFlow<List<CardStatementEntity>>(emptyList())
    private val paymentsFlow = MutableStateFlow<List<CardPaymentEntity>>(emptyList())

    override suspend fun upsertCard(card: CreditCardEntity) {
        cards[card.id] = card
        cardsFlow.value = cards.values.filter { !it.isArchived }.sortedBy { it.nickname }
    }

    override suspend fun updateCard(card: CreditCardEntity) = upsertCard(card)

    override suspend fun getCardById(id: String): CreditCardEntity? = cards[id]

    override fun observeActiveCards(): Flow<List<CreditCardEntity>> = cardsFlow

    override suspend fun getAllCards(): List<CreditCardEntity> = cards.values.toList()

    override fun observeTotalOutstandingMinor(): Flow<Long> = cardsFlow.map { list ->
        list.sumOf { it.currentOutstandingMinor }
    }

    override suspend fun updateOutstanding(cardId: String, outstandingMinor: Long, updatedAt: Long) {
        val current = cards[cardId] ?: return
        upsertCard(
            current.copy(
                currentOutstandingMinor = outstandingMinor,
                lastUpdatedAt = updatedAt,
                updatedAt = updatedAt,
            ),
        )
    }

    override suspend fun upsertStatement(statement: CardStatementEntity) {
        statements[statement.id] = statement
        statementsFlow.value = statements.values.sortedBy { it.dueDate }
    }

    override suspend fun getStatementById(statementId: String): CardStatementEntity? = statements[statementId]

    override fun observeStatementsForCard(cardId: String): Flow<List<CardStatementEntity>> =
        statementsFlow.map { list -> list.filter { it.creditCardId == cardId } }

    override suspend fun getAllStatements(): List<CardStatementEntity> = statements.values.toList()

    override fun observeUpcomingStatements(fromMillis: Long, toMillis: Long): Flow<List<CardStatementEntity>> =
        statementsFlow.map { list ->
            list.filter { it.status != "PAID" && it.dueDate in fromMillis..toMillis }
                .sortedBy { it.dueDate }
        }

    override suspend fun updateStatementPaymentProgress(
        statementId: String,
        paidAmountMinor: Long,
        status: String,
        updatedAt: Long,
    ) {
        val existing = statements[statementId] ?: return
        upsertStatement(existing.copy(paidAmountMinor = paidAmountMinor, status = status, updatedAt = updatedAt))
    }

    override suspend fun insertPayment(payment: CardPaymentEntity) {
        payments.add(payment)
        paymentsFlow.value = payments.sortedByDescending { it.paymentDate }
    }

    override fun observePaymentsForCard(cardId: String): Flow<List<CardPaymentEntity>> =
        paymentsFlow.map { list -> list.filter { it.creditCardId == cardId } }

    override suspend fun getAllPayments(): List<CardPaymentEntity> = payments.toList()
}

internal class ReactiveFakeFixedDepositDao : FixedDepositDao {
    private val deposits = LinkedHashMap<String, FixedDepositEntity>()
    private val flow = MutableStateFlow<List<FixedDepositEntity>>(emptyList())

    override suspend fun upsert(deposit: FixedDepositEntity) {
        deposits[deposit.id] = deposit
        flow.value = deposits.values.sortedBy { it.maturityDate }
    }

    override suspend fun update(deposit: FixedDepositEntity) = upsert(deposit)

    override suspend fun getById(id: String): FixedDepositEntity? = deposits[id]

    override fun observeActiveDeposits(): Flow<List<FixedDepositEntity>> = flow.map { list ->
        list.filter { it.renewalStatus in setOf("ACTIVE", "AUTO_RENEW") }
    }

    override fun observeAllDeposits(): Flow<List<FixedDepositEntity>> = flow

    override suspend fun getAllDeposits(): List<FixedDepositEntity> = deposits.values.toList()

    override fun observeUpcomingMaturities(fromMillis: Long, toMillis: Long): Flow<List<FixedDepositEntity>> =
        flow.map { list ->
            list.filter {
                it.renewalStatus in setOf("ACTIVE", "AUTO_RENEW") &&
                    it.maturityDate in fromMillis..toMillis
            }
        }

    override fun observeTotalActivePrincipalMinor(): Flow<Long> = observeActiveDeposits().map { list ->
        list.sumOf { it.principalMinor }
    }

    override suspend fun deleteById(id: String) {
        deposits.remove(id)
        flow.value = deposits.values.sortedBy { it.maturityDate }
    }
}

internal class ReactiveFakeInsightsDao : InsightsDao {
    val categoryBreakdownFlow = MutableStateFlow<List<CategorySpendRow>>(emptyList())
    val periodComparisonFlow = MutableStateFlow<List<CategoryPeriodComparisonRow>>(emptyList())

    override fun observeMonthlyCashflow(fromDate: Long, toDate: Long): Flow<List<MonthlyCashflowRow>> =
        MutableStateFlow(emptyList())

    override fun observeCategoryBreakdown(fromDate: Long, toDate: Long): Flow<List<CategorySpendRow>> =
        categoryBreakdownFlow

    override fun observeMerchantSpending(fromDate: Long, toDate: Long, limit: Int): Flow<List<MerchantSpendRow>> =
        MutableStateFlow(emptyList())

    override fun observeRecurringItems(fromDate: Long, limit: Int): Flow<List<RecurringItemRow>> =
        MutableStateFlow(emptyList())

    override fun observeCreditUtilization(): Flow<List<CreditUtilizationRow>> =
        MutableStateFlow(emptyList())

    override fun observeInterestIncome(fromDate: Long, toDate: Long): Flow<List<InterestIncomeRow>> =
        MutableStateFlow(emptyList())

    override fun observeCategoryPeriodComparison(
        currentFrom: Long,
        currentTo: Long,
        previousFrom: Long,
        previousTo: Long,
    ): Flow<List<CategoryPeriodComparisonRow>> = periodComparisonFlow
}
