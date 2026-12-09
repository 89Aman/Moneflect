package com.moneflect.part2.connectors.notifications

import com.moneflect.part2.connectors.security.SensitiveContentGuard
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.FinancialEventProcessor

/**
 * Banking-app notification processor backing Android's `NotificationListenerService`.
 *
 * Enforces:
 * 1. Source must be enabled and [PermissionStatus.GRANTED].
 * 2. Strict filtering by user-selected banking/payment package allowlist.
 * 3. Immediate discard of unrelated notifications without persistence.
 * 4. Strict OTP / PIN / CVV / password / auth-code rejection before any persistence.
 */
class BankingNotificationProcessor(
    private val sourceSyncStateRepository: SourceSyncStateRepository,
    private val eventProcessor: FinancialEventProcessor,
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
) {
    suspend fun onNotificationPosted(notification: IncomingNotification): NotificationProcessResult {
        val state = sourceSyncStateRepository.get(SourceType.NOTIFICATION)
        if (state == null || !state.isEnabled) {
            return NotificationProcessResult.Discarded(
                reason = NotificationDiscardReason.SOURCE_DISABLED,
                detail = "Notification source is disabled",
            )
        }
        if (state.permissionStatus != PermissionStatus.GRANTED) {
            return NotificationProcessResult.Discarded(
                reason = NotificationDiscardReason.PERMISSION_NOT_GRANTED,
                detail = "NotificationListenerService permission is not granted",
            )
        }
        if (notification.packageName !in state.allowedPackageNames) {
            return NotificationProcessResult.Discarded(
                reason = NotificationDiscardReason.PACKAGE_NOT_ALLOWLISTED,
                detail = "Package ${notification.packageName} is not in the user-selected allowlist",
            )
        }

        val combinedBody = listOfNotNull(notification.title, notification.text, notification.subText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")

        if (combinedBody.isEmpty()) {
            return NotificationProcessResult.Discarded(
                reason = NotificationDiscardReason.EMPTY_CONTENT,
                detail = "Notification contains no readable text",
            )
        }

        if (SensitiveContentGuard.containsSensitiveAuthContent(
                notification.title,
                notification.text,
                notification.subText,
            )
        ) {
            return NotificationProcessResult.Discarded(
                reason = NotificationDiscardReason.SENSITIVE_AUTH_CONTENT,
                detail = "Sensitive OTP/PIN/auth code rejected before persistence",
            )
        }

        if (!isFinanciallyRelevant(combinedBody)) {
            return NotificationProcessResult.Discarded(
                reason = NotificationDiscardReason.NON_FINANCIAL_CONTENT,
                detail = "Notification does not contain a financial transaction signal",
            )
        }

        val rawEvent = RawFinancialEvent(
            eventId = "notif:${notification.packageName}:${notification.notificationId}",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = notification.notificationId,
            sourceOrigin = notification.packageName,
            subjectOrTitle = notification.title,
            rawText = combinedBody,
            receivedAtEpochMillis = notification.postedAtEpochMillis,
            metadata = mapOf("packageName" to notification.packageName),
        )

        val outcome = eventProcessor.process(rawEvent)
        sourceSyncStateRepository.upsert(
            state.copy(
                lastSyncAtEpochMillis = clock.nowEpochMillis(),
                status = SyncStatus.SUCCEEDED,
                lastError = null,
            ),
        )
        return NotificationProcessResult.Processed(outcome)
    }

    private fun isFinanciallyRelevant(text: String): Boolean {
        val hasTransactionVerb = FINANCIAL_VERB_REGEX.containsMatchIn(text)
        val hasAmount = CURRENCY_AMOUNT_REGEX.containsMatchIn(text)
        return hasTransactionVerb && hasAmount
    }

    companion object {
        private val FINANCIAL_VERB_REGEX = Regex(
            """\b(?:debited|credited|spent|paid|received|transferred|withdrawn|sent|payment|upi|neft|imps|rtgs|card|refund|emi|bill)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val CURRENCY_AMOUNT_REGEX = Regex(
            """(?:rs\.?|inr|₹|usd|\$)\s*\d[\d,]*(?:\.\d{1,2})?""",
            RegexOption.IGNORE_CASE,
        )
    }
}
