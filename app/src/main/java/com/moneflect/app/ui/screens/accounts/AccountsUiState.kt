package com.moneflect.app.ui.screens.accounts

import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

enum class AccountsSection(val label: String) {
    BANK_CASH("Bank & Cash"),
    CREDIT_CARDS("Credit Cards"),
    FIXED_DEPOSITS("Fixed Deposits"),
    CIBIL("Credit Score"),
}

data class CreditCardUiModel(
    val entity: CreditCardEntity,
    val availableCreditMinor: Long,
    val utilizationPercent: Double,
)

data class FixedDepositUiModel(
    val entity: FixedDepositEntity,
    val projectedInterestMinor: Long,
    val projectedMaturityMinor: Long,
    val annualRatePercent: Double,
)

data class AccountsUiState(
    val selectedSection: AccountsSection = AccountsSection.BANK_CASH,
    val accounts: List<AccountEntity> = emptyList(),
    val totalAssetAccountsMinor: Long = 0L,
    val selectedAccountId: String? = null,
    val selectedAccountTransactions: List<TransactionEntity> = emptyList(),
    val creditCards: List<CreditCardUiModel> = emptyList(),
    val totalCardOutstandingMinor: Long = 0L,
    val totalCardLimitMinor: Long = 0L,
    val selectedCardId: String? = null,
    val selectedCardStatements: List<CardStatementEntity> = emptyList(),
    val selectedCardPayments: List<CardPaymentEntity> = emptyList(),
    val fixedDeposits: List<FixedDepositUiModel> = emptyList(),
    val totalActiveFdPrincipalMinor: Long = 0L,
    val cibilSnapshots: List<CibilSnapshotEntity> = emptyList(),
    val latestCibilSnapshot: CibilSnapshotEntity? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

internal fun formatMinorCurrency(amountMinor: Long, currency: String = "INR"): String {
    val isNegative = amountMinor < 0L
    val absMinor = abs(amountMinor)
    val major = absMinor / 100L
    val minor = absMinor % 100L
    val symbol = when (currency.uppercase(Locale.US)) {
        "INR" -> "₹"
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        else -> "$currency "
    }
    val formattedMajor = if (currency.equals("INR", ignoreCase = true)) {
        formatIndianGrouping(major)
    } else {
        DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US)).format(major)
    }
    val decimalPart = if (minor == 0L) "" else ".${minor.toString().padStart(2, '0')}"
    val sign = if (isNegative) "-" else ""
    return "$sign$symbol$formattedMajor$decimalPart"
}

private fun formatIndianGrouping(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    val lastThree = digits.takeLast(3)
    val remaining = digits.dropLast(3)
    val grouped = StringBuilder()
    var index = remaining.length
    while (index > 2) {
        grouped.insert(0, ",${remaining.substring(index - 2, index)}")
        index -= 2
    }
    grouped.insert(0, remaining.substring(0, index))
    grouped.append(',').append(lastThree)
    return grouped.toString()
}

internal fun parseMajorToMinor(raw: String): Long? {
    val cleaned = raw.trim().replace(",", "").replace("₹", "").replace("$", "")
    if (cleaned.isEmpty()) return null
    return try {
        val bd = BigDecimal(cleaned)
        bd.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
    } catch (_: Exception) {
        null
    }
}

private val shortDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US)

internal fun formatEpochDate(epochMs: Long): String {
    return Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(shortDateFormatter)
}
