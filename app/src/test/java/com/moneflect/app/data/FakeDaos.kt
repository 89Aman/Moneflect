package com.moneflect.app.data

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AppSettingDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.BudgetDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AppSettingEntity
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.BudgetEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class FakeAuditEventDao : AuditEventDao {
    val events = mutableListOf<AuditEventEntity>()
    private val flow = MutableStateFlow<List<AuditEventEntity>>(emptyList())

    override suspend fun insert(event: AuditEventEntity) {
        events.add(event)
        flow.value = events.sortedByDescending { it.createdAt }
    }

    override fun observeRecent(limit: Int): Flow<List<AuditEventEntity>> =
        flow.map { it.take(limit) }

    override fun observeForEntity(entityType: String, entityId: String): Flow<List<AuditEventEntity>> =
        flow.map { list -> list.filter { it.entityType == entityType && it.entityId == entityId } }

    override suspend fun getAll(): List<AuditEventEntity> = events.toList()

    override suspend fun count(): Int = events.size
}

internal class FakeTransactionDao : TransactionDao {
    val items = LinkedHashMap<String, TransactionEntity>()
    val sources = mutableListOf<TransactionSourceEntity>()
    private val flow = MutableStateFlow<List<TransactionEntity>>(emptyList())

    private fun refresh() {
        flow.value = items.values.filter { !it.isDeleted }.sortedByDescending { it.transactionDate }
    }

    override suspend fun upsert(transaction: TransactionEntity) {
        items[transaction.id] = transaction
        refresh()
    }

    override suspend fun update(transaction: TransactionEntity) {
        items[transaction.id] = transaction
        refresh()
    }

    override suspend fun getById(id: String): TransactionEntity? = items[id]

    override fun observeRecent(limit: Int): Flow<List<TransactionEntity>> = flow.map { it.take(limit) }

    override fun observeAwaitingReview(): Flow<List<TransactionEntity>> =
        flow.map { list -> list.filter { it.categorizationState == "NEEDS_REVIEW" } }

    override fun searchFiltered(
        query: String?,
        accountId: String?,
        categoryId: String?,
        transactionType: String?,
        direction: String?,
        fromDate: Long?,
        toDate: Long?
    ): Flow<List<TransactionEntity>> = flow.map { list ->
        list.filter { tx ->
            (query.isNullOrBlank() || tx.merchantOrDescription.contains(query, ignoreCase = true)) &&
                (accountId == null || tx.accountId == accountId || tx.counterpartyAccountId == accountId) &&
                (categoryId == null || tx.categoryId == categoryId) &&
                (transactionType == null || tx.transactionType == transactionType) &&
                (direction == null || tx.direction == direction) &&
                (fromDate == null || tx.transactionDate >= fromDate) &&
                (toDate == null || tx.transactionDate <= toDate)
        }
    }

    override fun observeByAccount(accountId: String): Flow<List<TransactionEntity>> =
        flow.map { list -> list.filter { it.accountId == accountId || it.counterpartyAccountId == accountId } }

    override fun observeByCreditCard(creditCardId: String): Flow<List<TransactionEntity>> =
        flow.map { list -> list.filter { it.creditCardId == creditCardId } }

    override fun observePeriodIncomeMinor(fromDate: Long, toDate: Long): Flow<Long> =
        flow.map { list ->
            list.filter { it.transactionDate in fromDate..toDate && it.transactionType in setOf("INCOME", "FD_INTEREST") }
                .sumOf { it.amountMinor }
        }

    override fun observePeriodNetExpenseMinor(fromDate: Long, toDate: Long): Flow<Long> =
        flow.map { list ->
            list.filter { it.transactionDate in fromDate..toDate }.sumOf {
                when (it.transactionType) {
                    "EXPENSE", "CREDIT_CARD_PURCHASE", "BANK_FEE" -> it.amountMinor
                    "REFUND" -> -it.amountMinor
                    else -> 0L
                }
            }
        }

    override suspend fun softDelete(id: String, updatedAt: Long) {
        val current = items[id] ?: return
        items[id] = current.copy(isDeleted = true, updatedAt = updatedAt)
        refresh()
    }

    override suspend fun getAllActive(): List<TransactionEntity> =
        items.values.filter { !it.isDeleted }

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

internal class FakeMerchantRuleDao : MerchantRuleDao {
    val rules = LinkedHashMap<String, MerchantRuleEntity>()
    private val flow = MutableStateFlow<List<MerchantRuleEntity>>(emptyList())

    override suspend fun upsert(rule: MerchantRuleEntity) {
        rules[rule.id] = rule
        flow.value = rules.values.toList()
    }

    override fun observeAll(): Flow<List<MerchantRuleEntity>> = flow

    override suspend fun getAll(): List<MerchantRuleEntity> = rules.values.toList()

    override suspend fun getByPattern(pattern: String): MerchantRuleEntity? =
        rules.values.firstOrNull { it.merchantPattern == pattern }

    override suspend fun deleteById(id: String) {
        rules.remove(id)
        flow.value = rules.values.toList()
    }
}

internal class FakeCreditCardDao : CreditCardDao {
    val cards = LinkedHashMap<String, CreditCardEntity>()
    val statements = LinkedHashMap<String, CardStatementEntity>()
    val payments = mutableListOf<CardPaymentEntity>()
    private val cardsFlow = MutableStateFlow<List<CreditCardEntity>>(emptyList())

    override suspend fun upsertCard(card: CreditCardEntity) {
        cards[card.id] = card
        cardsFlow.value = cards.values.filter { !it.isArchived }
    }

    override suspend fun updateCard(card: CreditCardEntity) = upsertCard(card)

    override suspend fun getCardById(id: String): CreditCardEntity? = cards[id]

    override fun observeActiveCards(): Flow<List<CreditCardEntity>> = cardsFlow

    override suspend fun getAllCards(): List<CreditCardEntity> = cards.values.toList()

    override fun observeTotalOutstandingMinor(): Flow<Long> =
        cardsFlow.map { list -> list.sumOf { it.currentOutstandingMinor } }

    override suspend fun updateOutstanding(cardId: String, outstandingMinor: Long, updatedAt: Long) {
        val existing = cards[cardId] ?: return
        upsertCard(existing.copy(currentOutstandingMinor = outstandingMinor, updatedAt = updatedAt, lastUpdatedAt = updatedAt))
    }

    override suspend fun upsertStatement(statement: CardStatementEntity) {
        statements[statement.id] = statement
    }

    override suspend fun getStatementById(statementId: String): CardStatementEntity? = statements[statementId]

    override fun observeStatementsForCard(cardId: String): Flow<List<CardStatementEntity>> =
        MutableStateFlow(statements.values.filter { it.creditCardId == cardId })

    override suspend fun getAllStatements(): List<CardStatementEntity> = statements.values.toList()

    override fun observeUpcomingStatements(fromMillis: Long, toMillis: Long): Flow<List<CardStatementEntity>> =
        MutableStateFlow(statements.values.filter { it.status != "PAID" && it.dueDate in fromMillis..toMillis })

    override suspend fun updateStatementPaymentProgress(
        statementId: String,
        paidAmountMinor: Long,
        status: String,
        updatedAt: Long
    ) {
        val st = statements[statementId] ?: return
        statements[statementId] = st.copy(paidAmountMinor = paidAmountMinor, status = status, updatedAt = updatedAt)
    }

    override suspend fun insertPayment(payment: CardPaymentEntity) {
        payments.add(payment)
    }

    override fun observePaymentsForCard(cardId: String): Flow<List<CardPaymentEntity>> =
        MutableStateFlow(payments.filter { it.creditCardId == cardId })

    override suspend fun getAllPayments(): List<CardPaymentEntity> = payments.toList()
}

internal class FakeCibilSnapshotDao : CibilSnapshotDao {
    val snapshots = LinkedHashMap<String, CibilSnapshotEntity>()
    private val flow = MutableStateFlow<List<CibilSnapshotEntity>>(emptyList())

    override suspend fun upsert(snapshot: CibilSnapshotEntity) {
        snapshots[snapshot.id] = snapshot
        flow.value = snapshots.values.sortedByDescending { it.retrievedAt }
    }

    override fun observeHistory(): Flow<List<CibilSnapshotEntity>> = flow

    override fun observeLatest(): Flow<CibilSnapshotEntity?> = flow.map { it.firstOrNull() }

    override suspend fun getAll(): List<CibilSnapshotEntity> = snapshots.values.toList()

    override suspend fun deleteById(id: String) {
        snapshots.remove(id)
        flow.value = snapshots.values.sortedByDescending { it.retrievedAt }
    }
}

internal class FakeAccountDao : AccountDao {
    val accounts = LinkedHashMap<String, AccountEntity>()
    override suspend fun upsert(account: AccountEntity) { accounts[account.id] = account }
    override suspend fun update(account: AccountEntity) { accounts[account.id] = account }
    override suspend fun getById(id: String): AccountEntity? = accounts[id]
    override fun observeActiveAccounts(): Flow<List<AccountEntity>> = MutableStateFlow(accounts.values.filter { !it.isArchived })

    override fun observeAllAccounts(): Flow<List<AccountEntity>> = MutableStateFlow(accounts.values.toList())
    override suspend fun getAllAccounts(): List<AccountEntity> = accounts.values.toList()
    override fun observeTotalAssetAccountsBalanceMinor(): Flow<Long> = MutableStateFlow(0L)
    override fun observeTotalManualDebtMinor(): Flow<Long> = MutableStateFlow(0L)
    override suspend fun updateCalculatedBalance(accountId: String, calculatedBalanceMinor: Long, updatedAt: Long) {}
    override suspend fun confirmBalance(accountId: String, confirmedBalanceMinor: Long, confidence: String, source: String, syncedAt: Long) {}
    override suspend fun setArchived(accountId: String, archived: Boolean, updatedAt: Long) {}
}

internal class FakeCategoryDao : CategoryDao {
    val categories = LinkedHashMap<String, CategoryEntity>()
    override suspend fun insertAllIgnore(categories: List<CategoryEntity>) {
        categories.forEach { this.categories.putIfAbsent(it.id, it) }
    }
    override suspend fun upsert(category: CategoryEntity) { categories[category.id] = category }
    override fun observeAll(): Flow<List<CategoryEntity>> = MutableStateFlow(categories.values.toList())
    override suspend fun getAll(): List<CategoryEntity> = categories.values.toList()
    override suspend fun getById(id: String): CategoryEntity? = categories[id]
    override suspend fun count(): Int = categories.size
    override suspend fun deleteCustomCategory(id: String) { categories.remove(id) }
}

internal class FakeFixedDepositDao : FixedDepositDao {
    val deposits = LinkedHashMap<String, FixedDepositEntity>()
    override suspend fun upsert(deposit: FixedDepositEntity) { deposits[deposit.id] = deposit }
    override suspend fun update(deposit: FixedDepositEntity) { deposits[deposit.id] = deposit }
    override suspend fun getById(id: String): FixedDepositEntity? = deposits[id]
    override fun observeActiveDeposits(): Flow<List<FixedDepositEntity>> = MutableStateFlow(deposits.values.toList())
    override fun observeAllDeposits(): Flow<List<FixedDepositEntity>> = MutableStateFlow(deposits.values.toList())
    override suspend fun getAllDeposits(): List<FixedDepositEntity> = deposits.values.toList()
    override fun observeUpcomingMaturities(fromMillis: Long, toMillis: Long): Flow<List<FixedDepositEntity>> = MutableStateFlow(emptyList())
    override fun observeTotalActivePrincipalMinor(): Flow<Long> = MutableStateFlow(0L)
    override suspend fun deleteById(id: String) { deposits.remove(id) }
}

internal class FakeBudgetDao : BudgetDao {
    val budgets = LinkedHashMap<String, BudgetEntity>()
    override suspend fun upsert(budget: BudgetEntity) { budgets[budget.id] = budget }
    override fun observeForMonth(effectiveMonth: String): Flow<List<BudgetEntity>> = MutableStateFlow(budgets.values.toList())
    override suspend fun getAll(): List<BudgetEntity> = budgets.values.toList()
    override suspend fun deleteById(id: String) { budgets.remove(id) }
}

internal class FakeAppSettingDao : AppSettingDao {
    val settings = LinkedHashMap<String, AppSettingEntity>()
    override suspend fun upsert(setting: AppSettingEntity) { settings[setting.key] = setting }
    override fun observeAll(): Flow<List<AppSettingEntity>> = MutableStateFlow(settings.values.toList())
    override fun observeValue(key: String): Flow<String?> = MutableStateFlow(settings[key]?.value)
    override suspend fun getValue(key: String): String? = settings[key]?.value
    override suspend fun delete(key: String) { settings.remove(key) }
}
