package com.moneflect.part2.connectors.notifications

import com.moneflect.part2.contracts.service.ProcessingOutcome
import kotlinx.serialization.Serializable

/**
 * Ephemeral notification payload received from Android's `NotificationListenerService`.
 * Never persisted directly; filtered by package allowlist and sensitive-content guard first.
 */
@Serializable
data class IncomingNotification(
    val notificationId: String,
    val packageName: String,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val postedAtEpochMillis: Long,
) {
    init {
        require(notificationId.isNotBlank()) { "notificationId must not be blank" }
        require(packageName.isNotBlank()) { "packageName must not be blank" }
    }
}

/**
 * Reason a notification was immediately discarded without persistence.
 */
@Serializable
enum class NotificationDiscardReason {
    SOURCE_DISABLED,
    PERMISSION_NOT_GRANTED,
    PACKAGE_NOT_ALLOWLISTED,
    EMPTY_CONTENT,
    SENSITIVE_AUTH_CONTENT,
    NON_FINANCIAL_CONTENT,
}

/**
 * Outcome of processing a single [IncomingNotification].
 */
sealed interface NotificationProcessResult {
    data class Processed(val outcome: ProcessingOutcome) : NotificationProcessResult
    data class Discarded(
        val reason: NotificationDiscardReason,
        val detail: String,
    ) : NotificationProcessResult
}

/**
 * Curated catalog of common Indian banking and UPI app package names offered during onboarding/settings.
 */
object KnownBankingApps {
    const val HDFC_BANK = "com.snapwork.hdfc"
    const val ICICI_IMOBILE = "com.csam.icici.bank.imobile"
    const val SBI_YONO = "com.sbi.lotusintouch"
    const val AXIS_MOBILE = "com.axis.mobile"
    const val KOTAK_BANK = "com.msf.kbank.mobile"
    const val GOOGLE_PAY = "com.google.android.apps.nbu.paisa.user"
    const val PHONEPE = "com.phonepe.app"
    const val PAYTM = "net.one97.paytm"
    const val CRED = "com.dreamplug.androidapp"
    const val BHIM_UPI = "in.org.npci.upiapp"

    val defaultCatalog: Map<String, String> = mapOf(
        HDFC_BANK to "HDFC Bank",
        ICICI_IMOBILE to "ICICI iMobile",
        SBI_YONO to "SBI YONO",
        AXIS_MOBILE to "Axis Mobile",
        KOTAK_BANK to "Kotak811 / Mobile Banking",
        GOOGLE_PAY to "Google Pay",
        PHONEPE to "PhonePe",
        PAYTM to "Paytm",
        CRED to "CRED",
        BHIM_UPI to "BHIM UPI",
    )
}
