package com.moneflect.part2.reconciliation

import com.moneflect.part2.contracts.model.AccountDescriptor
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.ReconciliationState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.ProcessingOutcome
import com.moneflect.part2.reconciliation.categorization.CategorizationEngine
import com.moneflect.part2.reconciliation.dedup.DeduplicationEngine
import com.moneflect.part2.reconciliation.filter.LocalFinancialEventFilter
import com.moneflect.part2.reconciliation.parser.DeterministicParserRegistry
import com.moneflect.part2.reconciliation.pipeline.ReconciliationPipeline
import com.moneflect.part2.reconciliation.transfer.TransferAndCardMatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeduplicationAndTransferTest {

    private val accounts = listOf(
        AccountDescriptor(id = "acct_hdfc", name = "HDFC Savings", maskedSuffix = "1234", isCreditCard = false),
        AccountDescriptor(id = "acct_icici", name = "ICICI Savings", maskedSuffix = "5678", isCreditCard = false),
        AccountDescriptor(id = "card_hdfc", name = "HDFC Millennia", maskedSuffix = "4321", isCreditCard = true),
    )

    private fun buildPipeline(
        txRepo: InMemoryTransactionRepository = InMemoryTransactionRepository(),
        srcRepo: InMemoryTransactionSourceRepository = InMemoryTransactionSourceRepository(),
        clockMillis: Long = 1_773_310_000_000L,
    ): ReconciliationPipeline {
        val ruleRepo = InMemoryMerchantRuleRepository()
        val catRepo = InMemoryCategoryRepository()
        val auditRepo = InMemoryAuditEventRepository()
        val clock = ClockProvider { clockMillis }

        return ReconciliationPipeline(
            eventFilter = LocalFinancialEventFilter(),
            parserRegistry = DeterministicParserRegistry(),
            transferAndCardMatcher = TransferAndCardMatcher({ accounts }, txRepo),
            deduplicationEngine = DeduplicationEngine(txRepo, srcRepo),
            categorizationEngine = CategorizationEngine(txRepo, ruleRepo, catRepo, auditRepo, null, clock),
            transactionRepository = txRepo,
            transactionSourceRepository = srcRepo,
            categoryRepository = catRepo,
            clock = clock,
        )
    }

    @Test
    fun `exit gate - same payment via Gmail and banking notification merges into 1 transaction with 2 source rows`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val gmailEvent = RawFinancialEvent(
            eventId = "evt_gmail_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_msg_101",
            sourceOrigin = "alerts@hdfcbank.net",
            subjectOrTitle = "HDFC Bank UPI Debit",
            rawText = "Rs.1,250.00 debited from HDFC Bank A/c **1234 on 12-03-2026 to VPA swiggy@axisbank (UPI Ref No 607123456789).",
            receivedAtEpochMillis = 1_773_310_000_000L,
        )

        val notifEvent = RawFinancialEvent(
            eventId = "evt_notif_1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_msg_202",
            sourceOrigin = "com.google.android.apps.nbu.paisa.user",
            subjectOrTitle = "Google Pay",
            rawText = "Paid ₹1,250.00 to Swiggy via UPI from HDFC A/c XX1234. UPI Ref No: 607123456789.",
            receivedAtEpochMillis = 1_773_310_015_000L,
        )

        val first = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(gmailEvent))
        val second = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(notifEvent))

        assertFalse(first.isMerged)
        assertTrue(second.isMerged)
        assertEquals(first.transactionId, second.transactionId)

        val activeTxs = txRepo.findAllActive()
        assertEquals(1, activeTxs.size)
        assertEquals(ReconciliationState.DUPLICATE_MERGED, activeTxs.single().reconciliationState)

        val linkedSources = srcRepo.findByTransactionId(first.transactionId)
        assertEquals(2, linkedSources.size)
        assertEquals(setOf(SourceType.GMAIL, SourceType.NOTIFICATION), linkedSources.map { it.sourceType }.toSet())
    }

    @Test
    fun `merges notification without UTR with subsequent Gmail and CSV statement into 1 transaction with 3 sources`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val notifNoUtr = RawFinancialEvent(
            eventId = "evt_n1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_short_1",
            sourceOrigin = "com.snapwork.hdfc",
            rawText = "Rs. 450.00 debited from HDFC Bank A/c XX1234 at Blue Tokai on 12-03-2026 10:00:00.",
            receivedAtEpochMillis = 1_773_290_000_000L,
        )
        val gmailWithUtr = RawFinancialEvent(
            eventId = "evt_g1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_detail_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.450.00 debited from HDFC Bank A/c **1234 at Blue Tokai on 12-03-2026 10:01:00. UPI Ref No 607999888777.",
            receivedAtEpochMillis = 1_773_290_060_000L,
        )
        val csvRow = RawFinancialEvent(
            eventId = "evt_c1",
            sourceType = SourceType.STATEMENT_CSV,
            sourceMessageId = "csv_line_9",
            sourceOrigin = "hdfc_mar_2026.csv",
            rawText = "12/03/2026,UPI-BLUE TOKAI-607999888777,607999888777,450.00,,40000.00",
            receivedAtEpochMillis = 1_773_376_400_000L,
            metadata = mapOf("maskedAccountSuffix" to "1234"),
        )

        val r1 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(notifNoUtr))
        val r2 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(gmailWithUtr))
        val r3 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(csvRow))

        assertEquals(r1.transactionId, r2.transactionId)
        assertEquals(r1.transactionId, r3.transactionId)
        assertEquals(1, txRepo.findAllActive().size)
        assertEquals("607999888777", txRepo.findById(r1.transactionId)!!.referenceId)
        assertEquals(3, srcRepo.findByTransactionId(r1.transactionId).size)
    }

    @Test
    fun `does not merge blindly on amount and timestamp alone when account identity and reference are absent`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val e1 = RawFinancialEvent(
            eventId = "evt_a1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_a1",
            sourceOrigin = "com.phonepe.app",
            rawText = "Paid ₹200.00 to Chai Point via UPI.",
            receivedAtEpochMillis = 1_773_310_000_000L,
        )
        val e2 = RawFinancialEvent(
            eventId = "evt_a2",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_a2",
            sourceOrigin = "com.phonepe.app",
            rawText = "Paid ₹200.00 to Chai Point via UPI.",
            receivedAtEpochMillis = 1_773_310_060_000L,
        )

        val r1 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(e1))
        val r2 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(e2))

        assertNotEquals(r1.transactionId, r2.transactionId)
        assertEquals(2, txRepo.findAllActive().size)
    }

    @Test
    fun `detects own-account internal transfer across two accounts so it never double-counts as expense or income`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val debitFromHdfc = RawFinancialEvent(
            eventId = "evt_trf_out",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_trf_out",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.15,000.00 debited from HDFC Bank A/c **1234 on 15-03-2026 to IMPS SELF TRANSFER. Ref No IMPS607312345678.",
            receivedAtEpochMillis = 1_773_550_000_000L,
        )
        val creditToIcici = RawFinancialEvent(
            eventId = "evt_trf_in",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_trf_in",
            sourceOrigin = "alerts@icicibank.com",
            rawText = "ICICI Bank Acct XX5678 credited with Rs 15,000.00 on 15-03-2026. Ref No IMPS607312345678.",
            receivedAtEpochMillis = 1_773_550_030_000L,
        )

        val outRes = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(debitFromHdfc))
        val inRes = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(creditToIcici))

        val outTx = txRepo.findById(outRes.transactionId)!!
        val inTx = txRepo.findById(inRes.transactionId)!!

        assertEquals(TransactionType.INTERNAL_TRANSFER, outTx.type)
        assertEquals(TransactionType.INTERNAL_TRANSFER, inTx.type)
        assertEquals(ReconciliationState.TRANSFER_LINKED, outTx.reconciliationState)
        assertEquals(ReconciliationState.TRANSFER_LINKED, inTx.reconciliationState)
        assertEquals("acct_icici", outTx.counterpartyAccountId)
        assertEquals("acct_hdfc", inTx.counterpartyAccountId)
    }

    @Test
    fun `detects credit card repayment across bank debit and card credit without double-counting as expense`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val bankDebit = RawFinancialEvent(
            eventId = "evt_cc_pay_debit",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_cc_pay_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.25,000.00 debited from HDFC Bank A/c **1234 on 15-03-2026 to HDFC Credit Card Bill Payment. Ref No HDFCCC998877.",
            receivedAtEpochMillis = 1_773_560_000_000L,
        )
        val cardCredit = RawFinancialEvent(
            eventId = "evt_cc_pay_credit",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_cc_pay_2",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Payment of Rs. 25,000.00 received towards your HDFC Bank Credit Card ending 4321 on 15-03-2026. Ref No: HDFCCC998877.",
            receivedAtEpochMillis = 1_773_563_600_000L,
        )

        val debitRes = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(bankDebit))
        val creditRes = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(cardCredit))

        val debitTx = txRepo.findById(debitRes.transactionId)!!
        val creditTx = txRepo.findById(creditRes.transactionId)!!

        assertEquals(TransactionType.CREDIT_CARD_REPAYMENT, debitTx.type)
        assertEquals(TransactionType.CREDIT_CARD_REPAYMENT, creditTx.type)
        assertEquals(ReconciliationState.TRANSFER_LINKED, debitTx.reconciliationState)
        assertEquals(ReconciliationState.TRANSFER_LINKED, creditTx.reconciliationState)
        assertEquals("card_hdfc", debitTx.counterpartyAccountId)
        assertEquals("acct_hdfc", creditTx.counterpartyAccountId)
    }

    @Test
    fun `exit gate - OTP and PIN messages are discarded and never stored in ledger or sources`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val otpEvent = RawFinancialEvent(
            eventId = "evt_otp_1",
            sourceType = SourceType.NOTIFICATION,
            sourceMessageId = "notif_otp_1",
            sourceOrigin = "com.snapwork.hdfc",
            rawText = "OTP is 654321 for Rs. 2,500.00 transaction on HDFC Card XX4321. Do not share this OTP.",
            receivedAtEpochMillis = 1_773_310_000_000L,
        )

        val outcome = pipeline.process(otpEvent)
        assertInstanceOf(ProcessingOutcome.Discarded::class.java, outcome)
        assertTrue(txRepo.findAllActive().isEmpty())
        assertTrue(srcRepo.all().isEmpty())
    }

    @Test
    fun `processes and deduplicates pipe-delimited SAF CSV statement row through full pipeline`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val pipeline = buildPipeline(txRepo, srcRepo)

        val gmailEvent = RawFinancialEvent(
            eventId = "evt_gmail_saf_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_saf_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.450.00 debited from HDFC Bank A/c **1234 on 01-04-2026 to VPA swiggy@axisbank (UPI Ref No UTR9911001).",
            receivedAtEpochMillis = 1_775_000_000_000L,
        )
        val safCsvEvent = RawFinancialEvent(
            eventId = "saf-csv:doc1:row:1",
            sourceType = SourceType.STATEMENT_CSV,
            sourceMessageId = "doc1:row:1",
            sourceOrigin = "hdfc_april_2026.csv",
            subjectOrTitle = "CSV Statement hdfc_april_2026.csv",
            rawText = "Date: 2026-04-01 | Narration: UPI-SWIGGY, BANGALORE | RefNo: UTR9911001 | Debit: 450.00",
            receivedAtEpochMillis = 1_775_086_400_000L,
            metadata = mapOf("fileName" to "hdfc_april_2026.csv", "rowIndex" to "1"),
        )

        val r1 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(gmailEvent))
        val r2 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(safCsvEvent))

        assertEquals(r1.transactionId, r2.transactionId)
        assertTrue(r2.isMerged)
        assertEquals(1, txRepo.findAllActive().size)
        assertEquals(2, srcRepo.findByTransactionId(r1.transactionId).size)
    }
}
