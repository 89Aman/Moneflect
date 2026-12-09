package com.moneflect.backup.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacySafeCrashReporterTest {

    @Test
    fun `scrubber strips currency amounts account numbers OTPs tokens keys and message bodies`() {
        val sensitiveInput = """
            Failed parsing sms=Your A/c XX4829 debited for ₹12,450.50 at Swiggy
            OTP is 482910 for card 4111222233334444
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abc123def456
            recovery_secret=my-super-secret-passphrase dek=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
            amount Rs. 999.00 INR 5000 $42.50
        """.trimIndent()

        val scrubbed = CrashLogScrubber.scrub(sensitiveInput)

        assertFalse("Should not contain rupee amount", scrubbed.contains("12,450.50"))
        assertFalse("Should not contain Rs amount", scrubbed.contains("999.00"))
        assertFalse("Should not contain INR amount", scrubbed.contains("5000"))
        assertFalse("Should not contain USD amount", scrubbed.contains("42.50"))
        assertFalse("Should not contain account suffix", scrubbed.contains("XX4829"))
        assertFalse("Should not contain card number", scrubbed.contains("4111222233334444"))
        assertFalse("Should not contain OTP", scrubbed.contains("482910"))
        assertFalse("Should not contain JWT", scrubbed.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse("Should not contain recovery secret", scrubbed.contains("my-super-secret-passphrase"))
        assertFalse("Should not contain raw DEK hex", scrubbed.contains("0123456789abcdef"))
        assertFalse("Should not contain SMS merchant body", scrubbed.contains("Swiggy"))
        assertTrue("Should preserve redaction markers", scrubbed.contains("[REDACTED_"))
    }

    @Test
    fun `sanitizeThrowable scrubs both outer exception and cause messages`() {
        val cause = IllegalStateException("body=Debit of ₹3,200.00 OTP 918273 token=secretTokenValue12345")
        val outer = RuntimeException("Sync failed for A/c 9876543210 with key=abcdef0123456789abcdef0123456789", cause)

        val sanitized = CrashLogScrubber.sanitizeThrowable(outer)

        val outerMessage = sanitized.message.orEmpty()
        val causeMessage = sanitized.cause?.message.orEmpty()

        assertFalse(outerMessage.contains("9876543210"))
        assertFalse(outerMessage.contains("abcdef0123456789"))
        assertFalse(causeMessage.contains("3,200.00"))
        assertFalse(causeMessage.contains("918273"))
        assertFalse(causeMessage.contains("secretTokenValue12345"))
    }
}
