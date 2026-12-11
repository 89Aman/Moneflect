package com.moneflect.app.ui.screens.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.ReconciliationStates
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceTypes
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.TransactionFilter
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.domain.model.Money
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModel(
    private val transactionRepository: TransactionRepository,
    private val accountRepository: AccountRepository,
    private val creditCardRepository: CreditCardRepository,
    private val categories: List<CategoryEntity> = DefaultCategories.seedList(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    private val filterFlow = MutableStateFlow(ActivityFilterState())
    private val editorDraftFlow = MutableStateFlow<TransactionEditorDraft?>(null)
    private val feedbackFlow = MutableStateFlow<String?>(null)

    private val categoryNameMap: Map<String, String> = categories.associate { it.id to it.name }

    private val filteredEntitiesFlow = filterFlow.flatMapLatest { state ->
        val (fromDate, toDate) = dateRangeBounds(state.dateRange)
        transactionRepository.observeFiltered(
            TransactionFilter(
                query = state.query.trim().takeIf { it.isNotEmpty() },
                accountId = state.accountId,
                categoryId = state.categoryId,
                transactionType = state.transactionType,
                fromDate = fromDate,
                toDate = toDate,
            ),
        )
    }

    private val metadataFlow = combine(
        accountRepository.observeActiveAccounts(),
        creditCardRepository.observeActiveCards(),
        transactionRepository.observeRecent(limit = 200),
    ) { accounts, cards, recent ->
        val merchants = recent
            .map { it.merchantOrDescription.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
        Triple(accounts, cards, merchants)
    }

    val uiState: StateFlow<ActivityUiState> = combine(
        filterFlow,
        filteredEntitiesFlow,
        metadataFlow,
        editorDraftFlow,
        feedbackFlow,
    ) { filters, entities, metadata, draft, feedback ->
        val (accounts, cards, merchants) = metadata
        val accountMap = accounts.associate { it.id to it.nickname }
        val cardMap = cards.associate { it.id to it.nickname }

        val refined = entities.filter { tx ->
            val merchantMatches = filters.merchant == null ||
                tx.merchantOrDescription.equals(filters.merchant, ignoreCase = true)
            val reviewMatches = !filters.onlyNeedsReview ||
                tx.categorizationState == CategorizationStates.NEEDS_REVIEW
            merchantMatches && reviewMatches
        }

        val rows = refined.map { tx ->
            ActivityTransactionRowUi(
                entity = tx,
                accountName = accountMap[tx.accountId] ?: "Account",
                counterpartyAccountName = tx.counterpartyAccountId?.let { accountMap[it] },
                creditCardName = tx.creditCardId?.let { cardMap[it] },
                categoryName = tx.categoryId?.let { categoryNameMap[it] } ?: "Uncategorized",
                typeLabel = formatTransactionTypeLabel(tx.transactionType),
                provenanceLabel = formatProvenanceLabel(tx.sourceType),
                reconciliationLabel = formatReconciliationLabel(tx.reconciliationState),
                needsReview = tx.categorizationState == CategorizationStates.NEEDS_REVIEW,
            )
        }

        ActivityUiState(
            isLoading = false,
            filters = filters,
            transactions = rows,
            accounts = accounts,
            creditCards = cards,
            categories = categories,
            availableMerchants = merchants,
            editorDraft = draft,
            feedbackMessage = feedback,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ActivityUiState(categories = categories),
    )

    fun updateSearchQuery(query: String) {
        filterFlow.value = filterFlow.value.copy(query = query)
    }

    fun selectDateRange(range: ActivityDateRange) {
        filterFlow.value = filterFlow.value.copy(dateRange = range)
    }

    fun selectAccountFilter(accountId: String?) {
        filterFlow.value = filterFlow.value.copy(accountId = accountId)
    }

    fun selectCategoryFilter(categoryId: String?) {
        filterFlow.value = filterFlow.value.copy(categoryId = categoryId)
    }

    fun selectMerchantFilter(merchant: String?) {
        filterFlow.value = filterFlow.value.copy(merchant = merchant)
    }

    fun selectTypeFilter(transactionType: String?) {
        filterFlow.value = filterFlow.value.copy(transactionType = transactionType)
    }

    fun toggleOnlyNeedsReview() {
        val current = filterFlow.value
        filterFlow.value = current.copy(onlyNeedsReview = !current.onlyNeedsReview)
    }

    fun clearFilters() {
        filterFlow.value = ActivityFilterState()
    }

    fun openCreateSheet() {
        val defaultAccountId = uiState.value.accounts.firstOrNull()?.id.orEmpty()
        editorDraftFlow.value = TransactionEditorDraft(
            editingId = null,
            amountInput = "",
            transactionType = TransactionTypes.EXPENSE,
            merchantOrDescription = "",
            accountId = defaultAccountId,
            categoryId = DefaultCategories.OTHER,
            transactionDateMillis = clockMs(),
            reconciliationState = ReconciliationStates.UNRECONCILED,
        )
    }

    fun openEditSheet(entity: TransactionEntity) {
        val majorAmount = Money.ofMinor(entity.amountMinor, entity.currency)
            .toMajorBigDecimal()
            .stripTrailingZeros()
            .toPlainString()
        editorDraftFlow.value = TransactionEditorDraft(
            editingId = entity.id,
            amountInput = majorAmount,
            transactionType = entity.transactionType,
            merchantOrDescription = entity.merchantOrDescription,
            accountId = entity.accountId,
            counterpartyAccountId = entity.counterpartyAccountId,
            creditCardId = entity.creditCardId,
            categoryId = entity.categoryId,
            transactionDateMillis = entity.transactionDate,
            reconciliationState = entity.reconciliationState,
            notes = entity.notes.orEmpty(),
            isRecurring = entity.isRecurring,
            auditReason = "",
            errorMessage = null,
        )
    }

    fun dismissEditor() {
        editorDraftFlow.value = null
    }

    fun updateDraft(transform: (TransactionEditorDraft) -> TransactionEditorDraft) {
        val current = editorDraftFlow.value ?: return
        editorDraftFlow.value = transform(current).copy(errorMessage = null)
    }

    fun selectDraftType(typeCode: String) {
        val option = ManualTransactionTypeOption.fromCode(typeCode)
        val cards = uiState.value.creditCards
        updateDraft { draft ->
            draft.copy(
                transactionType = option.code,
                categoryId = draft.categoryId ?: option.defaultCategoryId,
                creditCardId = if (option.usesCreditCard) {
                    draft.creditCardId ?: cards.firstOrNull()?.id
                } else {
                    null
                },
                counterpartyAccountId = if (option.requiresCounterparty) {
                    draft.counterpartyAccountId
                } else {
                    null
                },
            )
        }
    }

    fun saveDraft() {
        val draft = editorDraftFlow.value ?: return
        val merchant = draft.merchantOrDescription.trim()
        if (merchant.isEmpty()) {
            editorDraftFlow.value = draft.copy(errorMessage = "Enter a merchant or description.")
            return
        }
        val parsedAmountMinor = parseAmountToMinor(draft.amountInput)
        if (parsedAmountMinor == null || parsedAmountMinor <= 0L) {
            editorDraftFlow.value = draft.copy(errorMessage = "Enter a valid positive amount.")
            return
        }
        if (draft.accountId.isBlank()) {
            editorDraftFlow.value = draft.copy(errorMessage = "Select an account first.")
            return
        }

        val typeOption = ManualTransactionTypeOption.fromCode(draft.transactionType)
        if (typeOption.usesCreditCard && draft.creditCardId == null) {
            editorDraftFlow.value = draft.copy(errorMessage = "Select a credit card.")
            return
        }
        if (typeOption.requiresCounterparty &&
            (draft.counterpartyAccountId == null || draft.counterpartyAccountId == draft.accountId)
        ) {
            editorDraftFlow.value = draft.copy(errorMessage = "Select a different destination account.")
            return
        }
        val direction = directionForType(draft.transactionType, typeOption.defaultDirection)
        val currency = uiState.value.accounts
            .firstOrNull { it.id == draft.accountId }
            ?.currency
            ?: "INR"

        viewModelScope.launch {
            runCatching {
                val now = clockMs()
                val editingId = draft.editingId
                if (editingId == null) {
                    val entity = TransactionEntity(
                        id = UUID.randomUUID().toString(),
                        amountMinor = parsedAmountMinor,
                        currency = currency,
                        direction = direction,
                        transactionType = draft.transactionType,
                        merchantOrDescription = merchant,
                        categoryId = draft.categoryId,
                        accountId = draft.accountId,
                        counterpartyAccountId = draft.counterpartyAccountId,
                        creditCardId = draft.creditCardId,
                        transactionDate = draft.transactionDateMillis.takeIf { it > 0L } ?: now,
                        sourceType = TransactionSourceTypes.MANUAL,
                        categorizationState = CategorizationStates.USER_CONFIRMED,
                        reconciliationState = draft.reconciliationState,
                        notes = draft.notes.trim().takeIf { it.isNotEmpty() },
                        isRecurring = draft.isRecurring,
                        isDeleted = false,
                        createdAt = now,
                        updatedAt = now,
                    )
                    transactionRepository.createTransaction(entity)
                    editorDraftFlow.value = null
                    feedbackFlow.value = "Transaction added"
                } else {
                    val existing = transactionRepository.getById(editingId)
                    if (existing == null) {
                        editorDraftFlow.value = draft.copy(errorMessage = "Transaction no longer exists.")
                        return@runCatching
                    }
                    val updated = existing.copy(
                        amountMinor = parsedAmountMinor,
                        currency = currency,
                        direction = direction,
                        transactionType = draft.transactionType,
                        merchantOrDescription = merchant,
                        categoryId = draft.categoryId,
                        accountId = draft.accountId,
                        counterpartyAccountId = draft.counterpartyAccountId,
                        creditCardId = draft.creditCardId,
                        transactionDate = draft.transactionDateMillis.takeIf { it > 0L } ?: existing.transactionDate,
                        categorizationState = CategorizationStates.USER_CONFIRMED,
                        reconciliationState = draft.reconciliationState,
                        notes = draft.notes.trim().takeIf { it.isNotEmpty() },
                        isRecurring = draft.isRecurring,
                    )
                    transactionRepository.updateTransaction(
                        updated = updated,
                        reason = draft.auditReason.trim().takeIf { it.isNotEmpty() },
                    )
                    val targetCategoryId = draft.categoryId
                    if (targetCategoryId != null && targetCategoryId != existing.categoryId) {
                        transactionRepository.overrideCategory(
                            transactionId = updated.id,
                            newCategoryId = targetCategoryId,
                            rememberMerchantRule = true,
                            reason = "Auto-learned from Activity edit",
                        )
                    }
                    editorDraftFlow.value = null
                    feedbackFlow.value = "Transaction updated & rule learned"
                }
            }.onFailure { err ->
                feedbackFlow.value = err.message ?: "Could not save transaction."
            }
        }
    }

    fun confirmTransactionCategory(
        transactionId: String,
        categoryId: String,
        rememberMerchantRule: Boolean = true,
    ) {
        viewModelScope.launch {
            runCatching {
                transactionRepository.overrideCategory(
                    transactionId = transactionId,
                    newCategoryId = categoryId,
                    rememberMerchantRule = rememberMerchantRule,
                    reason = "Confirmed in Activity",
                )
                feedbackFlow.value = "Category confirmed"
            }.onFailure { err ->
                feedbackFlow.value = err.message ?: "Could not confirm category."
            }
        }
    }

    fun softDeleteTransaction(transactionId: String, reason: String? = null) {
        viewModelScope.launch {
            runCatching {
                transactionRepository.softDeleteTransaction(
                    transactionId = transactionId,
                    reason = reason?.trim()?.takeIf { it.isNotEmpty() },
                )
                if (editorDraftFlow.value?.editingId == transactionId) {
                    editorDraftFlow.value = null
                }
                feedbackFlow.value = "Transaction deleted"
            }.onFailure { err ->
                feedbackFlow.value = err.message ?: "Could not delete transaction."
            }
        }
    }

    fun clearFeedback() {
        feedbackFlow.value = null
    }

    private fun parseAmountToMinor(input: String): Long? {
        val cleaned = input.trim().replace(",", "")
        if (cleaned.isEmpty()) return null
        return try {
            val bd = BigDecimal(cleaned)
            if (bd <= BigDecimal.ZERO) return null
            Money.ofMajor(bd).minorUnits
        } catch (_: Exception) {
            null
        }
    }

    private fun directionForType(typeCode: String, fallback: String): String = when (typeCode) {
        TransactionTypes.INCOME,
        TransactionTypes.REFUND,
        TransactionTypes.FD_INTEREST,
        TransactionTypes.FD_MATURITY_PRINCIPAL,
        -> TransactionDirections.CREDIT
        TransactionTypes.EXPENSE,
        TransactionTypes.INTERNAL_TRANSFER,
        TransactionTypes.CREDIT_CARD_PURCHASE,
        TransactionTypes.CREDIT_CARD_PAYMENT,
        TransactionTypes.FD_DEPOSIT,
        TransactionTypes.CASH_WITHDRAWAL,
        TransactionTypes.BANK_FEE,
        -> TransactionDirections.DEBIT
        else -> fallback
    }

    private fun dateRangeBounds(range: ActivityDateRange): Pair<Long?, Long?> {
        if (range == ActivityDateRange.ALL_TIME) return null to null
        val today = Instant.ofEpochMilli(clockMs()).atZone(zoneId).toLocalDate()
        return when (range) {
            ActivityDateRange.ALL_TIME -> null to null
            ActivityDateRange.THIS_MONTH -> {
                val start = today.withDayOfMonth(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = today.atTime(23, 59, 59, 999_000_000).atZone(zoneId).toInstant().toEpochMilli()
                start to end
            }
            ActivityDateRange.LAST_MONTH -> {
                val last = today.minusMonths(1)
                val start = last.withDayOfMonth(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = last.withDayOfMonth(last.lengthOfMonth())
                    .atTime(23, 59, 59, 999_000_000)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                start to end
            }
            ActivityDateRange.LAST_90_DAYS -> {
                val start = today.minusDays(89).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = today.atTime(23, 59, 59, 999_000_000).atZone(zoneId).toInstant().toEpochMilli()
                start to end
            }
        }
    }

    private fun formatTransactionTypeLabel(type: String): String = when (type) {
        TransactionTypes.EXPENSE -> "Expense"
        TransactionTypes.INCOME -> "Income"
        TransactionTypes.INTERNAL_TRANSFER -> "Transfer"
        TransactionTypes.CREDIT_CARD_PURCHASE -> "Card purchase"
        TransactionTypes.CREDIT_CARD_PAYMENT -> "Card payment"
        TransactionTypes.REFUND -> "Refund"
        TransactionTypes.FD_DEPOSIT -> "FD deposit"
        TransactionTypes.FD_MATURITY_PRINCIPAL -> "FD maturity"
        TransactionTypes.FD_INTEREST -> "FD interest"
        TransactionTypes.CASH_WITHDRAWAL -> "Cash withdrawal"
        TransactionTypes.BANK_FEE -> "Bank fee"
        else -> "Other"
    }

    private fun formatProvenanceLabel(sourceType: String): String = when (sourceType) {
        TransactionSourceTypes.MANUAL -> "Manual"
        TransactionSourceTypes.GMAIL -> "Gmail"
        TransactionSourceTypes.NOTIFICATION -> "Notification"
        TransactionSourceTypes.IMPORTED_FILE -> "Imported"
        else -> "Manual"
    }

    private fun formatReconciliationLabel(state: String): String = when (state) {
        ReconciliationStates.RECONCILED -> "Matched"
        ReconciliationStates.UNRECONCILED -> "Unmatched"
        ReconciliationStates.DUPLICATE_SUSPECTED -> "Possible duplicate"
        ReconciliationStates.MISMATCH -> "Needs check"
        else -> "Unmatched"
    }
}
