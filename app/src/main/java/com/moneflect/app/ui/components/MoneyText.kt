package com.moneflect.app.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import kotlin.math.abs

enum class MoneyTone {
    NEUTRAL,
    INCOME,
    EXPENSE,
    WARNING,
    MUTED,
}

@Composable
fun MoneyText(
    amountMinor: Long,
    modifier: Modifier = Modifier,
    currency: String = "INR",
    tone: MoneyTone = MoneyTone.NEUTRAL,
    showSign: Boolean = false,
    hideZeroDecimals: Boolean = false,
    style: TextStyle = LocalTextStyle.current,
    colorOverride: Color? = null,
    maxLines: Int = 1,
) {
    val extended = MoneflectThemeTokens.extendedColors
    val resolvedColor = colorOverride ?: when (tone) {
        MoneyTone.NEUTRAL -> MaterialTheme.colorScheme.onSurface
        MoneyTone.INCOME -> extended.income
        MoneyTone.EXPENSE -> extended.expense
        MoneyTone.WARNING -> extended.warning
        MoneyTone.MUTED -> extended.mutedText
    }
    val formatted = formatMoneyMinor(
        amountMinor = amountMinor,
        currency = currency,
        showSign = showSign,
        hideZeroDecimals = hideZeroDecimals,
    )
    Text(
        text = formatted,
        modifier = modifier,
        color = resolvedColor,
        style = style.copy(fontFeatureSettings = "tnum"),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

fun formatMoneyMinor(
    amountMinor: Long,
    currency: String = "INR",
    showSign: Boolean = false,
    hideZeroDecimals: Boolean = false,
): String {
    val isNegative = amountMinor < 0L
    val absMinor = if (amountMinor == Long.MIN_VALUE) Long.MAX_VALUE else abs(amountMinor)
    val major = absMinor / 100L
    val minor = absMinor % 100L

    val symbol = currencySymbol(currency)
    val groupedMajor = if (currency.equals("INR", ignoreCase = true)) {
        formatIndianGrouping(major)
    } else {
        formatStandardGrouping(major)
    }

    val decimalPart = if (hideZeroDecimals && minor == 0L) {
        ""
    } else {
        ".${minor.toString().padStart(2, '0')}"
    }

    val prefix = when {
        isNegative -> "-"
        showSign && amountMinor > 0L -> "+"
        else -> ""
    }
    return "$prefix$symbol$groupedMajor$decimalPart"
}

private fun currencySymbol(currency: String): String = when (currency.uppercase()) {
    "INR" -> "₹"
    "USD" -> "$"
    "EUR" -> "€"
    "GBP" -> "£"
    else -> "$currency "
}

private fun formatIndianGrouping(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    val lastThree = digits.takeLast(3)
    val remaining = digits.dropLast(3)
    val grouped = StringBuilder()
    var count = 0
    for (i in remaining.length - 1 downTo 0) {
        grouped.append(remaining[i])
        count++
        if (count == 2 && i != 0) {
            grouped.append(',')
            count = 0
        }
    }
    return "${grouped.reverse()},$lastThree"
}

private fun formatStandardGrouping(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    val grouped = StringBuilder()
    var count = 0
    for (i in digits.length - 1 downTo 0) {
        grouped.append(digits[i])
        count++
        if (count == 3 && i != 0) {
            grouped.append(',')
            count = 0
        }
    }
    return grouped.reverse().toString()
}
