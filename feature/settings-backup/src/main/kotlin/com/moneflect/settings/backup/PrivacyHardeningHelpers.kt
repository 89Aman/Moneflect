package com.moneflect.settings.backup

import android.content.Context
import android.view.Window
import android.view.WindowManager
import androidx.core.app.NotificationCompat

enum class MaskedNotificationCategory {
    TRANSACTION,
    BACKUP_STATUS,
    REMINDER,
}

data class MaskedNotificationContent(
    val publicTitle: String,
    val publicText: String,
    val visibility: Int = NotificationCompat.VISIBILITY_PRIVATE,
)

/**
 * Testable abstraction over Android [Window] flag operations so FLAG_SECURE toggling
 * can be verified in JVM unit tests without Robolectric.
 */
interface WindowFlagController {
    fun addFlags(flags: Int)
    fun clearFlags(flags: Int)
    fun hasFlag(flag: Int): Boolean
}

class AndroidWindowFlagController(
    private val window: Window,
) : WindowFlagController {
    override fun addFlags(flags: Int) {
        window.addFlags(flags)
    }

    override fun clearFlags(flags: Int) {
        window.clearFlags(flags)
    }

    override fun hasFlag(flag: Int): Boolean {
        return (window.attributes.flags and flag) != 0
    }
}

/**
 * Privacy hardening helpers for lock-screen notification masking and app-switcher
 * preview protection (FLAG_SECURE).
 */
object PrivacyHardeningHelpers {
    const val PUBLIC_TITLE = "Moneflect"
    const val PUBLIC_TRANSACTION_TEXT = "New financial activity"
    const val PUBLIC_BACKUP_TEXT = "Backup status updated"
    const val PUBLIC_REMINDER_TEXT = "You have a new reminder"

    // Matches currency symbols/codes, numbers/amounts, card/account masks, or merchant prepositions.
    private val SENSITIVE_AMOUNT_OR_ACCOUNT_REGEX = Regex(
        pattern = """(₹|\$|€|£|\bINR\b|\bUSD\b|\bRs\.?\b|\b\d{2,}([.,]\d{1,2})?\b|xx+\d{2,4}|\*{2,}\d{2,4})""",
        option = RegexOption.IGNORE_CASE,
    )
    private val SENSITIVE_MERCHANT_PHRASE_REGEX = Regex(
        pattern = """\b(at|to|from|paid|spent|debited|credited|upi|vpa|card|a/c|acct)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    /**
     * Returns generic, lock-screen-safe public notification metadata containing zero
     * amounts, merchants, balances, or account identifiers.
     */
    fun publicReplacementFor(
        category: MaskedNotificationCategory = MaskedNotificationCategory.TRANSACTION,
    ): MaskedNotificationContent {
        val text = when (category) {
            MaskedNotificationCategory.TRANSACTION -> PUBLIC_TRANSACTION_TEXT
            MaskedNotificationCategory.BACKUP_STATUS -> PUBLIC_BACKUP_TEXT
            MaskedNotificationCategory.REMINDER -> PUBLIC_REMINDER_TEXT
        }
        return MaskedNotificationContent(
            publicTitle = PUBLIC_TITLE,
            publicText = text,
            visibility = NotificationCompat.VISIBILITY_PRIVATE,
        )
    }

    /**
     * Ensures any public lock-screen text is strictly stripped of sensitive amounts,
     * currency markers, account digits, or merchant phrases. If sensitive content is
     * detected (or the input is blank), returns the safe generic [fallback].
     */
    fun sanitizePublicNotificationText(
        candidateText: String?,
        category: MaskedNotificationCategory = MaskedNotificationCategory.TRANSACTION,
    ): String {
        val fallback = publicReplacementFor(category).publicText
        if (candidateText.isNullOrBlank()) return fallback
        val normalized = candidateText.trim()
        if (SENSITIVE_AMOUNT_OR_ACCOUNT_REGEX.containsMatchIn(normalized)) return fallback
        if (SENSITIVE_MERCHANT_PHRASE_REGEX.containsMatchIn(normalized)) return fallback
        return fallback
    }

    /**
     * Applies [NotificationCompat.VISIBILITY_PRIVATE] and attaches a generic public
     * replacement notification so locked screens never reveal amounts or merchants.
     */
    fun applyLockScreenMasking(
        context: Context,
        builder: NotificationCompat.Builder,
        channelId: String,
        smallIconRes: Int,
        category: MaskedNotificationCategory = MaskedNotificationCategory.TRANSACTION,
    ): NotificationCompat.Builder {
        val masked = publicReplacementFor(category)
        val publicNotification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIconRes)
            .setContentTitle(masked.publicTitle)
            .setContentText(masked.publicText)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        return builder
            .setVisibility(masked.visibility)
            .setPublicVersion(publicNotification)
    }

    /**
     * Enables or disables [WindowManager.LayoutParams.FLAG_SECURE] to mask app-switcher
     * previews and block screenshots when privacy protection is enabled.
     */
    fun setAppSwitcherMasking(window: Window, enabled: Boolean) {
        setAppSwitcherMasking(AndroidWindowFlagController(window), enabled)
    }

    fun setAppSwitcherMasking(controller: WindowFlagController, enabled: Boolean) {
        if (enabled) {
            controller.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            controller.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun isAppSwitcherMasked(window: Window): Boolean {
        return isAppSwitcherMasked(AndroidWindowFlagController(window))
    }

    fun isAppSwitcherMasked(controller: WindowFlagController): Boolean {
        return controller.hasFlag(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
