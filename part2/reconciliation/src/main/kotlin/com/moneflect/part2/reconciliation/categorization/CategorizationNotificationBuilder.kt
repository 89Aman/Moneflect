package com.moneflect.part2.reconciliation.categorization

import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import kotlinx.serialization.Serializable
import java.math.BigDecimal

@Serializable
data class QuickCategoryAction(
    val categoryId: String,
    val label: String,
)

/**
 * Privacy-safe local notification payload for outgoing payments that need categorization
 * or when "Ask me after every expense" mode is enabled.
 */
@Serializable
data class CategorizationNotificationPayload(
    val transactionId: String,
    val lockScreenTitle: String,
    val lockScreenBody: String,
    val unlockedTitle: String,
    val unlockedSummary: String,
    val quickCategoryActions: List<QuickCategoryAction>,
    val rememberMerchantActionLabel: String,
    val merchantKey: String,
    val deepLinkUri: String,
    val isPrivacySafeOnLockScreen: Boolean = true,
)

/**
 * Builds privacy-safe local categorization notification payloads (Product Plan Section 05).
 */
class CategorizationNotificationBuilder(
    private val maxQuickActions: Int = 4,
) {

    fun shouldNotify(
        transaction: NormalizedTransaction,
        askAfterEveryExpense: Boolean,
    ): Boolean {
        if (transaction.isSoftDeleted) return false
        if (!isOutgoingExpense(transaction)) return false
        if (askAfterEveryExpense) return true

        val isUnknownCategory = transaction.effectiveCategoryId == null ||
            transaction.categorizationState in setOf(
                CategorizationState.UNCATEGORIZED,
                CategorizationState.NEEDS_USER_INPUT,
            )
        return isUnknownCategory
    }

    fun buildIfNeeded(
        transaction: NormalizedTransaction,
        availableCategories: List<Category>,
        askAfterEveryExpense: Boolean,
    ): CategorizationNotificationPayload? {
        if (!shouldNotify(transaction, askAfterEveryExpense)) return null

        val formattedAmount = formatMinorAmount(transaction.amountMinor, transaction.currency)
        val accountLabel = transaction.maskedAccountSuffix?.let { " • A/c XX$it" }.orEmpty()

        val quickActions = availableCategories
            .take(maxQuickActions)
            .map { QuickCategoryAction(categoryId = it.id, label = it.name) }

        return CategorizationNotificationPayload(
            transactionId = transaction.id,
            // Lock-screen text intentionally omits merchant, amount, and account details by default.
            lockScreenTitle = "Moneflect",
            lockScreenBody = "New expense recorded — tap to categorize",
            // Minimal unlocked summary: merchant, formatted amount, and masked suffix only.
            unlockedTitle = "Categorize payment",
            unlockedSummary = "${transaction.merchant} • $formattedAmount$accountLabel",
            quickCategoryActions = quickActions,
            rememberMerchantActionLabel = REMEMBER_MERCHANT_LABEL,
            merchantKey = CategorizationEngine.normalizeMerchantKey(transaction.merchant),
            deepLinkUri = "moneflect://transaction/${transaction.id}/categorize",
            isPrivacySafeOnLockScreen = true,
        )
    }

    private fun isOutgoingExpense(transaction: NormalizedTransaction): Boolean {
        if (transaction.direction != TransactionDirection.DEBIT) return false
        return transaction.type in setOf(
            TransactionType.EXPENSE,
            TransactionType.CREDIT_CARD_PURCHASE,
            TransactionType.BANK_FEE,
            TransactionType.UNKNOWN,
        )
    }

    private fun formatMinorAmount(amountMinor: Long, currency: String): String {
        val major = BigDecimal.valueOf(amountMinor, 2).toPlainString()
        return when (currency.uppercase()) {
            "INR" -> "₹$major"
            "USD" -> "$$major"
            else -> "$currency $major"
        }
    }

    companion object {
        const val REMEMBER_MERCHANT_LABEL: String = "Remember this merchant's category"
    }
}
