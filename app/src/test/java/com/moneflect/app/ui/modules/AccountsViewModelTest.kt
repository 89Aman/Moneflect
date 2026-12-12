package com.moneflect.app.ui.modules

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CardStatementStatuses
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.FixedDepositStatuses
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CibilRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.FixedDepositRepository
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.domain.model.CompoundingFrequency
import com.moneflect.app.domain.model.FdPayoutType
import com.moneflect.app.ui.screens.accounts.AccountsSection
import com.moneflect.app.ui.screens.accounts.AccountsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var auditDao: ReactiveFakeAuditEventDao
    private lateinit var accountDao: ReactiveFakeAccountDao
    private lateinit var creditCardDao: ReactiveFakeCreditCardDao
    private lateinit var fdDao: ReactiveFakeFixedDepositDao
    private lateinit var cibilDao: ReactiveFakeCibilSnapshotDao
    private lateinit var transactionDao: ReactiveFakeTransactionDao

    private lateinit var viewModel: AccountsViewModel
    private var nowMs = 1_750_000_000_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        auditDao = ReactiveFakeAuditEventDao()
        accountDao = ReactiveFakeAccountDao()
        creditCardDao = ReactiveFakeCreditCardDao()
        fdDao = ReactiveFakeFixedDepositDao()
        cibilDao = ReactiveFakeCibilSnapshotDao()
        transactionDao = ReactiveFakeTransactionDao()

        val clock = { nowMs }
        viewModel = AccountsViewModel(
            accountRepository = AccountRepository(accountDao, auditDao, clock),
            creditCardRepository = CreditCardRepository(creditCardDao, auditDao, clock),
            fixedDepositRepository = FixedDepositRepository(fdDao, auditDao, clock),
            cibilRepository = CibilRepository(cibilDao, auditDao, clock),
            transactionRepository = TransactionRepository(transactionDao, auditDao, clockMs = clock),
            clockMs = clock,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun bankAccountCrudConfirmBalanceAndHistory() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect() }

        viewModel.saveAccount(
            nickname = "Primary Savings",
            bankOrProvider = "HDFC Bank",
            accountType = AccountTypes.BANK_SAVINGS,
            maskedIdentifier = "XXXX 4821",
            openingBalanceMinor = 5_000_000L,
            confirmedBalanceMinor = null,
        )

        val created = viewModel.uiState.value.accounts.single()
        assertEquals("Primary Savings", created.nickname)
        assertEquals("XXXX 4821", created.maskedIdentifier)
        assertEquals(BalanceConfidenceLevel.ESTIMATED, created.balanceConfidence)
        assertEquals(5_000_000L, viewModel.uiState.value.totalAssetAccountsMinor)

        // Confirm balance
        viewModel.confirmAccountBalance(
            accountId = created.id,
            confirmedBalanceMinor = 5_250_000L,
            confidence = BalanceConfidenceLevel.CONFIRMED,
        )
        val confirmed = viewModel.uiState.value.accounts.single()
        assertEquals(5_250_000L, confirmed.confirmedBalanceMinor)
        assertEquals(BalanceConfidenceLevel.CONFIRMED, confirmed.balanceConfidence)
        assertEquals(5_250_000L, viewModel.uiState.value.totalAssetAccountsMinor)

        // Account-level transaction history
        transactionDao.upsert(
            TransactionEntity(
                id = "tx-1",
                amountMinor = 45_000L,
                currency = "INR",
                direction = TransactionDirections.DEBIT,
                transactionType = TransactionTypes.EXPENSE,
                merchantOrDescription = "Fresh Groceries",
                accountId = created.id,
                transactionDate = nowMs,
                createdAt = nowMs,
                updatedAt = nowMs,
            )
        )
        viewModel.selectAccount(created.id)
        assertEquals(created.id, viewModel.uiState.value.selectedAccountId)
        assertEquals(1, viewModel.uiState.value.selectedAccountTransactions.size)
        assertEquals("Fresh Groceries", viewModel.uiState.value.selectedAccountTransactions.first().merchantOrDescription)

        // Archive / delete account
        viewModel.deleteAccount(created.id)
        assertTrue(viewModel.uiState.value.accounts.isEmpty())
        assertNull(viewModel.uiState.value.selectedAccountId)
        assertTrue(auditDao.events.size >= 3)
    }

    @Test
    fun creditCardUtilizationStatementAndPartialThenFullRepayment() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect() }

        // Create a bank account to pay from
        viewModel.saveAccount(
            nickname = "Salary Bank",
            bankOrProvider = "ICICI",
            accountType = AccountTypes.BANK_SAVINGS,
            maskedIdentifier = "XXXX 1111",
            openingBalanceMinor = 10_000_000L,
            confirmedBalanceMinor = 10_000_000L,
        )
        val bankAccountId = viewModel.uiState.value.accounts.single().id

        // Create credit card with 1,00,000 limit and 25,000 outstanding -> 25% utilization
        viewModel.saveCreditCard(
            issuer = "HDFC",
            nickname = "Regalia",
            maskedIdentifier = "XXXX 9012",
            creditLimitMinor = 10_000_000L,
            currentOutstandingMinor = 2_500_000L,
        )

        val cardUi = viewModel.uiState.value.creditCards.single()
        assertEquals(25.0, cardUi.utilizationPercent, 0.01)
        assertEquals(7_500_000L, cardUi.availableCreditMinor)

        // Select card and add statement for 25,000
        viewModel.selectCreditCard(cardUi.entity.id)
        viewModel.addCardStatement(
            cardId = cardUi.entity.id,
            statementBalanceMinor = 2_500_000L,
            minimumDueMinor = 125_000L,
            statementDateMs = nowMs,
            dueDateMs = nowMs + 15 * 86_400_000L,
        )

        val stmt = viewModel.uiState.value.selectedCardStatements.single()
        assertEquals(CardStatementStatuses.UNPAID, stmt.status)

        // Partial repayment of 10,000
        viewModel.recordCardRepayment(
            cardId = cardUi.entity.id,
            statementId = stmt.id,
            sourceAccountId = bankAccountId,
            amountMinor = 1_000_000L,
            confirmationReference = "UTR-PARTIAL",
        )

        val afterPartialCard = viewModel.uiState.value.creditCards.single()
        val afterPartialStmt = viewModel.uiState.value.selectedCardStatements.single()
        assertEquals(1_500_000L, afterPartialCard.entity.currentOutstandingMinor)
        assertEquals(15.0, afterPartialCard.utilizationPercent, 0.01)
        assertEquals(CardStatementStatuses.PARTIALLY_PAID, afterPartialStmt.status)
        assertEquals(1_000_000L, afterPartialStmt.paidAmountMinor)

        // Verify liability settlement transaction created on bank account
        val paymentTxs = transactionDao.getAllActive().filter {
            it.transactionType == TransactionTypes.CREDIT_CARD_PAYMENT
        }
        assertEquals(1, paymentTxs.size)
        assertEquals(1_000_000L, paymentTxs.single().amountMinor)

        // Remaining repayment of 15,000 -> PAID
        viewModel.recordCardRepayment(
            cardId = cardUi.entity.id,
            statementId = stmt.id,
            sourceAccountId = bankAccountId,
            amountMinor = 1_500_000L,
            confirmationReference = "UTR-FINAL",
        )
        val afterFullStmt = viewModel.uiState.value.selectedCardStatements.single()
        assertEquals(CardStatementStatuses.PAID, afterFullStmt.status)
        assertEquals(0L, viewModel.uiState.value.creditCards.single().entity.currentOutstandingMinor)
        assertEquals(2, viewModel.uiState.value.selectedCardPayments.size)
    }

    @Test
    fun fixedDepositProjectionAndMarkMaturedSplitsPrincipalAndInterest() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect() }

        viewModel.saveAccount(
            nickname = "SBI Savings",
            bankOrProvider = "SBI",
            accountType = AccountTypes.BANK_SAVINGS,
            maskedIdentifier = "XXXX 7777",
            openingBalanceMinor = 5_000_000L,
            confirmedBalanceMinor = 5_000_000L,
        )
        val receivingAccountId = viewModel.uiState.value.accounts.single().id

        // 1,00,000 INR at 7.00% quarterly cumulative for 365 days
        viewModel.saveFixedDeposit(
            bankOrProvider = "SBI",
            nickname = "Tax Saver FD",
            principalMinor = 10_000_000L,
            annualInterestRateBps = 700,
            tenureDays = 365,
            startDateMs = nowMs,
            compoundingFrequency = CompoundingFrequency.QUARTERLY.name,
            payoutType = FdPayoutType.CUMULATIVE.name,
            receivingAccountId = receivingAccountId,
        )

        val fdUi = viewModel.uiState.value.fixedDeposits.single()
        assertTrue(fdUi.projectedInterestMinor > 700_000L) // ~7.1859% effective yield
        assertEquals(
            fdUi.entity.principalMinor + fdUi.projectedInterestMinor,
            fdUi.projectedMaturityMinor,
        )
        assertEquals(10_000_000L, viewModel.uiState.value.totalActiveFdPrincipalMinor)

        // Mark matured with actual interest 718_590 minor units
        viewModel.markFixedDepositMatured(
            fdId = fdUi.entity.id,
            actualInterestMinor = 718_590L,
            receivingAccountId = receivingAccountId,
        )

        val matured = viewModel.uiState.value.fixedDeposits.single().entity
        assertEquals(FixedDepositStatuses.MATURED, matured.renewalStatus)
        assertEquals(718_590L, matured.interestEarnedMinor)
        assertEquals(0L, viewModel.uiState.value.totalActiveFdPrincipalMinor)

        val allTxs = transactionDao.getAllActive()
        val principalTx = allTxs.single { it.transactionType == TransactionTypes.FD_MATURITY_PRINCIPAL }
        val interestTx = allTxs.single { it.transactionType == TransactionTypes.FD_INTEREST }
        assertEquals(10_000_000L, principalTx.amountMinor)
        assertEquals(receivingAccountId, principalTx.accountId)
        assertEquals(718_590L, interestTx.amountMinor)
        assertEquals(receivingAccountId, interestTx.accountId)
    }

    @Test
    fun cibilManualEntryValidatesRangeAndTracksFactors() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect() }
        viewModel.selectSection(AccountsSection.CIBIL)
        assertEquals(AccountsSection.CIBIL, viewModel.uiState.value.selectedSection)

        // Reject out-of-range score
        viewModel.recordCibilSnapshot(score = 250)
        assertTrue(viewModel.uiState.value.cibilSnapshots.isEmpty())
        assertNotNull(viewModel.uiState.value.errorMessage)

        viewModel.recordCibilSnapshot(score = 950)
        assertTrue(viewModel.uiState.value.cibilSnapshots.isEmpty())

        // Valid entry with factors
        viewModel.recordCibilSnapshot(
            score = 782,
            retrievedAtMs = nowMs,
            source = "CIBIL",
            paymentHistoryStatus = "100% On-Time",
            creditUtilizationPercent = 18,
            creditAgeMonths = 48,
            recentEnquiriesCount = 1,
            openAccountsCount = 4,
            closedAccountsCount = 2,
            notes = "Annual free report",
        )

        assertNull(viewModel.uiState.value.errorMessage)
        val latest = viewModel.uiState.value.latestCibilSnapshot
        assertNotNull(latest)
        assertEquals(782, latest!!.score)
        assertEquals("100% On-Time", latest.paymentHistoryStatus)
        assertEquals(18, latest.creditUtilizationPercent)

        // Delete snapshot
        viewModel.deleteCibilSnapshot(latest.id)
        assertTrue(viewModel.uiState.value.cibilSnapshots.isEmpty())
        assertNull(viewModel.uiState.value.latestCibilSnapshot)
    }
}

// =============================================================================
// Reactive In-Memory DAO Fakes for AccountsViewModelTest
// =============================================================================

private class ReactiveFakeAuditEventDao : AuditEventDao {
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

private class ReactiveFakeAccountDao : AccountDao {
    private val map = LinkedHashMap<String, AccountEntity>()
    private val flow = MutableStateFlow<List<AccountEntity>>(emptyList())

    private fun refresh() {
        flow.value = map.values.filter { !it.isArchived }
    }

    override suspend fun upsert(account: AccountEntity) {
        map[account.id] = account
        refresh()
    }

    override suspend fun update(account: AccountEntity) = upsert(account)
    override suspend fun getById(id: String): AccountEntity? = map[id]
    override fun observeActiveAccounts(): Flow<List<AccountEntity>> = flow
    override fun observeAllAccounts(): Flow<List<AccountEntity>> = flow
    override suspend fun getAllAccounts(): List<AccountEntity> = map.values.toList()
    override fun observeTotalAssetAccountsBalanceMinor(): Flow<Long> = flow.map { list ->
        list.filter { it.accountType != AccountTypes.MANUAL_DEBT }
            .sumOf { it.confirmedBalanceMinor ?: it.calculatedBalanceMinor }
    }
    override fun observeTotalManualDebtMinor(): Flow<Long> = flow.map { list ->
        list.filter { it.accountType == AccountTypes.MANUAL_DEBT }
            .sumOf { it.confirmedBalanceMinor ?: it.calculatedBalanceMinor }
    }
    override suspend fun updateCalculatedBalance(accountId: String, calculatedBalanceMinor: Long, updatedAt: Long) {
        val current = map[accountId] ?: return
        upsert(current.copy(calculatedBalanceMinor = calculatedBalanceMinor, updatedAt = updatedAt))
    }
    override suspend fun confirmBalance(
        accountId: String,
        confirmedBalanceMinor: Long,
        confidence: String,
        source: String,
        syncedAt: Long,
    ) {
        val current = map[accountId] ?: return
        upsert(
            current.copy(
                confirmedBalanceMinor = confirmedBalanceMinor,
                balanceConfidence = confidence,
                balanceSource = source,
                lastSyncedAt = syncedAt,
                updatedAt = syncedAt,
            )
        )
    }
    override suspend fun setArchived(accountId: String, archived: Boolean, updatedAt: Long) {
        val current = map[accountId] ?: return
        upsert(current.copy(isArchived = archived, updatedAt = updatedAt))
    }
}

private class ReactiveFakeCreditCardDao : CreditCardDao {
    private val cards = LinkedHashMap<String, CreditCardEntity>()
    private val statements = LinkedHashMap<String, CardStatementEntity>()
    private val payments = mutableListOf<CardPaymentEntity>()

    private val cardsFlow = MutableStateFlow<List<CreditCardEntity>>(emptyList())
    private val statementsFlow = MutableStateFlow<List<CardStatementEntity>>(emptyList())
    private val paymentsFlow = MutableStateFlow<List<CardPaymentEntity>>(emptyList())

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
        val current = cards[cardId] ?: return
        upsertCard(
            current.copy(
                currentOutstandingMinor = outstandingMinor,
                updatedAt = updatedAt,
                lastUpdatedAt = updatedAt,
            )
        )
    }

    override suspend fun upsertStatement(statement: CardStatementEntity) {
        statements[statement.id] = statement
        statementsFlow.value = statements.values.sortedByDescending { it.statementDate }
    }

    override suspend fun getStatementById(statementId: String): CardStatementEntity? = statements[statementId]
    override fun observeStatementsForCard(cardId: String): Flow<List<CardStatementEntity>> =
        statementsFlow.map { list -> list.filter { it.creditCardId == cardId } }
    override suspend fun getAllStatements(): List<CardStatementEntity> = statements.values.toList()
    override fun observeUpcomingStatements(fromMillis: Long, toMillis: Long): Flow<List<CardStatementEntity>> =
        statementsFlow.map { list -> list.filter { it.status != "PAID" && it.dueDate in fromMillis..toMillis } }

    override suspend fun updateStatementPaymentProgress(
        statementId: String,
        paidAmountMinor: Long,
        status: String,
        updatedAt: Long,
    ) {
        val current = statements[statementId] ?: return
        upsertStatement(current.copy(paidAmountMinor = paidAmountMinor, status = status, updatedAt = updatedAt))
    }

    override suspend fun insertPayment(payment: CardPaymentEntity) {
        payments.add(payment)
        paymentsFlow.value = payments.sortedByDescending { it.paymentDate }
    }

    override fun observePaymentsForCard(cardId: String): Flow<List<CardPaymentEntity>> =
        paymentsFlow.map { list -> list.filter { it.creditCardId == cardId } }
    override suspend fun getAllPayments(): List<CardPaymentEntity> = payments.toList()
}

private class ReactiveFakeFixedDepositDao : FixedDepositDao {
    private val map = LinkedHashMap<String, FixedDepositEntity>()
    private val flow = MutableStateFlow<List<FixedDepositEntity>>(emptyList())

    override suspend fun upsert(deposit: FixedDepositEntity) {
        map[deposit.id] = deposit
        flow.value = map.values.sortedBy { it.maturityDate }
    }

    override suspend fun update(deposit: FixedDepositEntity) = upsert(deposit)
    override suspend fun getById(id: String): FixedDepositEntity? = map[id]
    override fun observeActiveDeposits(): Flow<List<FixedDepositEntity>> = flow.map { list ->
        list.filter { it.renewalStatus == FixedDepositStatuses.ACTIVE || it.renewalStatus == FixedDepositStatuses.AUTO_RENEW }
    }
    override fun observeAllDeposits(): Flow<List<FixedDepositEntity>> = flow
    override suspend fun getAllDeposits(): List<FixedDepositEntity> = map.values.toList()
    override fun observeUpcomingMaturities(fromMillis: Long, toMillis: Long): Flow<List<FixedDepositEntity>> =
        observeActiveDeposits().map { list -> list.filter { it.maturityDate in fromMillis..toMillis } }
    override fun observeTotalActivePrincipalMinor(): Flow<Long> =
        observeActiveDeposits().map { list -> list.sumOf { it.principalMinor } }
    override suspend fun deleteById(id: String) {
        map.remove(id)
        flow.value = map.values.sortedBy { it.maturityDate }
    }
}

private class ReactiveFakeCibilSnapshotDao : CibilSnapshotDao {
    private val map = LinkedHashMap<String, CibilSnapshotEntity>()
    private val flow = MutableStateFlow<List<CibilSnapshotEntity>>(emptyList())

    override suspend fun upsert(snapshot: CibilSnapshotEntity) {
        map[snapshot.id] = snapshot
        flow.value = map.values.sortedByDescending { it.retrievedAt }
    }

    override fun observeHistory(): Flow<List<CibilSnapshotEntity>> = flow
    override fun observeLatest(): Flow<CibilSnapshotEntity?> = flow.map { it.firstOrNull() }
    override suspend fun getAll(): List<CibilSnapshotEntity> = map.values.toList()
    override suspend fun deleteById(id: String) {
        map.remove(id)
        flow.value = map.values.sortedByDescending { it.retrievedAt }
    }
}

private class ReactiveFakeTransactionDao : TransactionDao {
    private val map = LinkedHashMap<String, TransactionEntity>()
    private val sources = mutableListOf<TransactionSourceEntity>()
    private val flow = MutableStateFlow<List<TransactionEntity>>(emptyList())

    private fun refresh() {
        flow.value = map.values.filter { !it.isDeleted }.sortedByDescending { it.transactionDate }
    }

    override suspend fun upsert(transaction: TransactionEntity) {
        map[transaction.id] = transaction
        refresh()
    }

    override suspend fun update(transaction: TransactionEntity) = upsert(transaction)
    override suspend fun getById(id: String): TransactionEntity? = map[id]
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
        toDate: Long?,
    ): Flow<List<TransactionEntity>> = flow
    override fun observeByAccount(accountId: String): Flow<List<TransactionEntity>> =
        flow.map { list -> list.filter { it.accountId == accountId || it.counterpartyAccountId == accountId } }
    override fun observeByCreditCard(creditCardId: String): Flow<List<TransactionEntity>> =
        flow.map { list -> list.filter { it.creditCardId == creditCardId } }
    override fun observePeriodIncomeMinor(fromDate: Long, toDate: Long): Flow<Long> = MutableStateFlow(0L)
    override fun observePeriodNetExpenseMinor(fromDate: Long, toDate: Long): Flow<Long> = MutableStateFlow(0L)
    override suspend fun softDelete(id: String, updatedAt: Long) {
        val current = map[id] ?: return
        map[id] = current.copy(isDeleted = true, updatedAt = updatedAt)
        refresh()
    }
    override suspend fun getAllActive(): List<TransactionEntity> = map.values.filter { !it.isDeleted }
    override suspend fun insertSource(source: TransactionSourceEntity) { sources.add(source) }
    override suspend fun getSourcesForTransaction(transactionId: String): List<TransactionSourceEntity> =
        sources.filter { it.transactionId == transactionId }
    override suspend fun getSourceByExternalId(sourceType: String, externalSourceId: String): TransactionSourceEntity? =
        sources.firstOrNull { it.sourceType == sourceType && it.externalSourceId == externalSourceId }
    override suspend fun getSourcesByBankReferenceId(bankReferenceId: String): List<TransactionSourceEntity> =
        sources.filter { it.bankReferenceId.equals(bankReferenceId, ignoreCase = true) }
    override suspend fun getAllExternalSourceIds(sourceType: String): List<String> =
        sources.filter { it.sourceType == sourceType }.mapNotNull { it.externalSourceId }
}
