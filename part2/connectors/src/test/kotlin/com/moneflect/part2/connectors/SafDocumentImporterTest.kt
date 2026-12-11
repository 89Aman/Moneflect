package com.moneflect.part2.connectors

import com.moneflect.part2.connectors.saf.PdfFlateTextExtractor
import com.moneflect.part2.connectors.saf.SafDocumentHandle
import com.moneflect.part2.connectors.saf.SafDocumentImporter
import com.moneflect.part2.connectors.saf.SafImportKind
import com.moneflect.part2.contracts.model.SourceType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class SafDocumentImporterTest {

    @Test
    fun `SAF handle rejects broad storage paths and directory tree URIs`() {
        assertThrows(IllegalArgumentException::class.java) {
            SafDocumentHandle(
                uri = "file:///storage/emulated/0/Download/statement.csv",
                displayName = "statement.csv",
                mimeType = "text/csv",
                importKind = SafImportKind.BANK_STATEMENT_CSV,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafDocumentHandle(
                uri = "/sdcard/Download/statement.pdf",
                displayName = "statement.pdf",
                mimeType = "application/pdf",
                importKind = SafImportKind.BANK_STATEMENT_PDF,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafDocumentHandle(
                uri = "content://com.android.externalstorage.documents/tree/primary:Download",
                displayName = "Download",
                mimeType = "vnd.android.document/directory",
                importKind = SafImportKind.BANK_STATEMENT_CSV,
            )
        }
    }

    @Test
    fun `imports CSV bank statement via explicit SAF InputStream and skips OTP rows`() = runTest {
        val csvContent = """
            Date,Narration,RefNo,Debit,Credit
            2026-04-01,"UPI-SWIGGY, BANGALORE",UTR9911001,450.00,
            2026-04-02,"NEFT-ACME CORP SALARY",NEFT8822002,,125000.00
            2026-04-02,"OTP 123456 verification code",OTP000,0.00,
        """.trimIndent()

        val processor = RecordingEventProcessor()
        val syncRepo = FakeSourceSyncStateRepository()
        val auditRepo = FakeAuditEventRepository()
        val clock = MutableClock(1_744_400_000_000L)

        val importer = SafDocumentImporter(
            documentOpener = { ByteArrayInputStream(csvContent.toByteArray(Charsets.UTF_8)) },
            eventProcessor = processor,
            sourceSyncStateRepository = syncRepo,
            auditEventRepository = auditRepo,
            clock = clock,
        )

        val handle = SafDocumentHandle(
            uri = "content://com.android.providers.downloads.documents/document/42",
            displayName = "hdfc_april_2026.csv",
            mimeType = "text/csv",
            importKind = SafImportKind.BANK_STATEMENT_CSV,
        )

        val result = importer.importStatement(handle)

        assertEquals(SourceType.STATEMENT_CSV, result.sourceType)
        assertEquals(3, result.totalRecordsRead)
        assertEquals(2, result.acceptedCount)
        assertEquals(1, result.discardedCount)
        assertEquals(2, processor.receivedEvents.size)
        assertTrue(processor.receivedEvents[0].rawText.contains("UPI-SWIGGY, BANGALORE"))
        assertEquals(SourceType.STATEMENT_CSV, processor.receivedEvents[0].sourceType)
        assertEquals(1_744_400_000_000L, syncRepo.get(SourceType.STATEMENT_CSV)?.lastSyncAtEpochMillis)
        assertEquals(1, auditRepo.events.size)
    }

    @Test
    fun `imports PDF bank statement transaction lines via PdfTextExtractor`() = runTest {
        val pdfText = """
            HDFC BANK ACCOUNT STATEMENT
            Account Number: XXXXXX4321
            05-04-2026  UPI/UBER INDIA/Ref 7711223344  Rs. 320.50 DR
            06-04-2026  IMPS/CREDIT CARD PAYMENT/Ref 7711223399  INR 15,000.00 DR
            06-04-2026  Your OTP is 887766 for Rs. 500.00
            Page 1 of 1
        """.trimIndent()

        val processor = RecordingEventProcessor()
        val importer = SafDocumentImporter(
            documentOpener = { ByteArrayInputStream(pdfText.toByteArray(Charsets.UTF_8)) },
            eventProcessor = processor,
            clock = MutableClock(1_744_400_500_000L),
        )

        val handle = SafDocumentHandle(
            uri = "content://com.android.providers.downloads.documents/document/99",
            displayName = "hdfc_april_2026.pdf",
            mimeType = "application/pdf",
            importKind = SafImportKind.BANK_STATEMENT_PDF,
        )

        val result = importer.importStatement(handle)

        assertEquals(SourceType.STATEMENT_PDF, result.sourceType)
        assertEquals(3, result.totalRecordsRead)
        assertEquals(2, result.acceptedCount)
        assertEquals(1, result.discardedCount)
        assertEquals(2, processor.receivedEvents.size)
        assertEquals(SourceType.STATEMENT_PDF, processor.receivedEvents[0].sourceType)
    }

    @Test
    fun `imports CIBIL PDF report into normalized CibilReportRecord`() = runTest {
        val cibilText = """
            TransUnion CIBIL Consumer Credit Information Report
            CIBIL Score: 786
            Credit Utilization: 18% across 2 credit cards
            Payment History: 100% on-time payments
            Recent Enquiries: 1 enquiry in last 12 months
        """.trimIndent()

        val syncRepo = FakeSourceSyncStateRepository()
        val auditRepo = FakeAuditEventRepository()
        val clock = MutableClock(1_744_401_000_000L)

        val importer = SafDocumentImporter(
            documentOpener = { ByteArrayInputStream(cibilText.toByteArray(Charsets.UTF_8)) },
            eventProcessor = RecordingEventProcessor(),
            sourceSyncStateRepository = syncRepo,
            auditEventRepository = auditRepo,
            clock = clock,
        )

        val handle = SafDocumentHandle(
            uri = "content://com.android.providers.downloads.documents/document/108",
            displayName = "cibil_report_apr_2026.pdf",
            mimeType = "application/pdf",
            importKind = SafImportKind.CIBIL_REPORT_PDF,
        )

        val result = importer.importCibilReport(handle)

        assertEquals(786, result.record.score)
        assertEquals("cibil_report_apr_2026.pdf", result.record.sourceFileName)
        assertEquals(1_744_401_000_000L, result.record.retrievedAtEpochMillis)
        assertEquals(3, result.record.factors.size)
        assertEquals(1_744_401_000_000L, syncRepo.get(SourceType.CIBIL_PDF)?.lastSyncAtEpochMillis)
        assertEquals("IMPORT_CIBIL_PDF", auditRepo.events.single().action)
    }

    @Test
    fun `CIBIL PDF import rejects document without valid score`() = runTest {
        val importer = SafDocumentImporter(
            documentOpener = { ByteArrayInputStream("Random PDF without score".toByteArray()) },
            eventProcessor = RecordingEventProcessor(),
        )
        val handle = SafDocumentHandle(
            uri = "content://com.android.providers.downloads.documents/document/109",
            displayName = "invalid.pdf",
            mimeType = "application/pdf",
            importKind = SafImportKind.CIBIL_REPORT_PDF,
        )

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { importer.importCibilReport(handle) }
        }
    }

    @Test
    fun `imports metadata-prefixed semicolon bank CSV with BOM and normalizes debit credit columns`() = runTest {
        val csvContent = "\uFEFF" + """
            HDFC BANK LTD - Account Statement
            Account Holder: Test User
            Account No: XXXXXX1234
            From Date: 01/04/2026
            To Date: 30/04/2026
            **************************************************
            Date;Narration;Chq./Ref.No.;Withdrawal Amt.;Deposit Amt.;Closing Balance
            --------------------------------------------------
            01/04/26;UPI-ZOMATO ORDER;UTR55001122;349.00;;14651.00
            02/04/26;NEFT-SALARY CREDIT;NEFT887766;;95000.00;109651.00
            Total;;;;;
        """.trimIndent()

        val processor = RecordingEventProcessor()
        val importer = SafDocumentImporter(
            documentOpener = { ByteArrayInputStream(csvContent.toByteArray(Charsets.UTF_8)) },
            eventProcessor = processor,
            clock = MutableClock(1_744_402_000_000L),
        )

        val handle = SafDocumentHandle(
            uri = "content://com.android.providers.downloads.documents/document/201",
            displayName = "hdfc_statement.csv",
            mimeType = "text/csv",
            importKind = SafImportKind.BANK_STATEMENT_CSV,
        )

        val result = importer.importStatement(handle)

        assertEquals(2, result.totalRecordsRead)
        assertEquals(2, result.acceptedCount)
        assertEquals(2, processor.receivedEvents.size)
        assertTrue(processor.receivedEvents[0].rawText.contains("debited Rs. 349.00"))
        assertTrue(processor.receivedEvents[0].rawText.contains("Narration: UPI-ZOMATO ORDER"))
        assertTrue(processor.receivedEvents[1].rawText.contains("credited Rs. 95000.00"))
    }

    @Test
    fun `extracts FlateDecode PDF stream text with Tj and TJ operators and escaped parens`() = runTest {
        val contentStream = """
            BT
            /F1 10 Tf
            (05-04-2026 UPI \(SWIGGY\) Ref 112233 Rs. 420.00 DR\n) Tj
            [(06-04-2026 ) -120 (NEFT/SALARY ) (INR 85,000.00 CR)] TJ
            ET
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)

        val deflater = Deflater()
        deflater.setInput(contentStream)
        deflater.finish()
        val compressedOut = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buf)
            compressedOut.write(buf, 0, count)
        }
        deflater.end()

        val pdfBytes = ByteArrayOutputStream().apply {
            write("%PDF-1.4\n1 0 obj\n<< /Length ${compressedOut.size()} /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            write(compressedOut.toByteArray())
            write("\nendstream\nendobj\n%%EOF".toByteArray(Charsets.ISO_8859_1))
        }.toByteArray()

        val extracted = PdfFlateTextExtractor.extractText(ByteArrayInputStream(pdfBytes))
        assertTrue(extracted.contains("05-04-2026 UPI (SWIGGY) Ref 112233 Rs. 420.00 DR"))
        assertTrue(extracted.contains("06-04-2026 NEFT/SALARY INR 85,000.00 CR"))

        val processor = RecordingEventProcessor()
        val importer = SafDocumentImporter(
            documentOpener = { ByteArrayInputStream(pdfBytes) },
            eventProcessor = processor,
            clock = MutableClock(1_744_403_000_000L),
        )
        val handle = SafDocumentHandle(
            uri = "content://com.android.providers.downloads.documents/document/202",
            displayName = "bank_flate.pdf",
            mimeType = "application/pdf",
            importKind = SafImportKind.BANK_STATEMENT_PDF,
        )

        val result = importer.importStatement(handle)
        assertEquals(2, result.totalRecordsRead)
        assertEquals(2, result.acceptedCount)
    }
}
