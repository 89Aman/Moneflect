package com.moneflect.app.ui.screens.activity

import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.ReconciliationStates
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes

enum class ActivityDateRange(val label: String) {
    ALL_TIME("All Time"),
    THIS_MONTH("This Month"),
    LAST_MONTH("Last Month"),
    LAST_90_DAYS("90 Days"),
}

enum class ManualTransactionTypeOption(
    val code: String,
    val label: String,
    val defaultDirection: String,
    val defaultCategoryId: String,
    val requiresCounterparty: Boolean = false,
    val usesCreditCard: Boolean = false,
) {
    EXPENSE(
        code = TransactionTypes.EXPENSE,
        label = "Expense",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.OTHER,
    ),
    INCOME(
        code = TransactionTypes.INCOME,
        label = "Income",
        defaultDirection = TransactionDirections.CREDIT,
        defaultCategoryId = DefaultCategories.SALARY,
    ),
    INTERNAL_TRANSFER(
        code = TransactionTypes.INTERNAL_TRANSFER,
        label = "Internal Transfer",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.TRANSFERS,
        requiresCounterparty = true,
    ),
    CREDIT_CARD_PURCHASE(
        code = TransactionTypes.CREDIT_CARD_PURCHASE,
        label = "Card purchase",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.SHOPPING,
        usesCreditCard = true,
    ),
    CREDIT_CARD_PAYMENT(
        code = TransactionTypes.CREDIT_CARD_PAYMENT,
        label = "Card payment",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.TRANSFERS,
        usesCreditCard = true,
    ),
    REFUND(
        code = TransactionTypes.REFUND,
        label = "Refund",
        defaultDirection = TransactionDirections.CREDIT,
        defaultCategoryId = DefaultCategories.OTHER,
    ),
    FD_DEPOSIT(
        code = TransactionTypes.FD_DEPOSIT,
        label = "FD Deposit",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.TRANSFERS,
    ),
    CASH_WITHDRAWAL(
        code = TransactionTypes.CASH_WITHDRAWAL,
        label = "Cash Withdrawal",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.CASH,
        requiresCounterparty = true,
    ),
    BANK_FEE(
        code = TransactionTypes.BANK_FEE,
        label = "Bank Fee",
        defaultDirection = TransactionDirections.DEBIT,
        defaultCategoryId = DefaultCategories.FEES,
    );

    companion object {
        fun fromCode(code: String): ManualTransactionTypeOption =
            entries.firstOrNull { it.code == code } ?: EXPENSE
    }
}

data class ActivityFilterState(
    val query: String = "",
    val dateRange: ActivityDateRange = ActivityDateRange.ALL_TIME,
    val accountId: String? = null,
    val categoryId: String? = null,
    val merchant: String? = null,
    val transactionType: String? = null,
    val onlyNeedsReview: Boolean = false,
) {
    val activeFilterCount: Int
        get() = listOfNotNull(
            dateRange.takeIf { it != ActivityDateRange.ALL_TIME },
            accountId,
            categoryId,
            merchant,
            transactionType,
            true.takeIf { onlyNeedsReview },
        ).size
}

data class ActivityTransactionRowUi(
    val entity: TransactionEntity,
    val accountName: String,
    val counterpartyAccountName: String?,
    val creditCardName: String?,
    val categoryName: String,
    val typeLabel: String,
    val provenanceLabel: String,
    val reconciliationLabel: String,
    val needsReview: Boolean,
)

data class TransactionEditorDraft(
    val editingId: String? = null,
    val amountInput: String = "",
    val transactionType: String = TransactionTypes.EXPENSE,
    val merchantOrDescription: String = "",
    val accountId: String = "",
    val counterpartyAccountId: String? = null,
    val creditCardId: String? = null,
    val categoryId: String? = DefaultCategories.OTHER,
    val transactionDateMillis: Long = 0L,
    val reconciliationState: String = ReconciliationStates.UNRECONCILED,
    val notes: String = "",
    val isRecurring: Boolean = false,
    val auditReason: String = "",
    val errorMessage: String? = null,
) {
    val isEditMode: Boolean get() = editingId != null
}

data class ActivityUiState(
    val isLoading: Boolean = true,
    val filters: ActivityFilterState = ActivityFilterState(),
    val transactions: List<ActivityTransactionRowUi> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val creditCards: List<CreditCardEntity> = emptyList(),
    val categories: List<CategoryEntity> = DefaultCategories.seedList(),
    val availableMerchants: List<String> = emptyList(),
    val editorDraft: TransactionEditorDraft? = null,
    val feedbackMessage: String? = null,
)
