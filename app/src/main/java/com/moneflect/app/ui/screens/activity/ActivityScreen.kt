package com.moneflect.app.ui.screens.activity

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.ReconciliationStates
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.ui.components.BadgeTone
import com.moneflect.app.ui.components.EmptyStateCard
import com.moneflect.app.ui.components.FilterChipOption
import com.moneflect.app.ui.components.FilterChipRow
import com.moneflect.app.ui.components.MoneyText
import com.moneflect.app.ui.components.MoneyTone
import com.moneflect.app.ui.components.PrimaryActionSheet
import com.moneflect.app.ui.components.StatusBadge
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ledgerDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.getDefault())

@Composable
fun ActivityScreen(
    viewModel: ActivityViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ActivityScreenContent(
        uiState = uiState,
        onSearchQueryChange = viewModel::updateSearchQuery,
        onSelectDateRange = viewModel::selectDateRange,
        onSelectAccountFilter = viewModel::selectAccountFilter,
        onSelectCategoryFilter = viewModel::selectCategoryFilter,
        onSelectMerchantFilter = viewModel::selectMerchantFilter,
        onSelectTypeFilter = viewModel::selectTypeFilter,
        onToggleNeedsReview = viewModel::toggleOnlyNeedsReview,
        onClearFilters = viewModel::clearFilters,
        onOpenCreate = viewModel::openCreateSheet,
        onOpenEdit = viewModel::openEditSheet,
        onDismissEditor = viewModel::dismissEditor,
        onUpdateDraft = viewModel::updateDraft,
        onSelectDraftType = viewModel::selectDraftType,
        onSaveDraft = viewModel::saveDraft,
        onConfirmCategory = { tx ->
            viewModel.confirmTransactionCategory(
                transactionId = tx.id,
                categoryId = tx.categoryId ?: DefaultCategories.OTHER,
            )
        },
        onSoftDelete = viewModel::softDeleteTransaction,
        onClearFeedback = viewModel::clearFeedback,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreenContent(
    uiState: ActivityUiState,
    onSearchQueryChange: (String) -> Unit,
    onSelectDateRange: (ActivityDateRange) -> Unit,
    onSelectAccountFilter: (String?) -> Unit,
    onSelectCategoryFilter: (String?) -> Unit,
    onSelectMerchantFilter: (String?) -> Unit,
    onSelectTypeFilter: (String?) -> Unit,
    onToggleNeedsReview: () -> Unit,
    onClearFilters: () -> Unit,
    onOpenCreate: () -> Unit,
    onOpenEdit: (TransactionEntity) -> Unit,
    onDismissEditor: () -> Unit,
    onUpdateDraft: ((TransactionEditorDraft) -> TransactionEditorDraft) -> Unit,
    onSelectDraftType: (String) -> Unit,
    onSaveDraft: () -> Unit,
    onConfirmCategory: (TransactionEntity) -> Unit,
    onSoftDelete: (String, String?) -> Unit,
    onClearFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showFilterSheet by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            onClearFeedback()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenCreate,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "Add transaction",
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            // Search + Filter bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = uiState.filters.query,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = "Search merchant or description",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailingIcon = {
                        if (uiState.filters.query.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )

                Surface(
                    onClick = { showFilterSheet = true },
                    shape = RoundedCornerShape(14.dp),
                    color = if (uiState.filters.activeFilterCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (uiState.filters.activeFilterCount > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MoneflectThemeTokens.extendedColors.divider
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FilterList,
                            contentDescription = "Filters",
                            tint = if (uiState.filters.activeFilterCount > 0) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(20.dp),
                        )
                        if (uiState.filters.activeFilterCount > 0) {
                            Text(
                                text = uiState.filters.activeFilterCount.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            // Quick date range + review chips
            val dateRangeOptions = remember {
                ActivityDateRange.entries.map { FilterChipOption(value = it, label = it.label) }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChipRow(
                    options = dateRangeOptions,
                    selectedValue = uiState.filters.dateRange,
                    onSelect = onSelectDateRange,
                    modifier = Modifier.weight(1f),
                )
                if (uiState.filters.activeFilterCount > 0 || uiState.filters.query.isNotBlank()) {
                    TextButton(onClick = onClearFilters) {
                        Text(text = "Reset", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Ledger list
            if (uiState.transactions.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                ) {
                    EmptyStateCard(
                        title = if (uiState.filters.activeFilterCount > 0 || uiState.filters.query.isNotBlank()) {
                            "No matching transactions"
                        } else {
                            "No transactions yet"
                        },
                        message = if (uiState.filters.activeFilterCount > 0 || uiState.filters.query.isNotBlank()) {
                            "Try clearing one of your active filters or search terms."
                        } else {
                            "Tap + to add an expense, income, transfer, card payment, or FD entry."
                        },
                        icon = Icons.Outlined.ReceiptLong,
                        actionLabel = if (uiState.filters.activeFilterCount > 0 || uiState.filters.query.isNotBlank()) {
                            "Clear filters"
                        } else {
                            "Add transaction"
                        },
                        onAction = if (uiState.filters.activeFilterCount > 0 || uiState.filters.query.isNotBlank()) {
                            onClearFilters
                        } else {
                            onOpenCreate
                        },
                    )
                }
            } else {
                val reducedMotion = MoneflectThemeTokens.isReducedMotion
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 10.dp,
                        bottom = 88.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        items = uiState.transactions,
                        key = { it.entity.id },
                    ) { row ->
                        TransactionLedgerCard(
                            row = row,
                            onClick = { onOpenEdit(row.entity) },
                            onConfirmCategory = { onConfirmCategory(row.entity) },
                            modifier = if (reducedMotion) Modifier else Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        ActivityFilterSheet(
            filters = uiState.filters,
            accounts = uiState.accounts,
            categories = uiState.categories,
            merchants = uiState.availableMerchants,
            onSelectAccount = onSelectAccountFilter,
            onSelectCategory = onSelectCategoryFilter,
            onSelectMerchant = onSelectMerchantFilter,
            onSelectType = onSelectTypeFilter,
            onToggleNeedsReview = onToggleNeedsReview,
            onClearFilters = onClearFilters,
            onDismiss = { showFilterSheet = false },
        )
    }

    val draft = uiState.editorDraft
    if (draft != null) {
        TransactionEditorSheet(
            draft = draft,
            accounts = uiState.accounts,
            creditCards = uiState.creditCards,
            categories = uiState.categories,
            onDismiss = onDismissEditor,
            onUpdateDraft = onUpdateDraft,
            onSelectType = onSelectDraftType,
            onSave = onSaveDraft,
            onSoftDelete = onSoftDelete,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransactionLedgerCard(
    row: ActivityTransactionRowUi,
    onClick: () -> Unit,
    onConfirmCategory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = MoneflectThemeTokens.extendedColors
    val tx = row.entity
    val dateText = remember(tx.transactionDate) { formatLedgerDate(tx.transactionDate) }

    val isCredit = tx.direction == TransactionDirections.CREDIT
    val signedAmount = if (isCredit) tx.amountMinor else -tx.amountMinor
    val amountTone = when (tx.transactionType) {
        TransactionTypes.INCOME,
        TransactionTypes.FD_INTEREST,
        TransactionTypes.REFUND,
        -> MoneyTone.INCOME
        TransactionTypes.INTERNAL_TRANSFER,
        TransactionTypes.CREDIT_CARD_PAYMENT,
        TransactionTypes.FD_DEPOSIT,
        TransactionTypes.FD_MATURITY_PRINCIPAL,
        TransactionTypes.CASH_WITHDRAWAL,
        -> MoneyTone.MUTED
        else -> MoneyTone.EXPENSE
    }

    val reconciliationTone = when (tx.reconciliationState) {
        ReconciliationStates.RECONCILED -> BadgeTone.POSITIVE
        ReconciliationStates.DUPLICATE_SUSPECTED -> BadgeTone.WARNING
        ReconciliationStates.MISMATCH -> BadgeTone.DANGER
        else -> BadgeTone.NEUTRAL
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.divider),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = tx.merchantOrDescription,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(row.accountName)
                            if (row.counterpartyAccountName != null) {
                                append(" -> ")
                                append(row.counterpartyAccountName)
                            } else if (row.creditCardName != null) {
                                append(" · ")
                                append(row.creditCardName)
                            }
                            append(" · ")
                            append(row.categoryName)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    modifier = Modifier.padding(start = 10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    MoneyText(
                        amountMinor = signedAmount,
                        currency = tx.currency,
                        showSign = true,
                        tone = amountTone,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = dateText,
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.mutedText,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusBadge(label = row.typeLabel, tone = BadgeTone.INFO)
                StatusBadge(label = row.provenanceLabel, tone = BadgeTone.NEUTRAL)
                StatusBadge(label = row.reconciliationLabel, tone = reconciliationTone)
                if (row.needsReview) {
                    StatusBadge(label = "Needs review", tone = BadgeTone.WARNING)
                    Surface(
                        onClick = onConfirmCategory,
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = "Confirm",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActivityFilterSheet(
    filters: ActivityFilterState,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    merchants: List<String>,
    onSelectAccount: (String?) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onSelectMerchant: (String?) -> Unit,
    onSelectType: (String?) -> Unit,
    onToggleNeedsReview: () -> Unit,
    onClearFilters: () -> Unit,
    onDismiss: () -> Unit,
) {
    PrimaryActionSheet(
        title = "Filter Activity",
        subtitle = "Filter by account, category, merchant, or type",
        onDismiss = onDismiss,
        primaryActionLabel = "Apply",
        onPrimaryAction = onDismiss,
        secondaryActionLabel = "Reset all",
        onSecondaryAction = onClearFilters,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Awaiting review only",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Show entries that need category confirmation",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
            }
            Switch(
                checked = filters.onlyNeedsReview,
                onCheckedChange = { onToggleNeedsReview() },
            )
        }

        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)

    val accountOptions = remember(accounts) {
        listOf(FilterChipOption<String?>(null, "All Accounts")) +
            accounts.map { FilterChipOption<String?>(it.id, it.nickname) }
    }
    val typeOptions = remember {
        listOf(FilterChipOption<String?>(null, "All Types")) +
            ManualTransactionTypeOption.entries.map {
                FilterChipOption<String?>(it.code, it.label)
            }
    }
    val categoryOptions = remember(categories) {
        listOf(FilterChipOption<String?>(null, "All Categories")) +
            categories.map { FilterChipOption<String?>(it.id, it.name) }
    }
    val merchantOptions = remember(merchants) {
        listOf(FilterChipOption<String?>(null, "All Merchants")) +
            merchants.take(25).map { FilterChipOption<String?>(it, it) }
    }

    FilterSectionLabel("Account")
        FilterChipRow(
            options = accountOptions,
            selectedValue = filters.accountId,
            onSelect = onSelectAccount,
        )

        FilterSectionLabel("Transaction Type")
        FilterChipRow(
            options = typeOptions,
            selectedValue = filters.transactionType,
            onSelect = onSelectType,
        )

        FilterSectionLabel("Category")
        FilterChipRow(
            options = categoryOptions,
            selectedValue = filters.categoryId,
            onSelect = onSelectCategory,
        )

        if (merchants.isNotEmpty()) {
            FilterSectionLabel("Merchant")
            FilterChipRow(
                options = merchantOptions,
                selectedValue = filters.merchant,
                onSelect = onSelectMerchant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransactionEditorSheet(
    draft: TransactionEditorDraft,
    accounts: List<AccountEntity>,
    creditCards: List<CreditCardEntity>,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onUpdateDraft: ((TransactionEditorDraft) -> TransactionEditorDraft) -> Unit,
    onSelectType: (String) -> Unit,
    onSave: () -> Unit,
    onSoftDelete: (String, String?) -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    val typeOption = ManualTransactionTypeOption.fromCode(draft.transactionType)
    var confirmDelete by remember(draft.editingId) { mutableStateOf(false) }

    PrimaryActionSheet(
        title = if (draft.isEditMode) "Edit Transaction" else "New Transaction",
        subtitle = "All edits are saved to your history",
        onDismiss = onDismiss,
        primaryActionLabel = if (draft.isEditMode) "Save Changes" else "Add Transaction",
        onPrimaryAction = onSave,
        primaryActionEnabled = accounts.isNotEmpty(),
        secondaryActionLabel = "Cancel",
        onSecondaryAction = onDismiss,
    ) {
        val reducedMotion = MoneflectThemeTokens.isReducedMotion
        AnimatedVisibility(visible = draft.errorMessage != null) {
            if (draft.errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        text = draft.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }

        if (accounts.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = extended.warning.copy(alpha = 0.12f),
            ) {
                Text(
                    text = "Create at least one bank or cash account in Accounts before logging transactions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.warning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }

        FilterSectionLabel("Transaction Type")
        FilterChipRow(
            options = ManualTransactionTypeOption.entries.map {
                FilterChipOption(value = it.code, label = it.label)
            },
            selectedValue = draft.transactionType,
            onSelect = onSelectType,
        )

        OutlinedTextField(
            value = draft.amountInput,
            onValueChange = { input ->
                val filtered = input.filter { it.isDigit() || it == '.' }
                onUpdateDraft { it.copy(amountInput = filtered) }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Amount") },
            placeholder = { Text("0.00") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        OutlinedTextField(
            value = draft.merchantOrDescription,
            onValueChange = { value ->
                onUpdateDraft { it.copy(merchantOrDescription = value) }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Merchant or description") },
            placeholder = { Text("e.g., Swiggy, Salary, HDFC Bill") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        if (accounts.isNotEmpty()) {
            FilterSectionLabel("Account")
            FilterChipRow(
                options = accounts.map { FilterChipOption(value = it.id, label = it.nickname) },
                selectedValue = draft.accountId,
                onSelect = { acctId ->
                    onUpdateDraft {
                        it.copy(
                            accountId = acctId,
                            counterpartyAccountId = if (it.counterpartyAccountId == acctId) {
                                null
                            } else {
                                it.counterpartyAccountId
                            },
                        )
                    }
                },
            )
        }

        if (typeOption.requiresCounterparty && accounts.size > 1) {
            FilterSectionLabel("Destination Account")
            val candidates = accounts.filter { it.id != draft.accountId }
            FilterChipRow(
                options = listOf(FilterChipOption<String?>(null, "None")) +
                    candidates.map { FilterChipOption<String?>(it.id, it.nickname) },
                selectedValue = draft.counterpartyAccountId,
                onSelect = { id -> onUpdateDraft { it.copy(counterpartyAccountId = id) } },
            )
        }

        if (typeOption.usesCreditCard && creditCards.isNotEmpty()) {
            FilterSectionLabel("Credit Card")
            FilterChipRow(
                options = creditCards.map { FilterChipOption<String?>(it.id, it.nickname) },
                selectedValue = draft.creditCardId,
                onSelect = { cardId -> onUpdateDraft { it.copy(creditCardId = cardId) } },
            )
        }

        FilterSectionLabel("Category")
        FilterChipRow(
            options = categories.map { FilterChipOption<String?>(it.id, it.name) },
            selectedValue = draft.categoryId,
            onSelect = { catId -> onUpdateDraft { it.copy(categoryId = catId) } },
        )

        // Date quick presets
        FilterSectionLabel("Date · ${formatLedgerDate(draft.transactionDateMillis)}")
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                "Today" to 0L,
                "Yesterday" to 1L,
                "3d ago" to 3L,
                "7d ago" to 7L,
            ).forEach { (label, daysAgo) ->
                val targetMillis = today.minusDays(daysAgo)
                    .atTime(12, 0)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()
                val selectedDay = Instant.ofEpochMilli(draft.transactionDateMillis)
                    .atZone(zone)
                    .toLocalDate() == today.minusDays(daysAgo)
                FilterChip(
                    selected = selectedDay,
                    onClick = { onUpdateDraft { it.copy(transactionDateMillis = targetMillis) } },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }

        FilterSectionLabel("Match Status")
        FilterChipRow(
            options = listOf(
                FilterChipOption(ReconciliationStates.UNRECONCILED, "Unmatched"),
                FilterChipOption(ReconciliationStates.RECONCILED, "Matched"),
                FilterChipOption(ReconciliationStates.MISMATCH, "Needs check"),
            ),
            selectedValue = draft.reconciliationState,
            onSelect = { state -> onUpdateDraft { it.copy(reconciliationState = state) } },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Mark as recurring",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Switch(
                checked = draft.isRecurring,
                onCheckedChange = { checked -> onUpdateDraft { it.copy(isRecurring = checked) } },
            )
        }

        OutlinedTextField(
            value = draft.notes,
            onValueChange = { value -> onUpdateDraft { it.copy(notes = value) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Notes (optional)") },
            maxLines = 3,
            shape = RoundedCornerShape(12.dp),
        )

        if (draft.isEditMode) {
            OutlinedTextField(
                value = draft.auditReason,
                onValueChange = { value -> onUpdateDraft { it.copy(auditReason = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Reason for change (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )

            HorizontalDivider(color = extended.divider)

            Column(
                modifier = if (reducedMotion) Modifier else Modifier.animateContentSize(),
            ) {
                if (!confirmDelete) {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(text = "Remove transaction", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Remove this transaction? It will be hidden from your activity list.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { confirmDelete = false },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Keep")
                                }
                                OutlinedButton(
                                    onClick = {
                                        draft.editingId?.let { id ->
                                            onSoftDelete(id, draft.auditReason)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                ) {
                                    Text("Remove")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MoneflectThemeTokens.extendedColors.mutedText,
    )
}

private fun formatLedgerDate(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    return Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(ledgerDateFormatter)
}
