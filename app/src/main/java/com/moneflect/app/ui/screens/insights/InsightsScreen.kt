package com.moneflect.app.ui.screens.insights

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun InsightsScreen(
    viewModel: InsightsViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    InsightsScreenContent(
        uiState = uiState,
        onSelectPeriod = viewModel::selectPeriod,
        modifier = modifier,
    )
}

@Composable
internal fun InsightsScreenContent(
    uiState: InsightsUiState,
    onSelectPeriod: (InsightsPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    var chartRevealed by remember(uiState.selectedPeriod) { mutableStateOf(reducedMotion) }
    LaunchedEffect(uiState.selectedPeriod, reducedMotion) {
        chartRevealed = true
    }
    val animationProgress by animateFloatAsState(
        targetValue = if (chartRevealed) 1f else 0f,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 0)
        } else {
            tween(durationMillis = 420, easing = FastOutSlowInEasing)
        },
        label = "insightsChartReveal",
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "period_selector") {
            PeriodSelectorHeader(
                selectedPeriod = uiState.selectedPeriod,
                onSelectPeriod = onSelectPeriod,
            )
        }

        if (uiState.spendingAlerts.isNotEmpty() || uiState.hasAnyData) {
            item(key = "spending_alerts") {
                SpendingAlertsCard(alerts = uiState.spendingAlerts)
            }
        }

        item(key = "monthly_cashflow") {
            MonthlyCashflowCard(
                uiState = uiState,
                animationProgress = animationProgress,
            )
        }

        item(key = "category_breakdown") {
            CategoryBreakdownCard(
                categories = uiState.categoryBreakdown,
                totalMinor = uiState.totalCategorizedExpenseMinor,
                animationProgress = animationProgress,
            )
        }

        item(key = "top_merchants") {
            TopMerchantsCard(
                merchants = uiState.topMerchants,
                animationProgress = animationProgress,
            )
        }

        item(key = "recurring_items") {
            RecurringItemsCard(
                items = uiState.recurringItems,
                estimatedMonthlyMinor = uiState.estimatedMonthlyRecurringMinor,
            )
        }

        item(key = "credit_utilization") {
            CreditUtilizationCard(
                items = uiState.creditUtilization,
                totalOutstandingMinor = uiState.totalCreditOutstandingMinor,
                totalLimitMinor = uiState.totalCreditLimitMinor,
                overallPercent = uiState.overallUtilizationPercent,
                overallStatus = uiState.overallUtilizationStatus,
                animationProgress = animationProgress,
            )
        }

        item(key = "interest_income") {
            InterestIncomeCard(
                points = uiState.interestIncome,
                totalInterestMinor = uiState.totalInterestIncomeMinor,
                animationProgress = animationProgress,
            )
        }
    }
}

@Composable
private fun PeriodSelectorHeader(
    selectedPeriod: InsightsPeriod,
    onSelectPeriod: (InsightsPeriod) -> Unit,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "Financial Overview",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Calculated on your phone",
                style = MaterialTheme.typography.bodySmall,
                color = extendedColors.mutedText,
            )
        }

        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InsightsPeriod.entries.forEach { period ->
                    val isSelected = period == selectedPeriod
                    val bgColor = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Transparent
                    }
                    val textColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        extendedColors.mutedText
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(bgColor)
                            .clickable(
                                role = Role.Tab,
                                onClick = { onSelectPeriod(period) },
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = period.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = textColor,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpendingAlertsCard(
    alerts: List<SpendingAlertItem>,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Spending Alerts",
        subtitle = "Last 30 days vs. prior 30 days",
        icon = if (alerts.isNotEmpty()) Icons.Rounded.Warning else Icons.Outlined.Info,
        iconTint = if (alerts.isNotEmpty()) extendedColors.warning else MaterialTheme.colorScheme.primary,
    ) {
        if (alerts.isEmpty()) {
            Text(
                text = "No unusual spending spikes detected across your categories.",
                style = MaterialTheme.typography.bodyMedium,
                color = extendedColors.mutedText,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                alerts.forEach { alert ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, extendedColors.warning.copy(alpha = 0.35f)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = alert.categoryName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                StatusPill(
                                    label = "+${alert.percentChange.roundToInt()}%",
                                    containerColor = extendedColors.warning.copy(alpha = 0.16f),
                                    contentColor = extendedColors.warning,
                                )
                            }
                            Text(
                                text = alert.explanation,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Now: ${formatInrMinor(alert.currentPeriodMinor)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Prior: ${formatInrMinor(alert.previousPeriodMinor)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extendedColors.mutedText,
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
private fun MonthlyCashflowCard(
    uiState: InsightsUiState,
    animationProgress: Float,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Income vs. Expenses",
        subtitle = "${uiState.selectedPeriod.monthsCount}-month net cashflow",
        icon = Icons.Rounded.BarChart,
    ) {
        if (uiState.monthlyCashflow.isEmpty()) {
            InsightsEmptyHint(
                text = "Record income or expense transactions to compare monthly cashflow.",
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CashflowKpiTile(
                        label = "Income",
                        value = formatInrMinor(uiState.totalIncomeMinor),
                        valueColor = extendedColors.income,
                        modifier = Modifier.weight(1f),
                    )
                    CashflowKpiTile(
                        label = "Expenses",
                        value = formatInrMinor(uiState.totalExpenseMinor),
                        valueColor = extendedColors.expense,
                        modifier = Modifier.weight(1f),
                    )
                    val savingsText = uiState.savingsRatePercent?.let {
                        "${it.roundToInt()}%"
                    } ?: "—"
                    CashflowKpiTile(
                        label = "Savings",
                        value = savingsText,
                        valueColor = if (uiState.netSavingsMinor >= 0L) {
                            extendedColors.income
                        } else {
                            extendedColors.expense
                        },
                        modifier = Modifier.weight(0.85f),
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChartLegendDot(label = "Income", color = extendedColors.income)
                    ChartLegendDot(label = "Expenses", color = extendedColors.expense)
                }

                MonthlyCashflowBarChart(
                    points = uiState.monthlyCashflow,
                    incomeColor = extendedColors.income,
                    expenseColor = extendedColors.expense,
                    gridColor = extendedColors.divider,
                    animationProgress = animationProgress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    uiState.monthlyCashflow.forEach { point ->
                        Text(
                            text = point.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = extendedColors.mutedText,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CashflowKpiTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MoneflectThemeTokens.extendedColors.mutedText,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = valueColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MonthlyCashflowBarChart(
    points: List<MonthlyCashflowPoint>,
    incomeColor: Color,
    expenseColor: Color,
    gridColor: Color,
    animationProgress: Float,
    modifier: Modifier = Modifier,
) {
    val maxValue = remember(points) {
        points.maxOfOrNull { maxOf(it.incomeMinor, it.expenseMinor) }?.coerceAtLeast(1L) ?: 1L
    }

    Canvas(modifier = modifier) {
        val chartTop = 8.dp.toPx()
        val chartBottom = size.height - 4.dp.toPx()
        val chartHeight = (chartBottom - chartTop).coerceAtLeast(1f)

        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()), 0f)
        val gridLevels = 3
        for (i in 0..gridLevels) {
            val y = chartTop + (chartHeight / gridLevels) * i
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = if (i == gridLevels) null else dashEffect,
            )
        }

        if (points.isEmpty()) return@Canvas

        val groupWidth = size.width / points.size.toFloat()
        val barGap = 4.dp.toPx()
        val maxBarWidth = 18.dp.toPx()
        val barWidth = ((groupWidth * 0.62f - barGap) / 2f).coerceIn(6.dp.toPx(), maxBarWidth)
        val cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())

        points.forEachIndexed { index, point ->
            val groupCenter = groupWidth * index + groupWidth / 2f
            val incomeHeight =
                (point.incomeMinor.toFloat() / maxValue.toFloat()) * chartHeight * animationProgress
            val expenseHeight =
                (point.expenseMinor.toFloat() / maxValue.toFloat()) * chartHeight * animationProgress

            val incomeLeft = groupCenter - barWidth - (barGap / 2f)
            val expenseLeft = groupCenter + (barGap / 2f)

            if (incomeHeight > 0.5f) {
                drawRoundRect(
                    color = incomeColor,
                    topLeft = Offset(incomeLeft, chartBottom - incomeHeight),
                    size = Size(barWidth, incomeHeight),
                    cornerRadius = cornerRadius,
                )
            }
            if (expenseHeight > 0.5f) {
                drawRoundRect(
                    color = expenseColor,
                    topLeft = Offset(expenseLeft, chartBottom - expenseHeight),
                    size = Size(barWidth, expenseHeight),
                    cornerRadius = cornerRadius,
                )
            }
        }
    }
}

@Composable
private fun CategoryBreakdownCard(
    categories: List<CategoryBreakdownItem>,
    totalMinor: Long,
    animationProgress: Float,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Category Breakdown",
        subtitle = if (totalMinor > 0L) "Total ${formatInrMinor(totalMinor)}" else "Net expenses by category",
        icon = Icons.Rounded.Category,
    ) {
        if (categories.isEmpty()) {
            InsightsEmptyHint(text = "No categorized expenses recorded in this period.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val palette = listOf(
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.secondary,
                    MaterialTheme.colorScheme.tertiary,
                    Color(0xFF4F8A6E),
                    Color(0xFFD4894A),
                    Color(0xFF6B7BA8),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Canvas(modifier = Modifier.size(92.dp)) {
                        val strokeWidth = 18.dp.toPx()
                        var startAngle = -90f
                        categories.take(6).forEachIndexed { idx, item ->
                            val sweep = (item.sharePercent / 100f) * 360f * animationProgress
                            if (sweep > 0f) {
                                drawArc(
                                    color = palette[idx % palette.size],
                                    startAngle = startAngle,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeWidth),
                                )
                                startAngle += sweep
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        categories.take(4).forEachIndexed { idx, item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(palette[idx % palette.size]),
                                )
                                Text(
                                    text = "${item.categoryName} (${item.sharePercent.roundToInt()}%)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                categories.forEachIndexed { index, item ->
                    val barFraction = ((item.sharePercent / 100f) * animationProgress).coerceIn(0f, 1f)
                    val barColor = palette[index % palette.size]
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.categoryName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${item.transactionCount} txn · ${item.sharePercent.roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extendedColors.mutedText,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatInrMinor(item.amountMinor),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        ProportionBar(
                            fraction = barFraction,
                            fillColor = barColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopMerchantsCard(
    merchants: List<MerchantSpendItem>,
    animationProgress: Float,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Top Merchants",
        subtitle = "Highest net spend destinations",
        icon = Icons.Rounded.Storefront,
    ) {
        if (merchants.isEmpty()) {
            InsightsEmptyHint(text = "Merchant spending will appear once expenses are added.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                merchants.forEachIndexed { index, merchant ->
                    if (index > 0) {
                        HorizontalDivider(color = extendedColors.divider)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = merchant.merchantName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${merchant.transactionCount} txn · Last ${formatShortDate(merchant.lastTransactionDate)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extendedColors.mutedText,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatInrMinor(merchant.amountMinor),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        ProportionBar(
                            fraction = ((merchant.sharePercent / 100f) * animationProgress).coerceIn(0f, 1f),
                            fillColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecurringItemsCard(
    items: List<RecurringSpendItem>,
    estimatedMonthlyMinor: Long,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Recurring Items",
        subtitle = if (items.isNotEmpty()) {
            "Avg. total ${formatInrMinor(estimatedMonthlyMinor)}"
        } else {
            "Flagged or repeated charges"
        },
        icon = Icons.Rounded.Repeat,
    ) {
        if (items.isEmpty()) {
            InsightsEmptyHint(text = "Repeated subscriptions or bills will be detected automatically.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(color = extendedColors.divider)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.merchantName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${item.occurrenceCount}× seen · Last ${formatShortDate(item.lastTransactionDate)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = extendedColors.mutedText,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = formatInrMinor(item.averageAmountMinor),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "avg",
                                style = MaterialTheme.typography.labelSmall,
                                color = extendedColors.mutedText,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditUtilizationCard(
    items: List<CreditUtilizationItem>,
    totalOutstandingMinor: Long,
    totalLimitMinor: Long,
    overallPercent: Double,
    overallStatus: UtilizationStatus,
    animationProgress: Float,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Credit Utilization",
        subtitle = "Target under 30% for healthy credit",
        icon = Icons.Rounded.CreditCard,
        trailing = {
            if (items.isNotEmpty()) {
                val statusColor = utilizationColor(overallStatus)
                StatusPill(
                    label = "${overallPercent.roundToInt()}% · ${overallStatus.label}",
                    containerColor = statusColor.copy(alpha = 0.14f),
                    contentColor = statusColor,
                )
            }
        },
    ) {
        if (items.isEmpty()) {
            InsightsEmptyHint(text = "Add a credit card in Accounts to track utilization trends.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "${formatInrMinor(totalOutstandingMinor)} used of ${formatInrMinor(totalLimitMinor)} total limit",
                    style = MaterialTheme.typography.bodySmall,
                    color = extendedColors.mutedText,
                )

                items.forEachIndexed { index, card ->
                    if (index > 0) {
                        HorizontalDivider(color = extendedColors.divider)
                    }
                    val cardColor = utilizationColor(card.status)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = card.nickname,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${card.utilizationPercent.roundToInt()}%",
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                color = cardColor,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        UtilizationBarWithThreshold(
                            fraction = ((card.utilizationPercent / 100.0).toFloat() * animationProgress)
                                .coerceIn(0f, 1f),
                            fillColor = cardColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            thresholdColor = extendedColors.mutedText.copy(alpha = 0.55f),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Outstanding: ${formatInrMinor(card.currentOutstandingMinor)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = extendedColors.mutedText,
                            )
                            Text(
                                text = "Limit: ${formatInrMinor(card.creditLimitMinor)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = extendedColors.mutedText,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UtilizationBarWithThreshold(
    fraction: Float,
    fillColor: Color,
    trackColor: Color,
    thresholdColor: Color,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp),
    ) {
        val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
        val fillWidth = (size.width * fraction).coerceIn(0f, size.width)
        if (fillWidth > 0.5f) {
            drawRoundRect(
                color = fillColor,
                topLeft = Offset.Zero,
                size = Size(fillWidth, size.height),
                cornerRadius = corner,
            )
        }
        val thresholdX = size.width * 0.30f
        drawLine(
            color = thresholdColor,
            start = Offset(thresholdX, 0f),
            end = Offset(thresholdX, size.height),
            strokeWidth = 1.5.dp.toPx(),
        )
    }
}

@Composable
private fun InterestIncomeCard(
    points: List<InterestIncomePoint>,
    totalInterestMinor: Long,
    animationProgress: Float,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    InsightsSectionCard(
        title = "Interest Income",
        subtitle = "Fixed deposit interest earned",
        icon = Icons.Rounded.Savings,
        iconTint = extendedColors.income,
    ) {
        if (points.isEmpty()) {
            InsightsEmptyHint(text = "No FD interest income recorded in this period.")
        } else {
            val maxPoint = remember(points) {
                points.maxOfOrNull { it.interestMinor }?.coerceAtLeast(1L) ?: 1L
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = formatInrMinor(totalInterestMinor),
                    style = MaterialTheme.typography.headlineMedium,
                    color = extendedColors.income,
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    points.forEach { point ->
                        val fraction = ((point.interestMinor.toFloat() / maxPoint.toFloat()) * animationProgress)
                            .coerceIn(0f, 1f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = point.shortLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = extendedColors.mutedText,
                                modifier = Modifier.width(34.dp),
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                ProportionBar(
                                    fraction = fraction,
                                    fillColor = extendedColors.income,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                )
                            }
                            Text(
                                text = formatInrMinor(point.interestMinor),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val extendedColors = MoneflectThemeTokens.extendedColors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extendedColors.divider),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(iconTint.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = extendedColors.mutedText,
                        )
                    }
                }
                if (trailing != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    trailing()
                }
            }
            content()
        }
    }
}

@Composable
private fun ProportionBar(
    fraction: Float,
    fillColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp),
    ) {
        val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
        val fillWidth = (size.width * fraction).coerceIn(0f, size.width)
        if (fillWidth > 0.5f) {
            drawRoundRect(
                color = fillColor,
                topLeft = Offset.Zero,
                size = Size(fillWidth, size.height),
                cornerRadius = corner,
            )
        }
    }
}

@Composable
private fun ChartLegendDot(
    label: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MoneflectThemeTokens.extendedColors.mutedText,
        )
    }
}

@Composable
private fun StatusPill(
    label: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun InsightsEmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MoneflectThemeTokens.extendedColors.mutedText,
    )
}

@Composable
private fun utilizationColor(status: UtilizationStatus): Color {
    val extendedColors = MoneflectThemeTokens.extendedColors
    return when (status) {
        UtilizationStatus.HEALTHY -> extendedColors.income
        UtilizationStatus.MODERATE -> extendedColors.warning
        UtilizationStatus.HIGH -> extendedColors.expense
    }
}

private val SHORT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun formatShortDate(epochMillis: Long): String = try {
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(SHORT_DATE_FORMATTER)
} catch (_: Throwable) {
    "—"
}

internal fun formatInrMinor(minorUnits: Long): String {
    val negative = minorUnits < 0L
    val absMinor = abs(minorUnits)
    val major = absMinor / 100L
    val paise = absMinor % 100L
    val formattedMajor = formatIndianGrouping(major)
    val prefix = if (negative) "-₹" else "₹"
    return if (paise == 0L) {
        "$prefix$formattedMajor"
    } else {
        "$prefix$formattedMajor.${paise.toString().padStart(2, '0')}"
    }
}

private fun formatIndianGrouping(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    val lastThree = digits.takeLast(3)
    val rest = digits.dropLast(3)
    val groupedRest = buildString {
        var idx = rest.length
        val parts = mutableListOf<String>()
        while (idx > 0) {
            val start = (idx - 2).coerceAtLeast(0)
            parts.add(rest.substring(start, idx))
            idx = start
        }
        append(parts.asReversed().joinToString(","))
    }
    return "$groupedRest,$lastThree"
}
