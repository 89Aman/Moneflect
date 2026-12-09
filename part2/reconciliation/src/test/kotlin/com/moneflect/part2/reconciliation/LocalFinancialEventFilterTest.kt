package com.moneflect.part2.reconciliation

import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.reconciliation.filter.FilterDecision
import com.moneflect.part2.reconciliation.filter.LocalFinancialEventFilter
import com.moneflect.part2.reconciliation.filter.SensitiveDataGuard
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalFinancialEventFilterTest {

    private val filter = LocalFinancialEventFilter()

    @Test
    fun `blocks OTP, PIN, MPIN, password, CVV, and auth code messages`() {
        val sensitiveSamples = listOf(
            "482910 is your OTP for Rs. 1,500.00 transaction on HDFC Card XX4321. Do not share this OTP.",
            "Your ATM PIN for ICICI Debit Card XX5678 has been generated.",
            "Do not share your UPI PIN 4455 with anyone for Rs 500 payment.",
            "Use verification code 883920 to authorize payment of INR 2,400.",
            "Your CVV is 842 for card ending 9012.",
            "Your netbanking password was reset successfully.",
            "Enter auth code 991204 valid for 5 mins to complete Rs. 999 payment.",
            "MPIN reset request for SBI YONO account.",
        )

        sensitiveSamples.forEachIndexed { idx, sample ->
            val decision = filter.evaluate(
                RawFinancialEvent(
                    eventId = "evt_sec_$idx",
                    sourceType = SourceType.NOTIFICATION,
                    sourceMessageId = "msg_sec_$idx",
                    sourceOrigin = "com.snapwork.hdfc",
                    rawText = sample,
                    receivedAtEpochMillis = 1_773_300_000_000L,
                ),
            )
            assertInstanceOf(
                FilterDecision.Discarded::class.java,
                decision,
                "Expected sensitive sample to be discarded: $sample",
            )
        }
    }

    @Test
    fun `discards promotional, newsletter, and non-financial messages`() {
        val noiseSamples = listOf(
            "Pre-approved personal loan offer up to Rs. 5,00,000! Apply now.",
            "Weekend sale ends tonight! Flat 40% off using promo code SAVE40.",
            "Your package from Amazon has been delivered to your doorstep.",
            "New login detected on your HDFC NetBanking account from Chrome.",
            "Hey, are we still meeting for dinner at 8pm?",
        )

        noiseSamples.forEachIndexed { idx, sample ->
            val decision = filter.evaluate(
                RawFinancialEvent(
                    eventId = "evt_noise_$idx",
                    sourceType = SourceType.GMAIL,
                    sourceMessageId = "msg_noise_$idx",
                    sourceOrigin = "promo@example.com",
                    rawText = sample,
                    receivedAtEpochMillis = 1_773_300_000_000L,
                ),
            )
            assertInstanceOf(
                FilterDecision.Discarded::class.java,
                decision,
                "Expected non-financial sample to be discarded: $sample",
            )
        }
    }

    @Test
    fun `allows legitimate financial transaction alerts`() {
        val decision = filter.evaluate(
            RawFinancialEvent(
                eventId = "evt_ok_1",
                sourceType = SourceType.GMAIL,
                sourceMessageId = "gmail_1",
                sourceOrigin = "alerts@hdfcbank.net",
                subjectOrTitle = "HDFC Bank UPI Transaction Alert",
                rawText = "Rs.1,250.00 debited from HDFC Bank A/c **1234 on 12-03-2026 to VPA swiggy@axisbank (UPI Ref No 607123456789).",
                receivedAtEpochMillis = 1_773_300_000_000L,
            ),
        )

        assertInstanceOf(FilterDecision.Allowed::class.java, decision)
    }

    @Test
    fun `allows pipe-delimited SAF CSV statement rows without currency prefix`() {
        val decision = filter.evaluate(
            RawFinancialEvent(
                eventId = "saf-csv:doc1:row:1",
                sourceType = SourceType.STATEMENT_CSV,
                sourceMessageId = "doc1:row:1",
                sourceOrigin = "hdfc_april_2026.csv",
                subjectOrTitle = "CSV Statement hdfc_april_2026.csv",
                rawText = "Date: 2026-04-01 | Narration: UPI-SWIGGY, BANGALORE | RefNo: UTR9911001 | Debit: 450.00",
                receivedAtEpochMillis = 1_775_000_000_000L,
            ),
        )

        assertInstanceOf(FilterDecision.Allowed::class.java, decision)
    }

    @Test
    fun `redacts inline sensitive tokens as defense-in-depth`() {
        val redacted = SensitiveDataGuard.redact("Alert OTP: 984512 and CVV=331 and PIN is 1234")
        assertFalse(redacted.contains("984512"))
        assertFalse(redacted.contains("331"))
        assertFalse(redacted.contains("1234"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
