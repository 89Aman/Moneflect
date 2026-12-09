package com.moneflect.part2.reconciliation

import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.reconciliation.parser.AmountParser
import com.moneflect.part2.reconciliation.parser.DeterministicParserRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class DeterministicParsersTest {

    private val registry = DeterministicParserRegistry()
    private val baseTime = 1_773_310_000_000L

    @Test
    fun `parses Indian grouped currency amounts exactly with BigDecimal`() {
        val parsed = AmountParser.extract("INR 1,25,499.75 debited")
        assertNotNull(parsed)
        assertEquals(12_549_975L, parsed!!.amountMinor)
        assertEquals(BigDecimal("125499.75"), parsed.amountMajor)
        assertEquals("INR", parsed.currency)
    }

    @Test
    fun `parses HDFC UPI debit alert`() {
        val rawText = "Rs.1,250.00 debited from HDFC Bank A/c **1234 on 12-03-2026 to VPA swiggy@axisbank (UPI Ref No 607123456789)."
        val event = RawFinancialEvent(
            eventId = "evt_hdfc_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_hdfc_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = rawText,
            receivedAtEpochMillis = baseTime,
        )

        val candidate = registry.parse(event, rawText)
        assertNotNull(candidate)
        assertEquals(125_000L, candidate!!.amountMinor)
        assertEquals("INR", candidate.currency)
        assertEquals(TransactionDirection.DEBIT, candidate.direction)
        assertEquals(TransactionType.EXPENSE, candidate.inferredType)
        assertEquals("1234", candidate.maskedAccountSuffix)
        assertEquals("607123456789", candidate.referenceId)
        assertEquals("Swiggy", candidate.merchant)
        assertEquals("hdfc_deterministic_v1", candidate.parserName)
        // Raw message body must never be stored in description.
        assertTrue(candidate.description != rawText)
    }

    @Test
    fun `parses HDFC credit card spend and bill payment`() {
        val spendText = "Thank you for using your HDFC Bank Credit Card ending 4321 for Rs 3,499.50 at AMAZON PAY INDIA on 12-03-2026 14:22:10. Ref No: TXN987654."
        val spendEvent = RawFinancialEvent(
            eventId = "evt_hdfc_cc_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_hdfc_cc_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = spendText,
            receivedAtEpochMillis = baseTime,
        )

        val spend = registry.parse(spendEvent, spendText)!!
        assertEquals(349_950L, spend.amountMinor)
        assertEquals(TransactionDirection.DEBIT, spend.direction)
        assertEquals(TransactionType.CREDIT_CARD_PURCHASE, spend.inferredType)
        assertEquals("4321", spend.maskedAccountSuffix)
        assertEquals("TXN987654", spend.referenceId)
        assertEquals("AMAZON PAY INDIA", spend.merchant)

        val repayText = "Payment of Rs. 25,000.00 received towards your HDFC Bank Credit Card ending 4321 on 15-03-2026. Ref No: HDFCCC998877."
        val repayEvent = RawFinancialEvent(
            eventId = "evt_hdfc_cc_repay",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_hdfc_cc_repay",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = repayText,
            receivedAtEpochMillis = baseTime,
        )

        val repay = registry.parse(repayEvent, repayText)!!
        assertEquals(2_500_000L, repay.amountMinor)
        assertEquals(TransactionDirection.CREDIT, repay.direction)
        assertEquals(TransactionType.CREDIT_CARD_REPAYMENT, repay.inferredType)
        assertEquals("4321", repay.maskedAccountSuffix)
        assertEquals("HDFCCC998877", repay.referenceId)
    }

    @Test
    fun `parses ICICI account debit and credit card spend`() {
        val acctText = "ICICI Bank Acct XX5678 debited for Rs 540.00 on 14-Mar-26; ZOMATO credited. UPI:607298765432."
        val acctEvent = RawFinancialEvent(
            eventId = "evt_icici_1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_icici_1",
            sourceOrigin = "com.csam.icici.bank.imobile",
            rawText = acctText,
            receivedAtEpochMillis = baseTime,
        )

        val parsed = registry.parse(acctEvent, acctText)!!
        assertEquals(54_000L, parsed.amountMinor)
        assertEquals(TransactionDirection.DEBIT, parsed.direction)
        assertEquals("5678", parsed.maskedAccountSuffix)
        assertEquals("607298765432", parsed.referenceId)
        assertEquals("ZOMATO", parsed.merchant)
        assertEquals("icici_deterministic_v1", parsed.parserName)
    }

    @Test
    fun `parses SBI UPI bare-amount alert`() {
        val sbiText = "Dear UPI user A/C X3456 debited by 799.00 on date 16Mar26 trf to UBER INDIA Refno 607412345678 -SBI"
        val event = RawFinancialEvent(
            eventId = "evt_sbi_1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_sbi_1",
            sourceOrigin = "com.sbi.lotusintouch",
            rawText = sbiText,
            receivedAtEpochMillis = baseTime,
        )

        val parsed = registry.parse(event, sbiText)!!
        assertEquals(79_900L, parsed.amountMinor)
        assertEquals("INR", parsed.currency)
        assertEquals(TransactionDirection.DEBIT, parsed.direction)
        assertEquals("3456", parsed.maskedAccountSuffix)
        assertEquals("607412345678", parsed.referenceId)
        assertEquals("UBER INDIA", parsed.merchant)
        assertEquals("sbi_deterministic_v1", parsed.parserName)
    }

    @Test
    fun `parses generic UPI notification`() {
        val upiText = "Paid ₹350.00 to Blue Tokai Coffee via UPI from A/c XX5678. UTR: 607555444333."
        val event = RawFinancialEvent(
            eventId = "evt_upi_1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_upi_1",
            sourceOrigin = "com.google.android.apps.nbu.paisa.user",
            rawText = upiText,
            receivedAtEpochMillis = baseTime,
        )

        val parsed = registry.parse(event, upiText)!!
        assertEquals(35_000L, parsed.amountMinor)
        assertEquals(TransactionDirection.DEBIT, parsed.direction)
        assertEquals("5678", parsed.maskedAccountSuffix)
        assertEquals("607555444333", parsed.referenceId)
        assertEquals("Blue Tokai Coffee", parsed.merchant)
        assertEquals("upi_deterministic_v1", parsed.parserName)
    }

    @Test
    fun `parses Indian bank CSV statement row`() {
        val csvRow = "12/03/2026,UPI-SWIGGY-607123456789,607123456789,1250.00,,45230.00"
        val event = RawFinancialEvent(
            eventId = "evt_csv_1",
            sourceType = SourceType.STATEMENT_CSV,
            sourceMessageId = "csv_row_42",
            sourceOrigin = "hdfc_march_2026.csv",
            rawText = csvRow,
            receivedAtEpochMillis = baseTime,
            metadata = mapOf("maskedAccountSuffix" to "1234"),
        )

        val parsed = registry.parse(event, csvRow)!!
        assertEquals(125_000L, parsed.amountMinor)
        assertEquals(TransactionDirection.DEBIT, parsed.direction)
        assertEquals("1234", parsed.maskedAccountSuffix)
        assertEquals("607123456789", parsed.referenceId)
        assertEquals("SWIGGY", parsed.merchant)
        assertEquals("bank_csv_deterministic_v1", parsed.parserName)
    }

    @Test
    fun `parses pipe-delimited SAF CSV statement row from SafDocumentImporter`() {
        val safRow = "Date: 2026-04-01 | Narration: UPI-SWIGGY, BANGALORE | RefNo: UTR9911001 | Debit: 450.00"
        val event = RawFinancialEvent(
            eventId = "saf-csv:doc1:row:1",
            sourceType = SourceType.STATEMENT_CSV,
            sourceMessageId = "doc1:row:1",
            sourceOrigin = "hdfc_april_2026.csv",
            subjectOrTitle = "CSV Statement hdfc_april_2026.csv",
            rawText = safRow,
            receivedAtEpochMillis = baseTime,
            metadata = mapOf("fileName" to "hdfc_april_2026.csv", "rowIndex" to "1"),
        )

        val parsed = registry.parse(event, safRow, event.subjectOrTitle)
        assertNotNull(parsed)
        assertEquals(45_000L, parsed!!.amountMinor)
        assertEquals("INR", parsed.currency)
        assertEquals(TransactionDirection.DEBIT, parsed.direction)
        assertEquals("UTR9911001", parsed.referenceId)
        assertEquals("SWIGGY, BANGALORE", parsed.merchant)
        assertEquals("bank_csv_deterministic_v1", parsed.parserName)
    }
}
