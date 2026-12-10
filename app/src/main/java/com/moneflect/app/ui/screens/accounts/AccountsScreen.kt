package com.moneflect.app.ui.screens.accounts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.moneflect.app.domain.model.CompoundingFrequency
import com.moneflect.app.domain.model.FdPayoutType
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AccountsScreen(
    viewModel: AccountsViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Dialog states
    var editingAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var confirmingBalanceAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var accountPendingArchive by remember { mutableStateOf<AccountEntity?>(null) }

    var editingCard by remember { mutableStateOf<CreditCardEntity?>(null) }
    var showCardDialog by remember { mutableStateOf(false) }
    var statementTargetCard by remember { mutableStateOf<CreditCardEntity?>(null) }
    var repaymentTarget by remember { mutableStateOf<Pair<CreditCardEntity, CardStatementEntity?>?>(null) }

    var editingFd by remember { mutableStateOf<FixedDepositEntity?>(null) }
    var showFdDialog by remember { mutableStateOf(false) }
    var maturingFd by remember { mutableStateOf<FixedDepositUiModel?>(null) }

    var showCibilDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        SectionSelectorRow(
            selected = uiState.selectedSection,
            onSelect = viewModel::selectSection,
        )

        val bannerText = uiState.errorMessage ?: uiState.statusMessage
        val reducedMotion = MoneflectThemeTokens.isReducedMotion
        AnimatedVisibility(
            visible = bannerText != null,
            enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn(tween(180)) + expandVertically(tween(180)),
            exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut(tween(150)) + shrinkVertically(tween(150)),
        ) {
            if (bannerText != null) {
                FeedbackBanner(
                    message = bannerText,
                    isError = uiState.errorMessage != null,
                    onDismiss = viewModel::clearMessages,
                )
            }
        }

        when (uiState.selectedSection) {
            AccountsSection.BANK_CASH -> BankCashAccountsSection(
                accounts = uiState.accounts,
                totalAssetMinor = uiState.totalAssetAccountsMinor,
                selectedAccountId = uiState.selectedAccountId,
                selectedAccountTransactions = uiState.selectedAccountTransactions,
                onSelectAccount = viewModel::selectAccount,
                onAddAccount = {
                    editingAccount = null
                    showAccountDialog = true
                },
                onEditAccount = {
                    editingAccount = it
                    showAccountDialog = true
                },
                onConfirmBalance = { confirmingBalanceAccount = it },
                onDeleteAccount = { accountPendingArchive = it },
            )

            AccountsSection.CREDIT_CARDS -> CreditCardsSection(
                cards = uiState.creditCards,
                totalOutstandingMinor = uiState.totalCardOutstandingMinor,
                totalLimitMinor = uiState.totalCardLimitMinor,
                selectedCardId = uiState.selectedCardId,
                statements = uiState.selectedCardStatements,
                payments = uiState.selectedCardPayments,
                onSelectCard = viewModel::selectCreditCard,
                onAddCard = {
                    editingCard = null
                    showCardDialog = true
                },
                onEditCard = {
                    editingCard = it
                    showCardDialog = true
                },
                onAddStatement = { statementTargetCard = it },
                onRecordRepayment = { card, stmt -> repaymentTarget = card to stmt },
            )

            AccountsSection.FIXED_DEPOSITS -> FixedDepositsSection(
                deposits = uiState.fixedDeposits,
                totalActivePrincipalMinor = uiState.totalActiveFdPrincipalMinor,
                onAddFd = {
                    editingFd = null
                    showFdDialog = true
                },
                onEditFd = {
                    editingFd = it
                    showFdDialog = true
                },
                onMarkMatured = { maturingFd = it },
            )

            AccountsSection.CIBIL -> CibilTrackingSection(
                snapshots = uiState.cibilSnapshots,
                latest = uiState.latestCibilSnapshot,
                onLogScore = { showCibilDialog = true },
                onDeleteSnapshot = viewModel::deleteCibilSnapshot,
            )
        }
    }

    // --- Dialogs ---

    if (showAccountDialog) {
        AccountEditorDialog(
            existing = editingAccount,
            onDismiss = { showAccountDialog = false },
            onSave = { nickname, bank, type, maskedId, openingMinor, confirmedMinor ->
                viewModel.saveAccount(
                    existingId = editingAccount?.id,
                    nickname = nickname,
                    bankOrProvider = bank,
                    accountType = type,
                    maskedIdentifier = maskedId,
                    openingBalanceMinor = openingMinor,
                    confirmedBalanceMinor = confirmedMinor,
                )
                showAccountDialog = false
            },
        )
    }

    confirmingBalanceAccount?.let { account ->
        ConfirmBalanceDialog(
            account = account,
            onDismiss = { confirmingBalanceAccount = null },
            onConfirm = { amountMinor, confidence ->
                viewModel.confirmAccountBalance(
                    accountId = account.id,
                    confirmedBalanceMinor = amountMinor,
                    confidence = confidence,
                )
                confirmingBalanceAccount = null
            },
        )
    }

    accountPendingArchive?.let { account ->
        AlertDialog(
            onDismissRequest = { accountPendingArchive = null },
            title = { Text("Archive Account") },
            text = {
                Text("Archive \"${account.nickname}\"? Its historical transactions will be preserved.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteAccount(account.id)
                        accountPendingArchive = null
                    },
                ) { Text("Archive") }
            },
            dismissButton = {
                TextButton(onClick = { accountPendingArchive = null }) { Text("Cancel") }
            },
        )
    }

    if (showCardDialog) {
        CreditCardEditorDialog(
            existing = editingCard,
            onDismiss = { showCardDialog = false },
            onSave = { issuer, nickname, maskedId, limitMinor, outstandingMinor ->
                viewModel.saveCreditCard(
                    existingId = editingCard?.id,
                    issuer = issuer,
                    nickname = nickname,
                    maskedIdentifier = maskedId,
                    creditLimitMinor = limitMinor,
                    currentOutstandingMinor = outstandingMinor,
                )
                showCardDialog = false
            },
        )
    }

    statementTargetCard?.let { card ->
        AddStatementDialog(
            card = card,
            onDismiss = { statementTargetCard = null },
            onSave = { balanceMinor, minDueMinor, dueInDays ->
                val now = System.currentTimeMillis()
                viewModel.addCardStatement(
                    cardId = card.id,
                    statementBalanceMinor = balanceMinor,
                    minimumDueMinor = minDueMinor,
                    statementDateMs = now,
                    dueDateMs = now + dueInDays * 86_400_000L,
                )
                statementTargetCard = null
            },
        )
    }

    repaymentTarget?.let { (card, statement) ->
        RecordRepaymentDialog(
            card = card,
            statement = statement,
            bankAccounts = uiState.accounts.filter { it.accountType != AccountTypes.MANUAL_DEBT },
            onDismiss = { repaymentTarget = null },
            onSave = { amountMinor, sourceAccountId, reference ->
                viewModel.recordCardRepayment(
                    cardId = card.id,
                    statementId = statement?.id,
                    sourceAccountId = sourceAccountId,
                    amountMinor = amountMinor,
                    confirmationReference = reference,
                )
                repaymentTarget = null
            },
        )
    }

    if (showFdDialog) {
        FixedDepositEditorDialog(
            existing = editingFd,
            bankAccounts = uiState.accounts.filter { it.accountType != AccountTypes.MANUAL_DEBT },
            onDismiss = { showFdDialog = false },
            onSave = { bank, nickname, principalMinor, rateBps, tenureDays, compounding, payout, status, receivingAccountId ->
                viewModel.saveFixedDeposit(
                    existingId = editingFd?.id,
                    bankOrProvider = bank,
                    nickname = nickname,
                    principalMinor = principalMinor,
                    annualInterestRateBps = rateBps,
                    tenureDays = tenureDays,
                    startDateMs = editingFd?.startDate ?: System.currentTimeMillis(),
                    compoundingFrequency = compounding,
                    payoutType = payout,
                    renewalStatus = status,
                    receivingAccountId = receivingAccountId,
                )
                showFdDialog = false
            },
        )
    }

    maturingFd?.let { fdUi ->
        MarkFdMaturedDialog(
            fdUi = fdUi,
            bankAccounts = uiState.accounts.filter { it.accountType != AccountTypes.MANUAL_DEBT },
            onDismiss = { maturingFd = null },
            onConfirm = { actualInterestMinor, receivingAccountId ->
                viewModel.markFixedDepositMatured(
                    fdId = fdUi.entity.id,
                    actualInterestMinor = actualInterestMinor,
                    receivingAccountId = receivingAccountId,
                )
                maturingFd = null
            },
        )
    }

    if (showCibilDialog) {
        CibilEntryDialog(
            onDismiss = { showCibilDialog = false },
            onSave = { score, source, paymentHistory, utilPct, ageMonths, enquiries, openAccts, closedAccts, notes ->
                viewModel.recordCibilSnapshot(
                    score = score,
                    source = source,
                    paymentHistoryStatus = paymentHistory,
                    creditUtilizationPercent = utilPct,
                    creditAgeMonths = ageMonths,
                    recentEnquiriesCount = enquiries,
                    openAccountsCount = openAccts,
                    closedAccountsCount = closedAccts,
                    notes = notes,
                )
                showCibilDialog = false
            },
        )
    }
}

// =============================================================================
// Top Segmented Selector & Feedback Banner
// =============================================================================

@Composable
private fun SectionSelectorRow(
    selected: AccountsSection,
    onSelect: (AccountsSection) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AccountsSection.entries.forEach { section ->
            val isSelected = section == selected
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(section) },
                label = {
                    Text(
                        text = section.label,
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
            )
        }
    }
}

@Composable
private fun FeedbackBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit,
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text("Dismiss", color = contentColor)
            }
        }
    }
}

// =============================================================================
// 1. Bank & Cash Accounts Section
// =============================================================================

@Composable
private fun BankCashAccountsSection(
    accounts: List<AccountEntity>,
    totalAssetMinor: Long,
    selectedAccountId: String?,
    selectedAccountTransactions: List<TransactionEntity>,
    onSelectAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onEditAccount: (AccountEntity) -> Unit,
    onConfirmBalance: (AccountEntity) -> Unit,
    onDeleteAccount: (AccountEntity) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "bank_summary") {
            SummaryHeaderCard(
                title = "Bank & Cash Balance",
                amountText = formatMinorCurrency(totalAssetMinor),
                subtitle = "${accounts.size} active account${if (accounts.size == 1) "" else "s"}",
                actionLabel = "Add Account",
                onAction = onAddAccount,
            )
        }

        if (accounts.isEmpty()) {
            item(key = "bank_empty") {
                EmptyModuleCard(
                    title = "No accounts added yet",
                    description = "Add your bank accounts, wallets, or cash to track your total balance.",
                    actionLabel = "Add First Account",
                    onAction = onAddAccount,
                )
            }
        } else {
            items(accounts, key = { it.id }) { account ->
                val isExpanded = account.id == selectedAccountId
                AccountCard(
                    account = account,
                    isExpanded = isExpanded,
                    transactions = if (isExpanded) selectedAccountTransactions else emptyList(),
                    onToggleExpand = { onSelectAccount(account.id) },
                    onEdit = { onEditAccount(account) },
                    onConfirmBalance = { onConfirmBalance(account) },
                    onDelete = { onDeleteAccount(account) },
                )
            }
        }
    }
}

@Composable
private fun AccountCard(
    account: AccountEntity,
    isExpanded: Boolean,
    transactions: List<TransactionEntity>,
    onToggleExpand: () -> Unit,
    onEdit: () -> Unit,
    onConfirmBalance: () -> Unit,
    onDelete: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    val effectiveMinor = account.confirmedBalanceMinor ?: account.calculatedBalanceMinor

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.divider),
        modifier = Modifier
            .fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AccountBalance,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = account.nickname,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    val meta = buildList {
                        add(account.bankOrProvider)
                        add(formatAccountTypeLabel(account.accountType))
                        account.maskedIdentifier?.let { add(it) }
                    }.joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.mutedText,
                    )
                }
                ConfidenceBadgePill(confidence = account.balanceConfidence)
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = formatMinorCurrency(effectiveMinor, account.currency),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MetricMiniColumn(
                    label = "Opening",
                    value = formatMinorCurrency(account.openingBalanceMinor, account.currency),
                    modifier = Modifier.weight(1f),
                )
                MetricMiniColumn(
                    label = "Tracked",
                    value = formatMinorCurrency(account.calculatedBalanceMinor, account.currency),
                    modifier = Modifier.weight(1f),
                )
                MetricMiniColumn(
                    label = "Confirmed",
                    value = account.confirmedBalanceMinor?.let {
                        formatMinorCurrency(it, account.currency)
                    } ?: "—",
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = extended.divider)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onToggleExpand) {
                    Text(if (isExpanded) "Hide History" else "History")
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onConfirmBalance) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Confirm")
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Edit account",
                            tint = extended.mutedText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Delete account",
                            tint = extended.mutedText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut(tween(140)) + shrinkVertically(tween(160)),
            ) {
                Column {
                    HorizontalDivider(color = extended.divider)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Recent Activity (${transactions.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (transactions.isEmpty()) {
                        Text(
                            text = "No transactions recorded for this account yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.mutedText,
                        )
                    } else {
                        transactions.take(15).forEach { tx ->
                            AccountTransactionRow(tx = tx)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountTransactionRow(tx: TransactionEntity) {
    val extended = MoneflectThemeTokens.extendedColors
    val isCredit = tx.direction == TransactionDirections.CREDIT
    val amountColor = if (isCredit) extended.income else MaterialTheme.colorScheme.onSurface
    val prefix = if (isCredit) "+" else "-"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tx.merchantOrDescription,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${formatEpochDate(tx.transactionDate)} · ${formatTransactionTypeLabel(tx.transactionType)}",
                style = MaterialTheme.typography.bodySmall,
                color = extended.mutedText,
            )
        }
        Text(
            text = "$prefix${formatMinorCurrency(tx.amountMinor, tx.currency)}",
            style = MaterialTheme.typography.titleSmall,
            color = amountColor,
        )
    }
}

// =============================================================================
// 2. Credit Cards Section
// =============================================================================

@Composable
private fun CreditCardsSection(
    cards: List<CreditCardUiModel>,
    totalOutstandingMinor: Long,
    totalLimitMinor: Long,
    selectedCardId: String?,
    statements: List<CardStatementEntity>,
    payments: List<CardPaymentEntity>,
    onSelectCard: (String) -> Unit,
    onAddCard: () -> Unit,
    onEditCard: (CreditCardEntity) -> Unit,
    onAddStatement: (CreditCardEntity) -> Unit,
    onRecordRepayment: (CreditCardEntity, CardStatementEntity?) -> Unit,
) {
    val overallUtil = if (totalLimitMinor > 0L) {
        (totalOutstandingMinor * 100.0) / totalLimitMinor
    } else {
        0.0
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "cards_summary") {
            SummaryHeaderCard(
                title = "Total Card Outstanding",
                amountText = formatMinorCurrency(totalOutstandingMinor),
                subtitle = "Limit ${formatMinorCurrency(totalLimitMinor)} · ${String.format(Locale.US, "%.1f%%", overallUtil)} utilized",
                actionLabel = "Add Card",
                onAction = onAddCard,
            )
        }

        if (cards.isEmpty()) {
            item(key = "cards_empty") {
                EmptyModuleCard(
                    title = "No credit cards tracked",
                    description = "Track limits, utilization, billing statements, and partial or full repayments without double-counting expenses.",
                    actionLabel = "Add Credit Card",
                    onAction = onAddCard,
                )
            }
        } else {
            items(cards, key = { it.entity.id }) { cardUi ->
                val isExpanded = cardUi.entity.id == selectedCardId
                CreditCardItemCard(
                    cardUi = cardUi,
                    isExpanded = isExpanded,
                    statements = if (isExpanded) statements else emptyList(),
                    payments = if (isExpanded) payments else emptyList(),
                    onToggleExpand = { onSelectCard(cardUi.entity.id) },
                    onEdit = { onEditCard(cardUi.entity) },
                    onAddStatement = { onAddStatement(cardUi.entity) },
                    onRecordRepayment = { stmt -> onRecordRepayment(cardUi.entity, stmt) },
                )
            }
        }
    }
}

@Composable
private fun CreditCardItemCard(
    cardUi: CreditCardUiModel,
    isExpanded: Boolean,
    statements: List<CardStatementEntity>,
    payments: List<CardPaymentEntity>,
    onToggleExpand: () -> Unit,
    onEdit: () -> Unit,
    onAddStatement: () -> Unit,
    onRecordRepayment: (CardStatementEntity?) -> Unit,
) {
    val card = cardUi.entity
    val extended = MoneflectThemeTokens.extendedColors
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    val targetFraction = (cardUi.utilizationPercent / 100.0).toFloat().coerceIn(0f, 1f)
    val utilFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (reducedMotion) tween(0) else tween(320, easing = FastOutSlowInEasing),
        label = "cardUtilization",
    )
    val utilColor = when {
        cardUi.utilizationPercent >= 70.0 -> extended.expense
        cardUi.utilizationPercent >= 30.0 -> extended.warning
        else -> extended.income
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.divider),
        modifier = Modifier
            .fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreditCard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = card.nickname,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = listOfNotNull(card.issuer, card.maskedIdentifier).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.mutedText,
                    )
                }
                Surface(
                    color = utilColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1f%% used", cardUi.utilizationPercent),
                        style = MaterialTheme.typography.labelMedium,
                        color = utilColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { utilFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = utilColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricMiniColumn(
                    label = "Outstanding",
                    value = formatMinorCurrency(card.currentOutstandingMinor, card.currency),
                    modifier = Modifier.weight(1f),
                )
                MetricMiniColumn(
                    label = "Available",
                    value = formatMinorCurrency(cardUi.availableCreditMinor, card.currency),
                    modifier = Modifier.weight(1f),
                )
                MetricMiniColumn(
                    label = "Limit",
                    value = formatMinorCurrency(card.creditLimitMinor, card.currency),
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = extended.divider)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onToggleExpand) {
                    Text(if (isExpanded) "Hide Bills" else "Statements")
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onAddStatement) {
                        Icon(
                            imageVector = Icons.Outlined.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Bill")
                    }
                    TextButton(onClick = { onRecordRepayment(null) }) {
                        Icon(
                            imageVector = Icons.Outlined.Payments,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pay")
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Edit card",
                            tint = extended.mutedText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut(tween(140)) + shrinkVertically(tween(160)),
            ) {
                Column {
                    HorizontalDivider(color = extended.divider)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Statements (${statements.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (statements.isEmpty()) {
                        Text(
                            text = "No statements added yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.mutedText,
                        )
                    } else {
                        statements.forEach { stmt ->
                            StatementRow(
                                statement = stmt,
                                currency = card.currency,
                                onPayStatement = { onRecordRepayment(stmt) },
                            )
                        }
                    }

                    if (payments.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Recent Payments (${payments.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        payments.take(10).forEach { payment ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = formatEpochDate(payment.paymentDate) +
                                        (payment.confirmationReference?.let { " · Ref $it" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extended.mutedText,
                                )
                                Text(
                                    text = formatMinorCurrency(payment.amountMinor, card.currency),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = extended.income,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatementRow(
    statement: CardStatementEntity,
    currency: String,
    onPayStatement: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    val remaining = (statement.statementBalanceMinor - statement.paidAmountMinor).coerceAtLeast(0L)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Due ${formatEpochDate(statement.dueDate)} · ${formatStatementStatusLabel(statement.status)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Total ${formatMinorCurrency(statement.statementBalanceMinor, currency)} · " +
                    "Paid ${formatMinorCurrency(statement.paidAmountMinor, currency)} · " +
                    "Min ${formatMinorCurrency(statement.minimumDueMinor, currency)}",
                style = MaterialTheme.typography.bodySmall,
                color = extended.mutedText,
            )
        }
        if (statement.status != CardStatementStatuses.PAID && remaining > 0L) {
            TextButton(onClick = onPayStatement) {
                Text("Pay")
            }
        }
    }
}

// =============================================================================
// 3. Fixed Deposits Section
// =============================================================================

@Composable
private fun FixedDepositsSection(
    deposits: List<FixedDepositUiModel>,
    totalActivePrincipalMinor: Long,
    onAddFd: () -> Unit,
    onEditFd: (FixedDepositEntity) -> Unit,
    onMarkMatured: (FixedDepositUiModel) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "fd_summary") {
            SummaryHeaderCard(
                title = "Active FD Principal",
                amountText = formatMinorCurrency(totalActivePrincipalMinor),
                subtitle = "${deposits.size} fixed deposit${if (deposits.size == 1) "" else "s"} tracked",
                actionLabel = "Add FD",
                onAction = onAddFd,
            )
        }

        if (deposits.isEmpty()) {
            item(key = "fd_empty") {
                EmptyModuleCard(
                    title = "No fixed deposits yet",
                    description = "Track principal, interest rates, compounding, maturity dates, and separate principal return from interest income at maturity.",
                    actionLabel = "Add Fixed Deposit",
                    onAction = onAddFd,
                )
            }
        } else {
            items(deposits, key = { it.entity.id }) { fdUi ->
                FixedDepositCard(
                    fdUi = fdUi,
                    onEdit = { onEditFd(fdUi.entity) },
                    onMarkMatured = { onMarkMatured(fdUi) },
                )
            }
        }
    }
}

@Composable
private fun FixedDepositCard(
    fdUi: FixedDepositUiModel,
    onEdit: () -> Unit,
    onMarkMatured: () -> Unit,
) {
    val fd = fdUi.entity
    val extended = MoneflectThemeTokens.extendedColors
    val isMatured = fd.renewalStatus == FixedDepositStatuses.MATURED ||
        fd.renewalStatus == FixedDepositStatuses.CLOSED_PREMATURE

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Savings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = fd.nickname?.ifBlank { null } ?: fd.bankOrProvider,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "${fd.bankOrProvider} · ${String.format(Locale.US, "%.2f%%", fdUi.annualRatePercent)} p.a. · " +
                            "${fd.compoundingFrequency.lowercase(Locale.US).replaceFirstChar { it.uppercase() }} · " +
                            fd.payoutType.lowercase(Locale.US).replace('_', ' '),
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.mutedText,
                    )
                }
                Surface(
                    color = if (isMatured) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = formatFdStatusLabel(fd.renewalStatus),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isMatured) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricMiniColumn(
                    label = "Principal",
                    value = formatMinorCurrency(fd.principalMinor, fd.currency),
                    modifier = Modifier.weight(1f),
                )
                MetricMiniColumn(
                    label = if (isMatured) "Interest Earned" else "Proj. Interest",
                    value = formatMinorCurrency(
                        if (isMatured) fd.interestEarnedMinor else fdUi.projectedInterestMinor,
                        fd.currency,
                    ),
                    modifier = Modifier.weight(1f),
                )
                MetricMiniColumn(
                    label = if (isMatured) "Final Value" else "Proj. Maturity",
                    value = formatMinorCurrency(
                        if (isMatured) fd.expectedMaturityValueMinor else fdUi.projectedMaturityMinor,
                        fd.currency,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Start ${formatEpochDate(fd.startDate)} · Matures ${formatEpochDate(fd.maturityDate)} (${fd.tenureDays} days)",
                style = MaterialTheme.typography.bodySmall,
                color = extended.mutedText,
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = extended.divider)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isMatured) {
                    TextButton(onClick = onMarkMatured) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Mark Matured")
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit fixed deposit",
                        tint = extended.mutedText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

// =============================================================================
// 4. CIBIL Tracking Section
// =============================================================================

@Composable
private fun CibilTrackingSection(
    snapshots: List<CibilSnapshotEntity>,
    latest: CibilSnapshotEntity?,
    onLogScore: () -> Unit,
    onDeleteSnapshot: (String) -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "cibil_info") {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Only scores you enter or import are shown. Moneflect never guesses your credit score from your spending.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        item(key = "cibil_summary") {
            SummaryHeaderCard(
                title = "Latest Credit Score",
                amountText = latest?.let { "${it.score} / 900" } ?: "—",
                subtitle = latest?.let {
                    "${cibilBandLabel(it.score)} · ${formatEpochDate(it.retrievedAt)} · ${it.source}"
                } ?: "Add your official credit score (300–900)",
                actionLabel = "Add Score",
                onAction = onLogScore,
            )
        }

        if (snapshots.isNotEmpty()) {
            item(key = "cibil_chart") {
                CibilTrendChartCard(snapshots = snapshots)
            }
        }

        if (latest != null) {
            item(key = "cibil_factors") {
                CibilFactorsCard(snapshot = latest)
            }
        }

        if (snapshots.isEmpty()) {
            item(key = "cibil_empty") {
                EmptyModuleCard(
                    title = "No credit scores added yet",
                    description = "Enter your score from an official credit report to track your score trend and key factors.",
                    actionLabel = "Add Credit Score",
                    onAction = onLogScore,
                )
            }
        } else {
            item(key = "cibil_history_header") {
                Text(
                    text = "History (${snapshots.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            items(snapshots, key = { it.id }) { snapshot ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, extended.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = snapshot.score.toString(),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = cibilBandLabel(snapshot.score),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extended.mutedText,
                                )
                            }
                            Text(
                                text = "${formatEpochDate(snapshot.retrievedAt)} · ${snapshot.source}",
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.mutedText,
                            )
                            snapshot.notes?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        IconButton(onClick = { onDeleteSnapshot(snapshot.id) }) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "Delete credit score",
                                tint = extended.mutedText,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CibilTrendChartCard(snapshots: List<CibilSnapshotEntity>) {
    val chronological = remember(snapshots) { snapshots.sortedBy { it.retrievedAt } }
    val minScore = remember(chronological) { chronological.minOf { it.score } }
    val maxScore = remember(chronological) { chronological.maxOf { it.score } }
    val extended = MoneflectThemeTokens.extendedColors
    val lineColor = MaterialTheme.colorScheme.primary
    val fillTop = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    val fillBottom = Color.Transparent
    val gridColor = extended.divider
    val pointSurface = MaterialTheme.colorScheme.surface
    val areaPath = remember { Path() }
    val strokePath = remember { Path() }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Score Trend (300–900)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Range $minScore–$maxScore",
                    style = MaterialTheme.typography.labelSmall,
                    color = extended.mutedText,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
            ) {
                val minVal = 300f
                val maxVal = 900f
                val padH = 12.dp.toPx()
                val padV = 10.dp.toPx()
                val chartW = (size.width - padH * 2f).coerceAtLeast(1f)
                val chartH = (size.height - padV * 2f).coerceAtLeast(1f)

                fun scoreToY(score: Float): Float {
                    val norm = ((score - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)
                    return padV + chartH * (1f - norm)
                }

                // Horizontal reference lines (300, 600, 750, 900)
                listOf(300f, 600f, 750f, 900f).forEach { ref ->
                    val y = scoreToY(ref)
                    drawLine(
                        color = gridColor,
                        start = Offset(padH, y),
                        end = Offset(size.width - padH, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                val points = chronological.mapIndexed { idx, snap ->
                    val x = if (chronological.size == 1) {
                        padH + chartW / 2f
                    } else {
                        padH + chartW * (idx.toFloat() / (chronological.size - 1).toFloat())
                    }
                    Offset(x, scoreToY(snap.score.toFloat()))
                }

                if (points.size >= 2) {
                    areaPath.reset()
                    areaPath.moveTo(points.first().x, padV + chartH)
                    points.forEach { pt -> areaPath.lineTo(pt.x, pt.y) }
                    areaPath.lineTo(points.last().x, padV + chartH)
                    areaPath.close()
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(fillTop, fillBottom),
                            startY = padV,
                            endY = padV + chartH,
                        ),
                    )

                    strokePath.reset()
                    strokePath.moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { pt -> strokePath.lineTo(pt.x, pt.y) }
                    drawPath(
                        path = strokePath,
                        color = lineColor,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                points.forEach { pt ->
                    drawCircle(
                        color = lineColor,
                        radius = 5.dp.toPx(),
                        center = pt,
                    )
                    drawCircle(
                        color = pointSurface,
                        radius = 2.2.dp.toPx(),
                        center = pt,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatEpochDate(chronological.first().retrievedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = extended.mutedText,
                )
                if (chronological.size > 1) {
                    Text(
                        text = formatEpochDate(chronological.last().retrievedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.mutedText,
                    )
                }
            }
        }
    }
}

@Composable
private fun CibilFactorsCard(snapshot: CibilSnapshotEntity) {
    val extended = MoneflectThemeTokens.extendedColors
    val hasAnyFactor = snapshot.paymentHistoryStatus != null ||
        snapshot.creditUtilizationPercent != null ||
        snapshot.creditAgeMonths != null ||
        snapshot.recentEnquiriesCount != null ||
        snapshot.openAccountsCount != null ||
        snapshot.closedAccountsCount != null

    if (!hasAnyFactor) return

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Reported Credit Factors",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            snapshot.paymentHistoryStatus?.let { FactorRow("Payment History", it) }
            snapshot.creditUtilizationPercent?.let { FactorRow("Credit Utilization", "$it%") }
            snapshot.creditAgeMonths?.let { FactorRow("Credit Age", "$it months") }
            snapshot.recentEnquiriesCount?.let { FactorRow("Recent Enquiries", it.toString()) }
            snapshot.openAccountsCount?.let { FactorRow("Open Accounts", it.toString()) }
            snapshot.closedAccountsCount?.let { FactorRow("Closed Accounts", it.toString()) }
        }
    }
}

@Composable
private fun FactorRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MoneflectThemeTokens.extendedColors.mutedText,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

// =============================================================================
// Shared Internal UI Pieces
// =============================================================================

@Composable
private fun SummaryHeaderCard(
    title: String,
    amountText: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = extended.mutedText,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = amountText,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.mutedText,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Button(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun EmptyModuleCard(
    title: String,
    description: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MoneflectThemeTokens.extendedColors.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MoneflectThemeTokens.extendedColors.mutedText,
            )
            Spacer(modifier = Modifier.height(4.dp))
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun MetricMiniColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MoneflectThemeTokens.extendedColors.mutedText,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConfidenceBadgePill(confidence: String) {
    val extended = MoneflectThemeTokens.extendedColors
    val (label, tint) = when (confidence) {
        BalanceConfidenceLevel.CONFIRMED -> "Confirmed" to extended.income
        BalanceConfidenceLevel.STATEMENT_BASED -> "Statement" to MaterialTheme.colorScheme.primary
        else -> "Estimated" to extended.warning
    }
    Surface(
        color = tint.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(tint),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
            )
        }
    }
}

private fun formatAccountTypeLabel(type: String): String = when (type) {
    AccountTypes.BANK_SAVINGS -> "Savings"
    AccountTypes.BANK_CURRENT -> "Current"
    AccountTypes.CASH -> "Cash"
    AccountTypes.WALLET -> "Wallet"
    AccountTypes.OTHER_ASSET -> "Asset"
    AccountTypes.MANUAL_DEBT -> "Debt"
    else -> type.replace('_', ' ')
}

private fun formatTransactionTypeLabel(type: String): String = when (type) {
    "EXPENSE" -> "Expense"
    "INCOME" -> "Income"
    "INTERNAL_TRANSFER" -> "Transfer"
    "CREDIT_CARD_PURCHASE" -> "Card spend"
    "CREDIT_CARD_PAYMENT" -> "Card payment"
    "REFUND" -> "Refund"
    "FD_DEPOSIT" -> "FD deposit"
    "FD_MATURITY_PRINCIPAL" -> "FD principal"
    "FD_INTEREST" -> "FD interest"
    "CASH_WITHDRAWAL" -> "Cash withdrawal"
    "BANK_FEE" -> "Bank fee"
    else -> type.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun formatStatementStatusLabel(status: String): String = when (status) {
    CardStatementStatuses.UNPAID -> "Unpaid"
    CardStatementStatuses.PARTIALLY_PAID -> "Partially paid"
    CardStatementStatuses.PAID -> "Paid"
    CardStatementStatuses.OVERDUE -> "Overdue"
    else -> status.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun formatFdStatusLabel(status: String): String = when (status) {
    FixedDepositStatuses.ACTIVE -> "Active"
    FixedDepositStatuses.AUTO_RENEW -> "Auto-renew"
    FixedDepositStatuses.MATURED -> "Matured"
    FixedDepositStatuses.CLOSED_PREMATURE -> "Closed early"
    else -> status.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun cibilBandLabel(score: Int): String = when {
    score >= 750 -> "Excellent"
    score >= 700 -> "Good"
    score >= 650 -> "Fair"
    else -> "Needs Attention"
}

// =============================================================================
// Dialogs
// =============================================================================

@Composable
private fun AccountEditorDialog(
    existing: AccountEntity?,
    onDismiss: () -> Unit,
    onSave: (
        nickname: String,
        bank: String,
        type: String,
        maskedId: String?,
        openingMinor: Long,
        confirmedMinor: Long?,
    ) -> Unit,
) {
    var nickname by remember(existing) { mutableStateOf(existing?.nickname ?: "") }
    var bank by remember(existing) { mutableStateOf(existing?.bankOrProvider ?: "") }
    var accountType by remember(existing) { mutableStateOf(existing?.accountType ?: AccountTypes.BANK_SAVINGS) }
    var maskedId by remember(existing) { mutableStateOf(existing?.maskedIdentifier ?: "") }
    var openingText by remember(existing) {
        mutableStateOf(existing?.let { (it.openingBalanceMinor / 100.0).toString() } ?: "0")
    }
    var confirmedText by remember(existing) {
        mutableStateOf(existing?.confirmedBalanceMinor?.let { (it / 100.0).toString() } ?: "")
    }
    var errorText by remember(existing) { mutableStateOf<String?>(null) }
    val types = listOf(
        AccountTypes.BANK_SAVINGS,
        AccountTypes.BANK_CURRENT,
        AccountTypes.CASH,
        AccountTypes.WALLET,
        AccountTypes.OTHER_ASSET,
        AccountTypes.MANUAL_DEBT,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Account" else "Edit Account") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = {
                        nickname = it
                        errorText = null
                    },
                    label = { Text("Account Nickname") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = bank,
                    onValueChange = {
                        bank = it
                        errorText = null
                    },
                    label = { Text("Bank or Provider") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = maskedId,
                    onValueChange = { maskedId = it },
                    label = { Text("Masked Identifier (e.g. XXXX 4821)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    types.forEach { t ->
                        FilterChip(
                            selected = accountType == t,
                            onClick = { accountType = t },
                            label = { Text(formatAccountTypeLabel(t)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = openingText,
                    onValueChange = {
                        openingText = it
                        errorText = null
                    },
                    label = { Text("Opening Balance (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmedText,
                    onValueChange = {
                        confirmedText = it
                        errorText = null
                    },
                    label = { Text("Confirmed Balance (optional, ₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (nickname.trim().isEmpty()) {
                        errorText = "Account nickname is required."
                        return@Button
                    }
                    if (bank.trim().isEmpty()) {
                        errorText = "Bank or provider is required."
                        return@Button
                    }
                    val openingMinor = parseMajorToMinor(openingText)
                    if (openingMinor == null) {
                        errorText = "Enter a valid opening balance."
                        return@Button
                    }
                    val confirmedMinor = if (confirmedText.isBlank()) {
                        null
                    } else {
                        parseMajorToMinor(confirmedText) ?: run {
                            errorText = "Enter a valid confirmed balance."
                            return@Button
                        }
                    }
                    errorText = null
                    onSave(nickname, bank, accountType, maskedId, openingMinor, confirmedMinor)
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ConfirmBalanceDialog(
    account: AccountEntity,
    onDismiss: () -> Unit,
    onConfirm: (Long, String) -> Unit,
) {
    val initialMinor = account.confirmedBalanceMinor ?: account.calculatedBalanceMinor
    var amountText by remember(account) { mutableStateOf((initialMinor / 100.0).toString()) }
    var confidence by remember { mutableStateOf(BalanceConfidenceLevel.CONFIRMED) }
    var errorText by remember(account) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm Balance — ${account.nickname}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        errorText = null
                    },
                    label = { Text("Verified Balance (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = confidence == BalanceConfidenceLevel.CONFIRMED,
                        onClick = { confidence = BalanceConfidenceLevel.CONFIRMED },
                        label = { Text("Confirmed") },
                    )
                    FilterChip(
                        selected = confidence == BalanceConfidenceLevel.STATEMENT_BASED,
                        onClick = { confidence = BalanceConfidenceLevel.STATEMENT_BASED },
                        label = { Text("Statement") },
                    )
                }
                errorText?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val minor = parseMajorToMinor(amountText)
                    if (minor == null) {
                        errorText = "Enter a valid balance amount."
                        return@Button
                    }
                    errorText = null
                    onConfirm(minor, confidence)
                },
            ) { Text("Confirm") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun CreditCardEditorDialog(
    existing: CreditCardEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String?, Long, Long) -> Unit,
) {
    var issuer by remember(existing) { mutableStateOf(existing?.issuer ?: "") }
    var nickname by remember(existing) { mutableStateOf(existing?.nickname ?: "") }
    var maskedId by remember(existing) { mutableStateOf(existing?.maskedIdentifier ?: "") }
    var limitText by remember(existing) {
        mutableStateOf(existing?.let { (it.creditLimitMinor / 100.0).toString() } ?: "")
    }
    var outstandingText by remember(existing) {
        mutableStateOf(existing?.let { (it.currentOutstandingMinor / 100.0).toString() } ?: "0")
    }
    var errorText by remember(existing) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Credit Card" else "Edit Credit Card") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = issuer,
                    onValueChange = {
                        issuer = it
                        errorText = null
                    },
                    label = { Text("Issuer (e.g. HDFC, ICICI)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = nickname,
                    onValueChange = {
                        nickname = it
                        errorText = null
                    },
                    label = { Text("Card Nickname") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = maskedId,
                    onValueChange = { maskedId = it },
                    label = { Text("Masked Digits (e.g. XXXX 9012)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = limitText,
                    onValueChange = {
                        limitText = it
                        errorText = null
                    },
                    label = { Text("Credit Limit (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = outstandingText,
                    onValueChange = {
                        outstandingText = it
                        errorText = null
                    },
                    label = { Text("Current Outstanding (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (issuer.trim().isEmpty()) {
                        errorText = "Card issuer is required."
                        return@Button
                    }
                    if (nickname.trim().isEmpty()) {
                        errorText = "Card nickname is required."
                        return@Button
                    }
                    val limitMinor = parseMajorToMinor(limitText)
                    if (limitMinor == null || limitMinor <= 0L) {
                        errorText = "Credit limit must be greater than zero."
                        return@Button
                    }
                    val outMinor = parseMajorToMinor(outstandingText)
                    if (outMinor == null || outMinor < 0L) {
                        errorText = "Enter a valid non-negative outstanding balance."
                        return@Button
                    }
                    errorText = null
                    onSave(issuer, nickname, maskedId, limitMinor, outMinor)
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun AddStatementDialog(
    card: CreditCardEntity,
    onDismiss: () -> Unit,
    onSave: (balanceMinor: Long, minDueMinor: Long, dueInDays: Int) -> Unit,
) {
    var balanceText by remember { mutableStateOf((card.currentOutstandingMinor / 100.0).toString()) }
    var minDueText by remember { mutableStateOf("") }
    var dueInDaysText by remember { mutableStateOf("18") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Statement — ${card.nickname}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = {
                        balanceText = it
                        errorText = null
                    },
                    label = { Text("Statement Balance (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = minDueText,
                    onValueChange = {
                        minDueText = it
                        errorText = null
                    },
                    label = { Text("Minimum Due (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dueInDaysText,
                    onValueChange = {
                        dueInDaysText = it
                        errorText = null
                    },
                    label = { Text("Due in Days") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val bal = parseMajorToMinor(balanceText)
                    if (bal == null || bal < 0L) {
                        errorText = "Enter a valid non-negative statement balance."
                        return@Button
                    }
                    val min = if (minDueText.isBlank()) {
                        bal / 20L
                    } else {
                        parseMajorToMinor(minDueText)
                    }
                    if (min == null || min < 0L) {
                        errorText = "Enter a valid non-negative minimum due."
                        return@Button
                    }
                    if (min > bal) {
                        errorText = "Minimum due cannot exceed statement balance."
                        return@Button
                    }
                    val days = dueInDaysText.trim().toIntOrNull()
                    if (days == null || days < 0) {
                        errorText = "Enter a valid non-negative number of days."
                        return@Button
                    }
                    errorText = null
                    onSave(bal, min, days)
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun RecordRepaymentDialog(
    card: CreditCardEntity,
    statement: CardStatementEntity?,
    bankAccounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSave: (amountMinor: Long, sourceAccountId: String?, reference: String?) -> Unit,
) {
    val defaultMinor = statement?.let {
        (it.statementBalanceMinor - it.paidAmountMinor).coerceAtLeast(0L)
    } ?: card.currentOutstandingMinor
    var amountText by remember { mutableStateOf((defaultMinor / 100.0).toString()) }
    var selectedAccountId by remember { mutableStateOf(bankAccounts.firstOrNull()?.id) }
    var referenceText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record Repayment — ${card.nickname}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Card payments pay down your bill without double-counting as new spending. Partial payments keep the bill open until paid in full.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Repayment Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (bankAccounts.isNotEmpty()) {
                    Text(
                        text = "Paid From Account (optional)",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null },
                            label = { Text("None") },
                        )
                        bankAccounts.forEach { acc ->
                            FilterChip(
                                selected = selectedAccountId == acc.id,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text(acc.nickname) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = referenceText,
                    onValueChange = { referenceText = it },
                    label = { Text("Confirmation Reference (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = parseMajorToMinor(amountText) ?: 0L
                    onSave(amount, selectedAccountId, referenceText.ifBlank { null })
                },
            ) { Text("Record Payment") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun FixedDepositEditorDialog(
    existing: FixedDepositEntity?,
    bankAccounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSave: (
        bank: String,
        nickname: String?,
        principalMinor: Long,
        rateBps: Int,
        tenureDays: Int,
        compounding: String,
        payout: String,
        status: String,
        receivingAccountId: String?,
    ) -> Unit,
) {
    var bank by remember(existing) { mutableStateOf(existing?.bankOrProvider ?: "") }
    var nickname by remember(existing) { mutableStateOf(existing?.nickname ?: "") }
    var principalText by remember(existing) {
        mutableStateOf(existing?.let { (it.principalMinor / 100.0).toString() } ?: "")
    }
    var rateText by remember(existing) {
        mutableStateOf(existing?.let { (it.annualInterestRateBps / 100.0).toString() } ?: "7.0")
    }
    var tenureText by remember(existing) { mutableStateOf(existing?.tenureDays?.toString() ?: "365") }
    var compounding by remember(existing) {
        mutableStateOf(existing?.compoundingFrequency ?: CompoundingFrequency.QUARTERLY.name)
    }
    var payout by remember(existing) {
        mutableStateOf(existing?.payoutType ?: FdPayoutType.CUMULATIVE.name)
    }
    var status by remember(existing) {
        mutableStateOf(existing?.renewalStatus ?: FixedDepositStatuses.ACTIVE)
    }
    var receivingAccountId by remember(existing) {
        mutableStateOf(existing?.receivingAccountId ?: bankAccounts.firstOrNull()?.id)
    }
    var errorText by remember(existing) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Fixed Deposit" else "Edit Fixed Deposit") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = bank,
                    onValueChange = {
                        bank = it
                        errorText = null
                    },
                    label = { Text("Bank / Institution") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("Nickname (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = principalText,
                    onValueChange = {
                        principalText = it
                        errorText = null
                    },
                    label = { Text("Principal (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = rateText,
                    onValueChange = {
                        rateText = it
                        errorText = null
                    },
                    label = { Text("Annual Interest Rate (%)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tenureText,
                    onValueChange = {
                        tenureText = it
                        errorText = null
                    },
                    label = { Text("Tenure (Days)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Compounding", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CompoundingFrequency.entries.forEach { freq ->
                        FilterChip(
                            selected = compounding == freq.name,
                            onClick = { compounding = freq.name },
                            label = { Text(freq.name.lowercase(Locale.US).replace('_', ' ')) },
                        )
                    }
                }
                Text("Payout Type", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FdPayoutType.entries.forEach { p ->
                        FilterChip(
                            selected = payout == p.name,
                            onClick = { payout = p.name },
                            label = { Text(p.name.lowercase(Locale.US).replace('_', ' ')) },
                        )
                    }
                }
                if (bankAccounts.isNotEmpty()) {
                    Text("Receiving Bank Account", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        bankAccounts.forEach { acc ->
                            FilterChip(
                                selected = receivingAccountId == acc.id,
                                onClick = { receivingAccountId = acc.id },
                                label = { Text(acc.nickname) },
                            )
                        }
                    }
                }
                errorText?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (bank.trim().isEmpty()) {
                        errorText = "Bank or institution name is required."
                        return@Button
                    }
                    val principal = parseMajorToMinor(principalText)
                    if (principal == null || principal <= 0L) {
                        errorText = "Principal must be greater than zero."
                        return@Button
                    }
                    val rate = rateText.trim().toDoubleOrNull()
                    if (rate == null || rate < 0.0) {
                        errorText = "Enter a valid non-negative interest rate."
                        return@Button
                    }
                    val tenure = tenureText.trim().toIntOrNull()
                    if (tenure == null || tenure <= 0) {
                        errorText = "Tenure must be at least 1 day."
                        return@Button
                    }
                    errorText = null
                    val rateBps = (rate * 100.0).roundToInt()
                    onSave(
                        bank,
                        nickname.ifBlank { null },
                        principal,
                        rateBps,
                        tenure,
                        compounding,
                        payout,
                        status,
                        receivingAccountId,
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun MarkFdMaturedDialog(
    fdUi: FixedDepositUiModel,
    bankAccounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onConfirm: (actualInterestMinor: Long, receivingAccountId: String?) -> Unit,
) {
    var interestText by remember(fdUi) {
        mutableStateOf((fdUi.projectedInterestMinor / 100.0).toString())
    }
    var receivingAccountId by remember(fdUi) {
        mutableStateOf(fdUi.entity.receivingAccountId ?: bankAccounts.firstOrNull()?.id)
    }
    var errorText by remember(fdUi) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mark FD Matured") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Principal (${formatMinorCurrency(fdUi.entity.principalMinor, fdUi.entity.currency)}) will be recorded as a principal return (asset movement), and interest will be recorded separately as interest income.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
                OutlinedTextField(
                    value = interestText,
                    onValueChange = {
                        interestText = it
                        errorText = null
                    },
                    label = { Text("Actual Interest Earned (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (bankAccounts.isNotEmpty()) {
                    Text("Credit To Account", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        bankAccounts.forEach { acc ->
                            FilterChip(
                                selected = receivingAccountId == acc.id,
                                onClick = { receivingAccountId = acc.id },
                                label = { Text(acc.nickname) },
                            )
                        }
                    }
                }
                errorText?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val interest = parseMajorToMinor(interestText)
                    if (interest == null || interest < 0L) {
                        errorText = "Enter a valid non-negative interest amount."
                        return@Button
                    }
                    errorText = null
                    onConfirm(interest, receivingAccountId)
                },
            ) { Text("Mark Matured") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun CibilEntryDialog(
    onDismiss: () -> Unit,
    onSave: (
        score: Int,
        source: String,
        paymentHistory: String?,
        utilPct: Int?,
        ageMonths: Int?,
        enquiries: Int?,
        openAccounts: Int?,
        closedAccounts: Int?,
        notes: String?,
    ) -> Unit,
) {
    var scoreText by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("MANUAL") }
    var paymentHistory by remember { mutableStateOf("") }
    var utilText by remember { mutableStateOf("") }
    var ageText by remember { mutableStateOf("") }
    var enquiriesText by remember { mutableStateOf("") }
    var openAccountsText by remember { mutableStateOf("") }
    var closedAccountsText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Credit Score") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = scoreText,
                    onValueChange = { scoreText = it },
                    label = { Text("Score (300–900)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = source,
                    onValueChange = { source = it },
                    label = { Text("Source (e.g. CIBIL, Experian, Manual)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = paymentHistory,
                    onValueChange = { paymentHistory = it },
                    label = { Text("Payment History (e.g. 100% On-Time)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = utilText,
                    onValueChange = { utilText = it },
                    label = { Text("Reported Utilization % (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ageText,
                    onValueChange = { ageText = it },
                    label = { Text("Credit Age in Months (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = enquiriesText,
                    onValueChange = { enquiriesText = it },
                    label = { Text("Recent Enquiries (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = openAccountsText,
                        onValueChange = { openAccountsText = it },
                        label = { Text("Open Accts") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = closedAccountsText,
                        onValueChange = { closedAccountsText = it },
                        label = { Text("Closed Accts") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val score = scoreText.trim().toIntOrNull() ?: -1
                    onSave(
                        score,
                        source,
                        paymentHistory.ifBlank { null },
                        utilText.trim().toIntOrNull(),
                        ageText.trim().toIntOrNull(),
                        enquiriesText.trim().toIntOrNull(),
                        openAccountsText.trim().toIntOrNull(),
                        closedAccountsText.trim().toIntOrNull(),
                        notes.ifBlank { null },
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
