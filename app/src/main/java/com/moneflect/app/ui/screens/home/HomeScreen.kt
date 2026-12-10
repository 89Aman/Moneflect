package com.moneflect.app.ui.screens.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.ui.components.BadgeTone
import com.moneflect.app.ui.components.ConfidenceBadge
import com.moneflect.app.ui.components.EmptyStateCard
import com.moneflect.app.ui.components.FilterChipOption
import com.moneflect.app.ui.components.FilterChipRow
import com.moneflect.app.ui.components.MoneyText
import com.moneflect.app.ui.components.MoneyTone
import com.moneflect.app.ui.components.SectionCard
import com.moneflect.app.ui.components.StatusBadge
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val shortDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM", Locale.getDefault())

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNavigateToActivity: () -> Unit = {},
    onNavigateToAccounts: () -> Unit = {},
    onNavigateToInsights: () -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    HomeScreenContent(
        uiState = uiState,
        onSelectPeriod = viewModel::selectPeriod,
        onNavigateToActivity = onNavigateToActivity,
        onNavigateToAccounts = onNavigateToAccounts,
        onNavigateToInsights = onNavigateToInsights,
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreenContent(
    uiState: HomeUiState,
    onSelectPeriod: (HomePeriod) -> Unit,
    onNavigateToActivity: () -> Unit = {},
    onNavigateToAccounts: () -> Unit = {},
    onNavigateToInsights: () -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
        item(key = "net_worth") {
            NetWorthCard(netWorth = uiState.netWorth)
        }

        item(key = "cashflow") {
            CashflowPeriodCard(
                selectedPeriod = uiState.selectedPeriod,
                cashflow = uiState.cashflow,
                onSelectPeriod = onSelectPeriod,
            )
        }

        if (uiState.accountSnapshots.isEmpty() && uiState.creditCardSnapshots.isEmpty()) {
            item(key = "full_scan_prompt") {
                SectionCard(
                    title = "Scan Phone for Accounts",
                    subtitle = "Automatically fetch your bank accounts, cards, and recent alerts.",
                    trailing = {
                        TextButton(onClick = onRefresh) {
                            Text("Run Full Scan", style = MaterialTheme.typography.labelLarge)
                        }
                    },
                ) {}
            }
        }

        if (uiState.awaitingReviewCount > 0) {
            item(key = "awaiting_review") {
                AwaitingReviewCard(
                    count = uiState.awaitingReviewCount,
                    onOpenActivity = onNavigateToActivity,
                )
            }
        }

        item(key = "insight_card") {
            CompactInsightCard(
                insight = uiState.insight,
                onOpenInsights = onNavigateToInsights,
            )
        }

        item(key = "upcoming") {
            UpcomingDatesCard(
                items = uiState.upcomingItems,
                onOpenAccounts = onNavigateToAccounts,
            )
        }

        item(key = "accounts_and_cards") {
            AccountsAndCardsSnapshotCard(
                accounts = uiState.accountSnapshots,
                cards = uiState.creditCardSnapshots,
                onOpenAccounts = onNavigateToAccounts,
            )
        }

        item(key = "recent_transactions") {
            RecentTransactionsCard(
                transactions = uiState.recentTransactions,
                onOpenActivity = onNavigateToActivity,
            )
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
    }
}

@Composable
private fun NetWorthCard(netWorth: HomeNetWorthUi) {
    val extended = MoneflectThemeTokens.extendedColors
    val updatedLabel = remember(netWorth.lastUpdatedAt) {
        netWorth.lastUpdatedAt?.let { "Updated ${formatShortDate(it)}" } ?: "Assets minus liabilities"
    }
    SectionCard(
        title = "Net Worth",
        subtitle = updatedLabel,
        trailing = { ConfidenceBadge(confidence = netWorth.confidence) },
    ) {
        MoneyText(
            amountMinor = netWorth.netWorthMinor,
            currency = netWorth.currency,
            style = MaterialTheme.typography.displaySmall,
            tone = if (netWorth.netWorthMinor < 0L) MoneyTone.EXPENSE else MoneyTone.NEUTRAL,
        )

        HorizontalDivider(color = extended.divider)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Total Assets",
                    style = MaterialTheme.typography.labelMedium,
                    color = extended.mutedText,
                )
                MoneyText(
                    amountMinor = netWorth.totalAssetsMinor,
                    currency = netWorth.currency,
                    style = MaterialTheme.typography.titleMedium,
                    tone = MoneyTone.INCOME,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Total Liabilities",
                    style = MaterialTheme.typography.labelMedium,
                    color = extended.mutedText,
                )
                MoneyText(
                    amountMinor = netWorth.totalLiabilitiesMinor,
                    currency = netWorth.currency,
                    style = MaterialTheme.typography.titleMedium,
                    tone = if (netWorth.totalLiabilitiesMinor > 0L) MoneyTone.EXPENSE else MoneyTone.NEUTRAL,
                )
            }
        }
    }
}

@Composable
private fun CashflowPeriodCard(
    selectedPeriod: HomePeriod,
    cashflow: HomeCashflowUi,
    onSelectPeriod: (HomePeriod) -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    val options = HomePeriod.entries.map { FilterChipOption(value = it, label = it.label) }

    SectionCard(
        title = "Money In & Out",
        subtitle = "Excludes internal transfers and card bill repayments",
    ) {
        FilterChipRow(
            options = options,
            selectedValue = selectedPeriod,
            onSelect = onSelectPeriod,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricTile(
                label = "Money In",
                amountMinor = cashflow.moneyInMinor,
                currency = cashflow.currency,
                tone = MoneyTone.INCOME,
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = "Money Out",
                amountMinor = cashflow.moneyOutMinor,
                currency = cashflow.currency,
                tone = MoneyTone.EXPENSE,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Net Cash Flow",
                style = MaterialTheme.typography.labelLarge,
                color = extended.mutedText,
            )
            MoneyText(
                amountMinor = cashflow.netFlowMinor,
                currency = cashflow.currency,
                showSign = true,
                tone = when {
                    cashflow.netFlowMinor > 0L -> MoneyTone.INCOME
                    cashflow.netFlowMinor < 0L -> MoneyTone.EXPENSE
                    else -> MoneyTone.NEUTRAL
                },
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    amountMinor: Long,
    currency: String,
    tone: MoneyTone,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MoneflectThemeTokens.extendedColors.mutedText,
        )
        MoneyText(
            amountMinor = amountMinor,
            currency = currency,
            tone = tone,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun AwaitingReviewCard(
    count: Int,
    onOpenActivity: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    SectionCard(
        modifier = Modifier.clickable(onClick = onOpenActivity),
        containerColor = extended.warning.copy(alpha = 0.08f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = extended.warning,
                modifier = Modifier.size(24.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "$count item${if (count == 1) "" else "s"} awaiting review",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Confirm categories or check unverified items in Activity.",
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.mutedText,
                )
            }
            TextButton(onClick = onOpenActivity) {
                Text(text = "Review", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun CompactInsightCard(
    insight: HomeInsightUi?,
    onOpenInsights: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    SectionCard(
        title = "Insight",
        subtitle = "Calculated on your phone",
        trailing = {
            TextButton(onClick = onOpenInsights) {
                Text(text = "Explore", style = MaterialTheme.typography.labelLarge)
            }
        },
    ) {
        if (insight == null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Insights,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Add expenses to see category highlights and spending alerts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extended.mutedText,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusBadge(
                            label = if (insight.isAlert) "Spending Alert" else "Monthly Highlight",
                            tone = if (insight.isAlert) BadgeTone.WARNING else BadgeTone.INFO,
                        )
                    }
                    Text(
                        text = insight.headline,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = insight.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.mutedText,
                    )
                }
                if (insight.highlightAmountMinor != null) {
                    MoneyText(
                        amountMinor = insight.highlightAmountMinor,
                        currency = insight.currency,
                        style = MaterialTheme.typography.titleSmall,
                        tone = if (insight.isAlert) MoneyTone.WARNING else MoneyTone.NEUTRAL,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpcomingDatesCard(
    items: List<HomeUpcomingItemUi>,
    onOpenAccounts: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    SectionCard(
        title = "Upcoming Bills & Maturities",
        subtitle = "Next 30 days",
        trailing = {
            TextButton(onClick = onOpenAccounts) {
                Text(text = "Manage", style = MaterialTheme.typography.labelLarge)
            }
        },
    ) {
        if (items.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CalendarMonth,
                    contentDescription = null,
                    tint = extended.mutedText,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "No card bills or fixed deposits due in the next 30 days.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extended.mutedText,
                )
            }
        } else {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(color = extended.divider)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val dueText = remember(item.dueDateMillis) { formatShortDate(item.dueDateMillis) }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${item.subtitle} · $dueText",
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.mutedText,
                            )
                        }
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        MoneyText(
                            amountMinor = item.amountMinor,
                            currency = item.currency,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        StatusBadge(
                            label = item.statusLabel,
                            tone = when {
                                item.daysRemaining < 0 -> BadgeTone.DANGER
                                item.daysRemaining <= 5 -> BadgeTone.WARNING
                                item.kind == UpcomingKind.FD_MATURITY -> BadgeTone.POSITIVE
                                else -> BadgeTone.NEUTRAL
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountsAndCardsSnapshotCard(
    accounts: List<HomeAccountSnapshotUi>,
    cards: List<HomeCreditCardSnapshotUi>,
    onOpenAccounts: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    if (accounts.isEmpty() && cards.isEmpty()) {
        EmptyStateCard(
            title = "No accounts added yet",
            message = "Add your bank accounts, cash wallets, or credit cards to track net worth.",
            icon = Icons.Outlined.AccountBalance,
            actionLabel = "Go to Accounts",
            onAction = onOpenAccounts,
        )
        return
    }

    SectionCard(
        title = "Accounts & Cards",
        subtitle = "${accounts.size} account${if (accounts.size == 1) "" else "s"} · ${cards.size} card${if (cards.size == 1) "" else "s"}",
        trailing = {
            TextButton(onClick = onOpenAccounts) {
                Text(text = "See all", style = MaterialTheme.typography.labelLarge)
            }
        },
    ) {
        accounts.take(4).forEachIndexed { index, account ->
            if (index > 0) HorizontalDivider(color = extended.divider)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = account.nickname,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(account.bankOrProvider)
                            if (!account.maskedIdentifier.isNullOrBlank()) {
                                append(" · ")
                                append(account.maskedIdentifier)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MoneyText(
                        amountMinor = account.balanceMinor,
                        currency = account.currency,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    ConfidenceBadge(confidenceCode = account.confidence)
                }
            }
        }

        if (accounts.isNotEmpty() && cards.isNotEmpty()) {
            HorizontalDivider(color = extended.divider)
        }

        cards.take(3).forEachIndexed { index, card ->
            if (index > 0) HorizontalDivider(color = extended.divider)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreditCard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = card.nickname,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${card.issuer} · ${card.utilizationPercent.roundToInt()}% used",
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.mutedText,
                            )
                        }
                    }
                    MoneyText(
                        amountMinor = card.outstandingMinor,
                        currency = card.currency,
                        style = MaterialTheme.typography.titleSmall,
                        tone = if (card.outstandingMinor > 0L) MoneyTone.EXPENSE else MoneyTone.NEUTRAL,
                    )
                }
                val targetFraction = (card.utilizationPercent / 100.0).toFloat().coerceIn(0f, 1f)
                val reducedMotion = MoneflectThemeTokens.isReducedMotion
                val fraction by animateFloatAsState(
                    targetValue = targetFraction,
                    animationSpec = if (reducedMotion) tween(0) else tween(300, easing = FastOutSlowInEasing),
                    label = "card_utilization",
                )
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = if (card.utilizationPercent >= 70.0) extended.warning else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RecentTransactionsCard(
    transactions: List<HomeRecentTransactionUi>,
    onOpenActivity: () -> Unit,
) {
    val extended = MoneflectThemeTokens.extendedColors
    if (transactions.isEmpty()) {
        EmptyStateCard(
            title = "No recent activity",
            message = "Record your first transaction in Activity to see your cash flow and recent spending.",
            icon = Icons.Outlined.ReceiptLong,
            actionLabel = "Open Activity",
            onAction = onOpenActivity,
        )
        return
    }

    SectionCard(
        title = "Recent Activity",
        trailing = {
            TextButton(onClick = onOpenActivity) {
                Text(text = "View all", style = MaterialTheme.typography.labelLarge)
            }
        },
    ) {
        transactions.forEachIndexed { index, tx ->
            if (index > 0) HorizontalDivider(color = extended.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenActivity)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = tx.merchantOrDescription,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val dateText = remember(tx.transactionDate) { formatShortDate(tx.transactionDate) }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${tx.accountName} · $dateText",
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (tx.needsReview) {
                            StatusBadge(label = "Review", tone = BadgeTone.WARNING)
                        }
                    }
                }
                val isCredit = tx.direction == TransactionDirections.CREDIT
                val signedAmount = if (isCredit) tx.amountMinor else -tx.amountMinor
                val tone = when (tx.transactionType) {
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
                Box(modifier = Modifier.padding(start = 8.dp)) {
                    MoneyText(
                        amountMinor = signedAmount,
                        currency = tx.currency,
                        showSign = true,
                        tone = tone,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
}

private fun formatShortDate(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(shortDateFormatter)
