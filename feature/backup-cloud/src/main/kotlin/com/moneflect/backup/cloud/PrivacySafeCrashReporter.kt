package com.moneflect.backup.cloud

import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Scrubs sensitive financial, authentication, and message-body data from diagnostic strings
 * before any log or crash report can leave the device.
 */
object CrashLogScrubber {
    private const val MAX_MESSAGE_LENGTH = 256
    private const val REDACTED_BODY = "[REDACTED_BODY]"
    private const val REDACTED_SECRET = "[REDACTED_SECRET]"
    private const val REDACTED_OTP = "[REDACTED_OTP]"
    private const val REDACTED_AMOUNT = "[REDACTED_AMOUNT]"
    private const val REDACTED_ACCOUNT = "[REDACTED_ACCOUNT]"

    private val MESSAGE_BODY_PATTERN = Regex(
        pattern = """(?i)\b(body|message|msg|sms|email|subject|snippet|payload|content|text)\s*[:=]\s*[^\n\r;]+""",
    )
    private val JWT_PATTERN = Regex(
        pattern = """\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b""",
    )
    private val BEARER_PATTERN = Regex(
        pattern = """(?i)\bbearer\s+[A-Za-z0-9._~+/=-]{8,}""",
    )
    private val SECRET_KV_PATTERN = Regex(
        pattern = """(?i)\b(token|access_token|refresh_token|id_token|api[_-]?key|secret|recovery[_-]?secret|password|passphrase|dek|key|pin|cvv|mpin|auth)\s*[:=]\s*\S+""",
    )
    private val OTP_PATTERN = Regex(
        pattern = """(?i)\b(otp|one[- ]?time[- ]?password|verification\s*code|passcode|pin|cvv)\b[^0-9\n\r]{0,16}\d{3,8}\b""",
    )
    private val CURRENCY_PREFIX_PATTERN = Regex(
        pattern = """(?i)(?:₹|rs\.?|inr|usd|eur|gbp|\$|€|£)\s*\d[\d,]*(?:\.\d{1,2})?""",
    )
    private val CURRENCY_SUFFIX_PATTERN = Regex(
        pattern = """(?i)\b\d[\d,]*(?:\.\d{1,2})?\s*(?:rs\.?|inr|usd|eur|gbp|rupees)\b""",
    )
    private val ACCOUNT_CONTEXT_PATTERN = Regex(
        pattern = """(?i)\b(?:a/c|acct|account|card|upi|iban|ifsc)\b[^a-zA-Z0-9\n\r]{0,8}[A-Za-z0-9*X-]{4,}""",
    )
    private val LONG_HEX_OR_BASE64_KEY_PATTERN = Regex(
        pattern = """\b(?:[0-9a-fA-F]{32,}|[A-Za-z0-9+/=_-]{32,})\b""",
    )
    private val STANDALONE_DIGIT_SEQUENCE_PATTERN = Regex(
        pattern = """\b\d{4,}\b""",
    )

    fun scrub(input: String?): String {
        if (input.isNullOrBlank()) return ""
        var sanitized = input
        sanitized = MESSAGE_BODY_PATTERN.replace(sanitized) { match ->
            val key = match.groupValues[1]
            "$key=$REDACTED_BODY"
        }
        sanitized = JWT_PATTERN.replace(sanitized, REDACTED_SECRET)
        sanitized = BEARER_PATTERN.replace(sanitized, "Bearer $REDACTED_SECRET")
        sanitized = SECRET_KV_PATTERN.replace(sanitized) { match ->
            val key = match.groupValues[1]
            "$key=$REDACTED_SECRET"
        }
        sanitized = OTP_PATTERN.replace(sanitized, REDACTED_OTP)
        sanitized = CURRENCY_PREFIX_PATTERN.replace(sanitized, REDACTED_AMOUNT)
        sanitized = CURRENCY_SUFFIX_PATTERN.replace(sanitized, REDACTED_AMOUNT)
        sanitized = ACCOUNT_CONTEXT_PATTERN.replace(sanitized, REDACTED_ACCOUNT)
        sanitized = LONG_HEX_OR_BASE64_KEY_PATTERN.replace(sanitized, REDACTED_SECRET)
        sanitized = STANDALONE_DIGIT_SEQUENCE_PATTERN.replace(sanitized, REDACTED_ACCOUNT)
        sanitized = sanitized.replace(Regex("""[\r\n]+"""), " ").trim()
        return if (sanitized.length > MAX_MESSAGE_LENGTH) {
            sanitized.take(MAX_MESSAGE_LENGTH) + "..."
        } else {
            sanitized
        }
    }

    fun sanitizeThrowable(throwable: Throwable): Throwable {
        val sanitizedCause = throwable.cause?.let { sanitizeThrowable(it) }
        val sanitized = SanitizedCrashException(
            originalType = throwable::class.java.name,
            sanitizedMessage = scrub(throwable.message),
            sanitizedCause = sanitizedCause,
        )
        sanitized.stackTrace = throwable.stackTrace
        return sanitized
    }
}

class SanitizedCrashException(
    val originalType: String,
    sanitizedMessage: String,
    sanitizedCause: Throwable? = null,
) : RuntimeException(
    if (sanitizedMessage.isEmpty()) originalType else "$originalType: $sanitizedMessage",
    sanitizedCause,
)

/**
 * Privacy-safe diagnostic reporting boundary.
 * Implementations MUST scrub all messages, custom key values, and exception text before dispatch.
 */
interface PrivacySafeCrashReporter {
    fun logEvent(message: String)
    fun setCustomKey(key: String, value: String)
    fun recordNonFatal(throwable: Throwable, context: String? = null)
    fun setCollectionEnabled(enabled: Boolean)
}

class FirebasePrivacySafeCrashReporter(
    private val crashlyticsProvider: () -> FirebaseCrashlytics = { FirebaseCrashlytics.getInstance() },
) : PrivacySafeCrashReporter {

    override fun logEvent(message: String) {
        val scrubbed = CrashLogScrubber.scrub(message)
        if (scrubbed.isNotEmpty()) {
            crashlyticsProvider().log(scrubbed)
        }
    }

    override fun setCustomKey(key: String, value: String) {
        val safeKey = CrashLogScrubber.scrub(key).take(64)
        val safeValue = CrashLogScrubber.scrub(value).take(128)
        if (safeKey.isNotEmpty()) {
            crashlyticsProvider().setCustomKey(safeKey, safeValue)
        }
    }

    override fun recordNonFatal(throwable: Throwable, context: String?) {
        val crashlytics = crashlyticsProvider()
        if (!context.isNullOrBlank()) {
            crashlytics.log(CrashLogScrubber.scrub(context))
        }
        crashlytics.recordException(CrashLogScrubber.sanitizeThrowable(throwable))
    }

    override fun setCollectionEnabled(enabled: Boolean) {
        crashlyticsProvider().setCrashlyticsCollectionEnabled(enabled)
    }
}

object NoOpCrashReporter : PrivacySafeCrashReporter {
    override fun logEvent(message: String) = Unit
    override fun setCustomKey(key: String, value: String) = Unit
    override fun recordNonFatal(throwable: Throwable, context: String?) = Unit
    override fun setCollectionEnabled(enabled: Boolean) = Unit
}
