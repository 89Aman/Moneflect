package com.moneflect.app.integration.part2

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.CategoryRepository
import com.moneflect.part2.contracts.repository.MerchantRuleRepository
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.repository.TransactionSourceRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class Part2TransactionRepositoryAdapter(
    private val transactionDao: TransactionDao,
    private val accountDao: AccountDao,
    private val creditCardDao: CreditCardDao? = null,
    private val categoryDao: CategoryDao? = null,
) : TransactionRepository {

    override suspend fun findById(id: String): NormalizedTransaction? =
        transactionDao.getById(id)?.toPart2Model()

    override suspend fun findByReferenceId(referenceId: String): List<NormalizedTransaction> {
        val normalized = referenceId.trim()
        if (normalized.isEmpty()) return emptyList()
        return transactionDao.getAllActive()
            .filter { it.sourceReference.equals(normalized, ignoreCase = true) }
            .map { it.toPart2Model() }
    }

    override suspend fun findByTimeWindow(
        startEpochMillis: Long,
        endEpochMillis: Long,
    ): List<NormalizedTransaction> =
        transactionDao.getAllActive()
            .filter { it.transactionDate in startEpochMillis..endEpochMillis }
            .map { it.toPart2Model() }

    override suspend fun findAllActive(): List<NormalizedTransaction> =
        transactionDao.getAllActive().map { it.toPart2Model() }

    override suspend fun upsert(transaction: NormalizedTransaction) {
        val existing = transactionDao.getById(transaction.id)
        val now = transaction.updatedAtEpochMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val bankName = extractBankName(transaction)
        val resolvedAccountId = resolveAccountId(
            transaction = transaction,
            existingAccountId = existing?.accountId,
            bankName = bankName,
            now = now,
        )
        val resolvedCreditCardId = resolveAndUpdateCreditCard(
            transaction = transaction,
            isNewTransaction = existing == null,
            bankName = bankName,
            now = now,
        )

        val rawEntity = transaction.toPart1Entity(
            resolvedAccountId = resolvedAccountId,
            existing = existing,
        ).let { mapped ->
            if (mapped.creditCardId == null && resolvedCreditCardId != null) {
                mapped.copy(creditCardId = resolvedCreditCardId)
            } else {
                mapped
            }
        }
        val safeCategoryId = rawEntity.categoryId?.takeIf { catId ->
            categoryDao == null || categoryDao.getById(catId) != null
        }
        val safeCardId = rawEntity.creditCardId?.takeIf { cardId ->
            creditCardDao == null || creditCardDao.getCardById(cardId) != null
        }
        val entity = rawEntity.copy(
            categoryId = safeCategoryId,
            creditCardId = safeCardId,
        )
        transactionDao.upsert(entity)

        if (existing == null) {
            updateAccountBalanceOnNewTransaction(
                accountId = resolvedAccountId,
                transaction = transaction,
                now = now,
            )
        }
    }

    private fun extractBankName(transaction: NormalizedTransaction): String? =
        PhoneSmsScanner.extractBankName(
            sender = transaction.primarySourceReference.orEmpty(),
            body = "${transaction.merchant} ${transaction.description.orEmpty()}",
        )

    private suspend fun resolveAccountId(
        transaction: NormalizedTransaction,
        existingAccountId: String?,
        bankName: String?,
        now: Long,
    ): String {
        transaction.accountId?.takeIf { it.isNotBlank() }?.let { id ->
            val existingAccount = accountDao.getById(id)
            if (existingAccount != null) {
                upgradeGenericAccountNameIfNeeded(existingAccount, bankName, now)
                return id
            }
        }
        existingAccountId?.takeIf { it.isNotBlank() }?.let { id ->
            if (accountDao.getById(id) != null) {
                return id
            }
        }

        val allAccounts = accountDao.getAllAccounts()
        val suffix = transaction.maskedAccountSuffix
            ?.trim()
            ?.takeLast(4)
            ?.takeIf { it.isNotEmpty() }
        val knownCardWithSuffix = suffix?.let { s ->
            creditCardDao?.getAllCards()?.any { !it.isArchived && it.maskedIdentifier?.takeLast(4) == s } == true
        } ?: false
        val isCreditCardTx = transaction.type == TransactionType.CREDIT_CARD_PURCHASE ||
            knownCardWithSuffix ||
            PhoneSmsScanner.isCreditCardMessage("${transaction.merchant} ${transaction.description.orEmpty()}")

        if (suffix != null && !isCreditCardTx) {
            allAccounts.firstOrNull {
                !it.isArchived && it.maskedIdentifier?.takeLast(4) == suffix
            }?.let { matched ->
                upgradeGenericAccountNameIfNeeded(matched, bankName, now)
                return matched.id
            }

            return createAutoDiscoveredAccount(
                transaction = transaction,
                allAccounts = allAccounts,
                suffix = suffix,
                nickname = "${bankName ?: "Bank"} ••$suffix",
                bankOrProvider = bankName ?: "Auto-discovered",
            )
        }

        allAccounts.firstOrNull { !it.isArchived }?.let { return it.id }

        return createAutoDiscoveredAccount(
            transaction = transaction,
            allAccounts = allAccounts,
            suffix = null,
            nickname = if (isCreditCardTx) "Primary Bank" else (bankName ?: "Primary Bank"),
            bankOrProvider = if (isCreditCardTx) "Auto-discovered" else (bankName ?: "Auto-discovered"),
        )
    }

    private suspend fun upgradeGenericAccountNameIfNeeded(
        account: AccountEntity?,
        bankName: String?,
        now: Long,
    ) {
        if (account == null || bankName == null) return
        val suffix = account.maskedIdentifier?.takeLast(4)?.takeIf { it.isNotEmpty() } ?: return
        if (account.nickname == "Bank ••$suffix") {
            accountDao.upsert(
                account.copy(
                    nickname = "$bankName ••$suffix",
                    bankOrProvider = bankName,
                    updatedAt = now,
                ),
            )
        }
    }

    private suspend fun resolveAndUpdateCreditCard(
        transaction: NormalizedTransaction,
        isNewTransaction: Boolean,
        bankName: String?,
        now: Long,
    ): String? {
        val dao = creditCardDao ?: return null
        val suffix = transaction.maskedAccountSuffix
            ?.trim()
            ?.takeLast(4)
            ?.takeIf { it.isNotEmpty() }
        val allCards = dao.getAllCards()
        val matchesKnownCard = suffix != null && allCards.any { !it.isArchived && it.maskedIdentifier?.takeLast(4) == suffix }
        val isCreditCardTx = transaction.type == TransactionType.CREDIT_CARD_PURCHASE ||
            transaction.type == TransactionType.CREDIT_CARD_REPAYMENT ||
            matchesKnownCard ||
            PhoneSmsScanner.isCreditCardMessage("${transaction.merchant} ${transaction.description.orEmpty()}")
        if (!isCreditCardTx) return null

        var card = transaction.counterpartyAccountId?.let { id -> allCards.firstOrNull { it.id == id } }
            ?: transaction.accountId?.let { id -> allCards.firstOrNull { it.id == id } }
            ?: suffix?.let { s ->
                allCards.firstOrNull { !it.isArchived && it.maskedIdentifier?.takeLast(4) == s }
            }

        if (card == null && suffix != null) {
            val baseId = "cc_auto_$suffix"
            val cardId = if (allCards.none { it.id == baseId }) {
                baseId
            } else {
                "${baseId}_${java.util.UUID.randomUUID().toString().take(8)}"
            }
            card = CreditCardEntity(
                id = cardId,
                issuer = bankName ?: "Card",
                nickname = "${bankName ?: "Card"} ••$suffix",
                maskedIdentifier = suffix,
                creditLimitMinor = 0L,
                currentOutstandingMinor = 0L,
                currency = transaction.currency.ifBlank { "INR" },
                balanceConfidence = BalanceConfidenceLevel.ESTIMATED,
                lastUpdatedAt = now,
                isArchived = false,
                createdAt = now,
                updatedAt = now,
            )
            dao.upsertCard(card)
        }

        val resolvedCard = card ?: return null

        val upgradedCard = if (bankName != null && suffix != null && resolvedCard.nickname == "Card ••$suffix") {
            resolvedCard.copy(
                issuer = bankName,
                nickname = "$bankName ••$suffix",
                updatedAt = now,
            )
        } else {
            resolvedCard
        }

        if (isNewTransaction) {
            val updatedOutstanding = when {
                transaction.type == TransactionType.CREDIT_CARD_PURCHASE ||
                    (transaction.type != TransactionType.CREDIT_CARD_REPAYMENT &&
                        transaction.direction == TransactionDirection.DEBIT) ->
                    upgradedCard.currentOutstandingMinor + transaction.amountMinor
                transaction.type == TransactionType.CREDIT_CARD_REPAYMENT ||
                    transaction.direction == TransactionDirection.CREDIT ->
                    (upgradedCard.currentOutstandingMinor - transaction.amountMinor).coerceAtLeast(0L)
                else -> upgradedCard.currentOutstandingMinor
            }
            dao.upsertCard(
                upgradedCard.copy(
                    currentOutstandingMinor = updatedOutstanding,
                    lastUpdatedAt = now,
                    updatedAt = now,
                ),
            )
        } else if (upgradedCard !== resolvedCard) {
            dao.upsertCard(upgradedCard)
        }

        return resolvedCard.id
    }

    private suspend fun updateAccountBalanceOnNewTransaction(
        accountId: String,
        transaction: NormalizedTransaction,
        now: Long,
    ) {
        val account = accountDao.getById(accountId) ?: return
        val shouldAdjustAccountBalance =
            transaction.type != TransactionType.CREDIT_CARD_PURCHASE ||
                account.accountType == AccountTypes.MANUAL_DEBT
        val newCalculatedBalance = if (shouldAdjustAccountBalance) {
            val delta = if (transaction.direction == TransactionDirection.CREDIT) {
                transaction.amountMinor
            } else {
                -transaction.amountMinor
            }
            account.calculatedBalanceMinor + delta
        } else {
            account.calculatedBalanceMinor
        }

        val availableBalanceMinor = transaction.description
            ?.let(PhoneSmsScanner::extractAvailableBalanceMinor)

        val updatedAccount = if (availableBalanceMinor != null) {
            account.copy(
                calculatedBalanceMinor = newCalculatedBalance,
                confirmedBalanceMinor = availableBalanceMinor,
                balanceConfidence = BalanceConfidenceLevel.CONFIRMED,
                balanceSource = "SMS_BALANCE",
                lastSyncedAt = now,
                updatedAt = now,
            )
        } else {
            account.copy(
                calculatedBalanceMinor = newCalculatedBalance,
                updatedAt = now,
            )
        }
        accountDao.upsert(updatedAccount)
    }

    private suspend fun createAutoDiscoveredAccount(
        transaction: NormalizedTransaction,
        allAccounts: List<AccountEntity>,
        suffix: String?,
        nickname: String,
        bankOrProvider: String,
    ): String {
        val now = transaction.updatedAtEpochMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val baseId = if (suffix != null) "acc_auto_$suffix" else "acc_auto_primary"
        val accountId = if (allAccounts.none { it.id == baseId }) {
            baseId
        } else {
            "${baseId}_${java.util.UUID.randomUUID().toString().take(8)}"
        }

        val entity = AccountEntity(
            id = accountId,
            nickname = nickname,
            bankOrProvider = bankOrProvider,
            accountType = AccountTypes.BANK_SAVINGS,
            maskedIdentifier = suffix,
            currency = transaction.currency.ifBlank { "INR" },
            openingBalanceMinor = 0L,
            openingBalanceEffectiveAt = transaction.occurredAtEpochMillis.takeIf { it > 0L } ?: now,
            calculatedBalanceMinor = 0L,
            confirmedBalanceMinor = null,
            balanceConfidence = BalanceConfidenceLevel.ESTIMATED,
            balanceSource = "AUTO_DISCOVERED",
            lastSyncedAt = now,
            isArchived = false,
            createdAt = now,
            updatedAt = now,
        )
        accountDao.upsert(entity)
        return accountId
    }

    override suspend fun updateCategory(
        transactionId: String,
        categoryId: String,
        state: CategorizationState,
        isUserConfirmed: Boolean,
        updatedAtEpochMillis: Long,
    ) {
        val existing = transactionDao.getById(transactionId) ?: return
        val mappedState = when {
            isUserConfirmed -> CategorizationStates.USER_CONFIRMED
            state == CategorizationState.RULE_MATCHED -> CategorizationStates.AUTO_RULE
            state == CategorizationState.AI_SUGGESTED -> CategorizationStates.AI_SUGGESTED
            else -> CategorizationStates.NEEDS_REVIEW
        }
        transactionDao.upsert(
            existing.copy(
                categoryId = categoryId,
                categorizationState = mappedState,
                updatedAt = updatedAtEpochMillis,
            ),
        )
    }
}

internal class Part2TransactionSourceRepositoryAdapter(
    private val transactionDao: TransactionDao,
) : TransactionSourceRepository {

    override suspend fun findBySourceMessageId(
        sourceType: SourceType,
        sourceMessageId: String,
    ): TransactionSource? {
        val expectedType = mapPart2SourceToPart1(sourceType)
        return transactionDao.getSourceByExternalId(expectedType, sourceMessageId)?.toPart2Model()
    }

    override suspend fun findByTransactionId(transactionId: String): List<TransactionSource> =
        transactionDao.getSourcesForTransaction(transactionId).map { it.toPart2Model() }

    override suspend fun findByBankReferenceId(bankReferenceId: String): List<TransactionSource> {
        val normalized = bankReferenceId.trim()
        if (normalized.isEmpty()) return emptyList()
        return transactionDao.getSourcesByBankReferenceId(normalized).map { it.toPart2Model() }
    }

    override suspend fun insert(source: TransactionSource) {
        transactionDao.insertSource(source.toPart1Entity())
    }
}

internal class Part2MerchantRuleRepositoryAdapter(
    private val merchantRuleDao: MerchantRuleDao,
) : MerchantRuleRepository {

    override suspend fun findAll(): List<MerchantRule> =
        merchantRuleDao.getAll().map { it.toPart2Model() }

    override suspend fun findMatching(normalizedMerchant: String): MerchantRule? {
        val needle = normalizedMerchant.trim().lowercase()
        if (needle.isEmpty()) return null
        return merchantRuleDao.getAll()
            .firstOrNull { rule -> needle.contains(rule.merchantPattern.trim().lowercase()) }
            ?.toPart2Model()
    }

    override suspend fun upsert(rule: MerchantRule) {
        merchantRuleDao.upsert(rule.toPart1Entity())
    }
}

internal class Part2CategoryRepositoryAdapter(
    private val categoryDao: CategoryDao,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : CategoryRepository {

    override suspend fun findAll(): List<Category> =
        categoryDao.getAll().map { it.toPart2Model() }

    override suspend fun findById(id: String): Category? =
        categoryDao.getById(id)?.toPart2Model()

    override suspend fun upsert(category: Category) {
        categoryDao.upsert(category.toPart1Entity(clockMs()))
    }
}

internal class Part2AuditEventRepositoryAdapter(
    private val auditEventDao: AuditEventDao,
) : AuditEventRepository {

    override suspend fun record(event: AuditEvent) {
        auditEventDao.insert(event.toPart1Entity())
    }

    override suspend fun findByEntity(entityType: String, entityId: String): List<AuditEvent> =
        auditEventDao.getAll()
            .filter { it.entityType == entityType && it.entityId == entityId }
            .map { it.toPart2Model() }

    override suspend fun findAll(): List<AuditEvent> =
        auditEventDao.getAll().map { it.toPart2Model() }
}

internal class Part2SourceSyncStateRepositoryAdapter(
    private val settingsRepository: SettingsRepository,
) : SourceSyncStateRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun get(sourceType: SourceType): SourceSyncState? {
        val raw = settingsRepository.getSetting(keyFor(sourceType)) ?: return null
        return runCatching { json.decodeFromString<SourceSyncState>(raw) }.getOrNull()
    }

    override suspend fun getAll(): List<SourceSyncState> =
        SourceType.entries.mapNotNull { get(it) }

    override suspend fun upsert(state: SourceSyncState) {
        settingsRepository.setSetting(
            key = keyFor(state.sourceType),
            value = json.encodeToString(state),
            recordAudit = false,
        )
    }

    private fun keyFor(sourceType: SourceType): String = "part2_sync_state_${sourceType.name}"
}
