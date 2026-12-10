package com.moneflect.app.ui.screens.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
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
import com.moneflect.app.data.local.entity.TransactionSourceTypes
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CibilRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.FixedDepositRepository
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.domain.engine.CreditCardAccounting
import com.moneflect.app.domain.engine.FixedDepositCalculator
import com.moneflect.app.domain.model.CompoundingFrequency
import com.moneflect.app.domain.model.CreditCardRecord
import com.moneflect.app.domain.model.FdPayoutType
import com.moneflect.app.domain.model.FixedDepositSpec
import com.moneflect.app.domain.model.Money
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModel(
    private val accountRepository: AccountRepository,
    private val creditCardRepository: CreditCardRepository,
    private val fixedDepositRepository: FixedDepositRepository,
    private val cibilRepository: CibilRepository,
    private val transactionRepository: TransactionRepository,
    private val fixedDepositCalculator: FixedDepositCalculator = FixedDepositCalculator(),
    private val creditCardAccounting: CreditCardAccounting = CreditCardAccounting(),
    private val clockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val selectedSection = MutableStateFlow(AccountsSection.BANK_CASH)
    private val selectedAccountId = MutableStateFlow<String?>(null)
    private val selectedCardId = MutableStateFlow<String?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)

    private val selectedAccountTransactions = selectedAccountId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else transactionRepository.observeByAccount(id)
    }

    private val selectedCardStatements = selectedCardId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else creditCardRepository.observeStatementsForCard(id)
    }

    private val selectedCardPayments = selectedCardId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else creditCardRepository.observePaymentsForCard(id)
    }

    private val accountsFlow = combine(
        accountRepository.observeActiveAccounts(),
        selectedAccountId,
        selectedAccountTransactions,
    ) { accounts, activeAccountId, txs ->
        Triple(accounts, activeAccountId, txs)
    }

    private val cardsFlow = combine(
        creditCardRepository.observeActiveCards(),
        selectedCardId,
        selectedCardStatements,
        selectedCardPayments,
    ) { cards, activeCardId, statements, payments ->
        CardBundle(cards, activeCardId, statements, payments)
    }

    private val depositsAndCibilFlow = combine(
        fixedDepositRepository.observeAllDeposits(),
        cibilRepository.observeHistory(),
    ) { deposits, cibil ->
        Pair(deposits, cibil)
    }

    private val uiFeedbackFlow = combine(
        selectedSection,
        statusMessage,
        errorMessage,
    ) { section, status, error ->
        Triple(section, status, error)
    }

    val uiState: StateFlow<AccountsUiState> = combine(
        accountsFlow,
        cardsFlow,
        depositsAndCibilFlow,
        uiFeedbackFlow,
    ) { accountTriple, cardBundle, depositCibilPair, feedbackTriple ->
        val (accounts, activeAccountId, accountTxs) = accountTriple
        val (deposits, cibilHistory) = depositCibilPair
        val (section, status, error) = feedbackTriple

        val totalAssetAccounts = accounts
            .filter { it.accountType != AccountTypes.MANUAL_DEBT }
            .sumOf { it.confirmedBalanceMinor ?: it.calculatedBalanceMinor }

        val cardUiModels = cardBundle.cards.map { entity ->
            val summary = creditCardAccounting.summarizeCard(
                CreditCardRecord(
                    cardId = entity.id,
                    creditLimit = Money(entity.creditLimitMinor, entity.currency),
                    currentOutstanding = Money(entity.currentOutstandingMinor, entity.currency),
                )
            )
            CreditCardUiModel(
                entity = entity,
                availableCreditMinor = summary.availableCredit.minorUnits,
                utilizationPercent = summary.utilizationPercent.toDouble(),
            )
        }

        val fdUiModels = deposits.map { entity ->
            val projection = computeFdProjection(entity)
            FixedDepositUiModel(
                entity = entity,
                projectedInterestMinor = projection.first,
                projectedMaturityMinor = projection.second,
                annualRatePercent = entity.annualInterestRateBps / 100.0,
            )
        }

        val activeFdPrincipal = deposits
            .filter { it.renewalStatus == FixedDepositStatuses.ACTIVE || it.renewalStatus == FixedDepositStatuses.AUTO_RENEW }
            .sumOf { it.principalMinor }

        AccountsUiState(
            selectedSection = section,
            accounts = accounts,
            totalAssetAccountsMinor = totalAssetAccounts,
            selectedAccountId = activeAccountId,
            selectedAccountTransactions = accountTxs,
            creditCards = cardUiModels,
            totalCardOutstandingMinor = cardBundle.cards.sumOf { it.currentOutstandingMinor },
            totalCardLimitMinor = cardBundle.cards.sumOf { it.creditLimitMinor },
            selectedCardId = cardBundle.selectedCardId,
            selectedCardStatements = cardBundle.statements,
            selectedCardPayments = cardBundle.payments,
            fixedDeposits = fdUiModels,
            totalActiveFdPrincipalMinor = activeFdPrincipal,
            cibilSnapshots = cibilHistory,
            latestCibilSnapshot = cibilHistory.firstOrNull(),
            statusMessage = status,
            errorMessage = error,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AccountsUiState(),
    )

    fun selectSection(section: AccountsSection) {
        selectedSection.value = section
    }

    fun selectAccount(accountId: String?) {
        selectedAccountId.value = if (selectedAccountId.value == accountId) null else accountId
    }

    fun selectCreditCard(cardId: String?) {
        selectedCardId.value = if (selectedCardId.value == cardId) null else cardId
    }

    fun clearMessages() {
        statusMessage.value = null
        errorMessage.value = null
    }

    // -------------------------------------------------------------------------
    // 1. Bank & Cash Accounts
    // -------------------------------------------------------------------------

    fun saveAccount(
        existingId: String? = null,
        nickname: String,
        bankOrProvider: String,
        accountType: String,
        maskedIdentifier: String?,
        openingBalanceMinor: Long,
        confirmedBalanceMinor: Long?,
        balanceConfidence: String = if (confirmedBalanceMinor != null) {
            BalanceConfidenceLevel.CONFIRMED
        } else {
            BalanceConfidenceLevel.ESTIMATED
        },
        currency: String = "INR",
    ) {
        val trimmedNickname = nickname.trim()
        val trimmedBank = bankOrProvider.trim()
        if (trimmedNickname.isEmpty() || trimmedBank.isEmpty()) {
            errorMessage.value = "Account nickname and bank/provider are required."
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                if (existingId == null) {
                    val entity = AccountEntity(
                        id = UUID.randomUUID().toString(),
                        nickname = trimmedNickname,
                        bankOrProvider = trimmedBank,
                        accountType = accountType,
                        maskedIdentifier = maskedIdentifier?.trim()?.ifEmpty { null },
                        currency = currency,
                        openingBalanceMinor = openingBalanceMinor,
                        openingBalanceEffectiveAt = now,
                        calculatedBalanceMinor = openingBalanceMinor,
                        confirmedBalanceMinor = confirmedBalanceMinor,
                        balanceConfidence = balanceConfidence,
                        balanceSource = "MANUAL",
                        lastSyncedAt = if (confirmedBalanceMinor != null) now else null,
                        createdAt = now,
                        updatedAt = now,
                    )
                    accountRepository.createAccount(entity)
                    statusMessage.value = "Account \"$trimmedNickname\" added."
                } else {
                    val existing = accountRepository.getById(existingId)
                        ?: error("Account not found.")
                    val updated = existing.copy(
                        nickname = trimmedNickname,
                        bankOrProvider = trimmedBank,
                        accountType = accountType,
                        maskedIdentifier = maskedIdentifier?.trim()?.ifEmpty { null },
                        openingBalanceMinor = openingBalanceMinor,
                        confirmedBalanceMinor = confirmedBalanceMinor,
                        balanceConfidence = balanceConfidence,
                        lastSyncedAt = if (confirmedBalanceMinor != null) now else existing.lastSyncedAt,
                    )
                    accountRepository.updateAccount(updated, reason = "User updated account details")
                    statusMessage.value = "Account \"$trimmedNickname\" updated."
                }
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not save account."
            }
        }
    }

    fun confirmAccountBalance(
        accountId: String,
        confirmedBalanceMinor: Long,
        confidence: String = BalanceConfidenceLevel.CONFIRMED,
        source: String = "MANUAL_RECONCILIATION",
    ) {
        viewModelScope.launch {
            runCatching {
                accountRepository.confirmBalance(
                    accountId = accountId,
                    confirmedBalanceMinor = confirmedBalanceMinor,
                    confidence = confidence,
                    source = source,
                )
                statusMessage.value = "Balance confirmed."
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not confirm balance."
            }
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            runCatching {
                accountRepository.archiveAccount(accountId, archived = true)
                if (selectedAccountId.value == accountId) {
                    selectedAccountId.value = null
                }
                statusMessage.value = "Account removed."
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not remove account."
            }
        }
    }

    // -------------------------------------------------------------------------
    // 2. Credit Cards
    // -------------------------------------------------------------------------

    fun saveCreditCard(
        existingId: String? = null,
        issuer: String,
        nickname: String,
        maskedIdentifier: String?,
        creditLimitMinor: Long,
        currentOutstandingMinor: Long,
        billingCycleDay: Int? = null,
        dueDayOfMonth: Int? = null,
        currency: String = "INR",
    ) {
        val trimmedIssuer = issuer.trim()
        val trimmedNickname = nickname.trim()
        if (trimmedIssuer.isEmpty() || trimmedNickname.isEmpty()) {
            errorMessage.value = "Card issuer and nickname are required."
            return
        }
        if (creditLimitMinor <= 0L) {
            errorMessage.value = "Credit limit must be greater than zero."
            return
        }
        if (currentOutstandingMinor < 0L) {
            errorMessage.value = "Outstanding balance cannot be negative."
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                val existing = existingId?.let { id ->
                    uiState.value.creditCards.firstOrNull { it.entity.id == id }?.entity
                }
                val entity = CreditCardEntity(
                    id = existingId ?: UUID.randomUUID().toString(),
                    issuer = trimmedIssuer,
                    nickname = trimmedNickname,
                    maskedIdentifier = maskedIdentifier?.trim()?.ifEmpty { null },
                    creditLimitMinor = creditLimitMinor,
                    currentOutstandingMinor = currentOutstandingMinor,
                    billingCycleDay = billingCycleDay ?: existing?.billingCycleDay,
                    dueDayOfMonth = dueDayOfMonth ?: existing?.dueDayOfMonth,
                    currency = existing?.currency ?: currency,
                    balanceConfidence = BalanceConfidenceLevel.CONFIRMED,
                    lastUpdatedAt = now,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
                creditCardRepository.upsertCard(entity)
                statusMessage.value = if (existingId == null) {
                    "Card \"$trimmedNickname\" added."
                } else {
                    "Card \"$trimmedNickname\" updated."
                }
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not save credit card."
            }
        }
    }

    fun addCardStatement(
        cardId: String,
        statementBalanceMinor: Long,
        minimumDueMinor: Long,
        statementDateMs: Long,
        dueDateMs: Long,
    ) {
        if (statementBalanceMinor < 0L || minimumDueMinor < 0L) {
            errorMessage.value = "Statement balance and minimum due must be non-negative."
            return
        }
        if (minimumDueMinor > statementBalanceMinor) {
            errorMessage.value = "Minimum due cannot exceed statement balance."
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                val status = if (statementBalanceMinor == 0L) {
                    CardStatementStatuses.PAID
                } else {
                    CardStatementStatuses.UNPAID
                }
                val statement = CardStatementEntity(
                    id = UUID.randomUUID().toString(),
                    creditCardId = cardId,
                    statementDate = statementDateMs,
                    statementBalanceMinor = statementBalanceMinor,
                    minimumDueMinor = minimumDueMinor,
                    dueDate = dueDateMs,
                    paidAmountMinor = 0L,
                    status = status,
                    sourceType = TransactionSourceTypes.MANUAL,
                    createdAt = now,
                    updatedAt = now,
                )
                creditCardRepository.upsertStatement(statement)
                statusMessage.value = "Statement recorded."
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not add statement."
            }
        }
    }

    fun recordCardRepayment(
        cardId: String,
        statementId: String?,
        sourceAccountId: String?,
        amountMinor: Long,
        paymentDateMs: Long = clockMs(),
        confirmationReference: String? = null,
    ) {
        if (amountMinor <= 0L) {
            errorMessage.value = "Repayment amount must be greater than zero."
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                val cardCurrency = uiState.value.creditCards
                    .firstOrNull { it.entity.id == cardId }
                    ?.entity
                    ?.currency
                val accountCurrency = sourceAccountId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { id -> accountRepository.getById(id)?.currency }
                val txCurrency = accountCurrency ?: cardCurrency ?: "INR"
                var linkedTransactionId: String? = null
                if (!sourceAccountId.isNullOrBlank()) {
                    val txId = UUID.randomUUID().toString()
                    transactionRepository.createTransaction(
                        TransactionEntity(
                            id = txId,
                            amountMinor = amountMinor,
                            currency = txCurrency,
                            direction = TransactionDirections.DEBIT,
                            transactionType = TransactionTypes.CREDIT_CARD_PAYMENT,
                            merchantOrDescription = "Credit Card Bill Repayment",
                            accountId = sourceAccountId,
                            creditCardId = cardId,
                            transactionDate = paymentDateMs,
                            sourceType = TransactionSourceTypes.MANUAL,
                            sourceReference = confirmationReference?.trim()?.ifEmpty { null },
                            createdAt = now,
                            updatedAt = now,
                        )
                    )
                    linkedTransactionId = txId
                }

                creditCardRepository.recordPayment(
                    CardPaymentEntity(
                        id = UUID.randomUUID().toString(),
                        creditCardId = cardId,
                        statementId = statementId,
                        sourceAccountId = sourceAccountId?.ifBlank { null },
                        transactionId = linkedTransactionId,
                        amountMinor = amountMinor,
                        paymentDate = paymentDateMs,
                        confirmationReference = confirmationReference?.trim()?.ifEmpty { null },
                        createdAt = now,
                    )
                )
                statusMessage.value = "Card payment recorded."
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not record repayment."
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Fixed Deposits
    // -------------------------------------------------------------------------

    fun saveFixedDeposit(
        existingId: String? = null,
        bankOrProvider: String,
        nickname: String?,
        principalMinor: Long,
        annualInterestRateBps: Int,
        tenureDays: Int,
        startDateMs: Long,
        compoundingFrequency: String = CompoundingFrequency.QUARTERLY.name,
        payoutType: String = FdPayoutType.CUMULATIVE.name,
        renewalStatus: String = FixedDepositStatuses.ACTIVE,
        receivingAccountId: String? = null,
        currency: String = "INR",
        notes: String? = null,
    ) {
        val trimmedBank = bankOrProvider.trim()
        if (trimmedBank.isEmpty()) {
            errorMessage.value = "Bank or provider name is required."
            return
        }
        if (principalMinor <= 0L) {
            errorMessage.value = "Principal must be greater than zero."
            return
        }
        if (annualInterestRateBps < 0) {
            errorMessage.value = "Interest rate cannot be negative."
            return
        }
        if (tenureDays <= 0) {
            errorMessage.value = "Tenure must be at least 1 day."
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                val existing = existingId?.let { fixedDepositRepository.getById(it) }
                val fdId = existingId ?: UUID.randomUUID().toString()
                val maturityDateMs = startDateMs + tenureDays * MILLIS_PER_DAY
                val tempEntity = FixedDepositEntity(
                    id = fdId,
                    bankOrProvider = trimmedBank,
                    nickname = nickname?.trim()?.ifEmpty { null },
                    principalMinor = principalMinor,
                    annualInterestRateBps = annualInterestRateBps,
                    tenureDays = tenureDays,
                    startDate = startDateMs,
                    maturityDate = maturityDateMs,
                    compoundingFrequency = compoundingFrequency,
                    payoutType = payoutType,
                    expectedMaturityValueMinor = principalMinor,
                    renewalStatus = renewalStatus,
                    receivingAccountId = receivingAccountId?.ifBlank { null },
                    currency = existing?.currency ?: currency,
                    notes = notes?.trim()?.ifEmpty { null },
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
                val (projectedInterest, projectedMaturity) = computeFdProjection(tempEntity)
                fixedDepositRepository.upsertDeposit(
                    tempEntity.copy(
                        expectedMaturityValueMinor = projectedMaturity,
                        interestEarnedMinor = when {
                            existing != null && renewalStatus == FixedDepositStatuses.MATURED -> existing.interestEarnedMinor
                            renewalStatus == FixedDepositStatuses.MATURED -> projectedInterest
                            else -> existing?.interestEarnedMinor ?: 0L
                        },
                    )
                )
                statusMessage.value = if (existingId == null) {
                    "Fixed deposit at $trimmedBank added."
                } else {
                    "Fixed deposit updated."
                }
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not save fixed deposit."
            }
        }
    }

    /**
     * Marks a fixed deposit as matured and records two separate ledger entries on the
     * receiving bank account:
     * 1. Principal return (`FD_MATURITY_PRINCIPAL` — asset movement, not income)
     * 2. Interest income (`FD_INTEREST` — separate interest income)
     */
    fun markFixedDepositMatured(
        fdId: String,
        actualInterestMinor: Long,
        receivingAccountId: String?,
        maturityTimestampMs: Long = clockMs(),
    ) {
        if (actualInterestMinor < 0L) {
            errorMessage.value = "Interest earned cannot be negative."
            return
        }
        viewModelScope.launch {
            runCatching {
                val existing = fixedDepositRepository.getById(fdId)
                    ?: error("Fixed deposit not found.")
                if (existing.renewalStatus == FixedDepositStatuses.MATURED) {
                    statusMessage.value = "FD is already marked matured."
                    errorMessage.value = null
                    return@runCatching
                }
                val targetAccountId = receivingAccountId?.ifBlank { null } ?: existing.receivingAccountId
                val updated = existing.copy(
                    renewalStatus = FixedDepositStatuses.MATURED,
                    interestEarnedMinor = actualInterestMinor,
                    expectedMaturityValueMinor = existing.principalMinor + actualInterestMinor,
                    receivingAccountId = targetAccountId,
                )
                fixedDepositRepository.upsertDeposit(updated)

                if (targetAccountId != null) {
                    val label = existing.nickname?.ifBlank { null } ?: existing.bankOrProvider
                    val now = clockMs()
                    transactionRepository.createTransaction(
                        TransactionEntity(
                            id = UUID.randomUUID().toString(),
                            amountMinor = existing.principalMinor,
                            currency = existing.currency,
                            direction = TransactionDirections.CREDIT,
                            transactionType = TransactionTypes.FD_MATURITY_PRINCIPAL,
                            merchantOrDescription = "FD Principal Return — $label",
                            accountId = targetAccountId,
                            transactionDate = maturityTimestampMs,
                            sourceType = TransactionSourceTypes.MANUAL,
                            sourceReference = existing.id,
                            createdAt = now,
                            updatedAt = now,
                        )
                    )
                    if (actualInterestMinor > 0L) {
                        transactionRepository.createTransaction(
                            TransactionEntity(
                                id = UUID.randomUUID().toString(),
                                amountMinor = actualInterestMinor,
                                currency = existing.currency,
                                direction = TransactionDirections.CREDIT,
                                transactionType = TransactionTypes.FD_INTEREST,
                                merchantOrDescription = "FD Interest Income — $label",
                                accountId = targetAccountId,
                                transactionDate = maturityTimestampMs,
                                sourceType = TransactionSourceTypes.MANUAL,
                                sourceReference = existing.id,
                                createdAt = now,
                                updatedAt = now,
                            )
                        )
                    }
                    statusMessage.value = "FD marked matured and added to your account."
                } else {
                    statusMessage.value = "FD marked matured."
                }
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not mark FD matured."
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. CIBIL Tracking (Manual / User-Imported Only — Never Fabricated)
    // -------------------------------------------------------------------------

    fun recordCibilSnapshot(
        score: Int,
        retrievedAtMs: Long = clockMs(),
        source: String = "MANUAL",
        paymentHistoryStatus: String? = null,
        creditUtilizationPercent: Int? = null,
        creditAgeMonths: Int? = null,
        recentEnquiriesCount: Int? = null,
        openAccountsCount: Int? = null,
        closedAccountsCount: Int? = null,
        notes: String? = null,
    ) {
        if (score !in CibilRepository.MIN_CIBIL_SCORE..CibilRepository.MAX_CIBIL_SCORE) {
            errorMessage.value =
                "Credit score must be between ${CibilRepository.MIN_CIBIL_SCORE} and ${CibilRepository.MAX_CIBIL_SCORE}."
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                cibilRepository.recordSnapshot(
                    CibilSnapshotEntity(
                        id = UUID.randomUUID().toString(),
                        score = score,
                        retrievedAt = retrievedAtMs,
                        source = source.trim().ifEmpty { "MANUAL" },
                        paymentHistoryStatus = paymentHistoryStatus?.trim()?.ifEmpty { null },
                        creditUtilizationPercent = creditUtilizationPercent,
                        creditAgeMonths = creditAgeMonths,
                        recentEnquiriesCount = recentEnquiriesCount,
                        openAccountsCount = openAccountsCount,
                        closedAccountsCount = closedAccountsCount,
                        notes = notes?.trim()?.ifEmpty { null },
                        createdAt = now,
                    )
                )
                statusMessage.value = "Credit score ($score) saved."
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not save credit score."
            }
        }
    }

    fun deleteCibilSnapshot(id: String) {
        viewModelScope.launch {
            runCatching {
                cibilRepository.deleteSnapshot(id)
                statusMessage.value = "Credit score removed."
                errorMessage.value = null
            }.onFailure { err ->
                errorMessage.value = err.message ?: "Could not remove credit score."
            }
        }
    }

    private fun computeFdProjection(entity: FixedDepositEntity): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        val startLocal = Instant.ofEpochMilli(entity.startDate).atZone(zone).toLocalDate()
        val maturityLocal = Instant.ofEpochMilli(entity.maturityDate).atZone(zone).toLocalDate()
        val safeMaturity = if (maturityLocal.isBefore(startLocal)) startLocal else maturityLocal
        val compounding = runCatching {
            CompoundingFrequency.valueOf(entity.compoundingFrequency)
        }.getOrDefault(CompoundingFrequency.QUARTERLY)
        val payout = runCatching {
            FdPayoutType.valueOf(entity.payoutType)
        }.getOrDefault(FdPayoutType.CUMULATIVE)

        val spec = FixedDepositSpec(
            fdId = entity.id,
            principal = Money(entity.principalMinor, entity.currency),
            annualInterestRatePercent = BigDecimal.valueOf(entity.annualInterestRateBps.toLong(), 2),
            startDate = startLocal,
            maturityDate = safeMaturity,
            compounding = compounding,
            payoutType = payout,
            sourceBankAccountId = entity.receivingAccountId ?: "manual-source",
            receivingBankAccountId = entity.receivingAccountId ?: "manual-source",
        )
        val projection = fixedDepositCalculator.projectMaturity(spec)
        return projection.totalInterestEarned.minorUnits to projection.maturityPayout.minorUnits
    }

    private data class CardBundle(
        val cards: List<CreditCardEntity>,
        val selectedCardId: String?,
        val statements: List<CardStatementEntity>,
        val payments: List<CardPaymentEntity>,
    )

    companion object {
        private const val MILLIS_PER_DAY = 86_400_000L

        fun factory(
            accountRepository: AccountRepository,
            creditCardRepository: CreditCardRepository,
            fixedDepositRepository: FixedDepositRepository,
            cibilRepository: CibilRepository,
            transactionRepository: TransactionRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AccountsViewModel(
                    accountRepository = accountRepository,
                    creditCardRepository = creditCardRepository,
                    fixedDepositRepository = fixedDepositRepository,
                    cibilRepository = cibilRepository,
                    transactionRepository = transactionRepository,
                ) as T
            }
        }
    }
}
