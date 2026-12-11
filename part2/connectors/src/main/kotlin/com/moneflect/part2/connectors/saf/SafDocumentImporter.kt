package com.moneflect.part2.connectors.saf

import com.moneflect.part2.connectors.security.SensitiveContentGuard
import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CibilReportRecord
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.FinancialEventProcessor
import com.moneflect.part2.contracts.service.ProcessingOutcome
import java.io.InputStream
import java.security.MessageDigest

/**
 * Imports user-selected CSV/PDF bank statements and CIBIL PDF reports via the
 * Storage Access Framework (SAF) contract without ever requesting broad storage permissions.
 */
class SafDocumentImporter(
    private val documentOpener: SafDocumentOpener,
    private val eventProcessor: FinancialEventProcessor,
    private val pdfTextExtractor: PdfTextExtractor = PdfFlateTextExtractor,
    private val sourceSyncStateRepository: SourceSyncStateRepository? = null,
    private val auditEventRepository: AuditEventRepository? = null,
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
) {
    /**
     * Imports a user-selected CSV or PDF bank statement and emits normalized [RawFinancialEvent]s
     * to [FinancialEventProcessor].
     */
    suspend fun importStatement(handle: SafDocumentHandle): StatementImportResult {
        return when (handle.importKind) {
            SafImportKind.BANK_STATEMENT_CSV -> importCsvStatement(handle)
            SafImportKind.BANK_STATEMENT_PDF -> importPdfStatement(handle)
            SafImportKind.CIBIL_REPORT_PDF -> throw IllegalArgumentException(
                "Use importCibilReport() for CIBIL_REPORT_PDF documents",
            )
        }
    }

    /**
     * Imports a user-selected CIBIL PDF report and returns a normalized [CibilReportRecord].
     */
    suspend fun importCibilReport(handle: SafDocumentHandle): CibilImportResult {
        require(handle.importKind == SafImportKind.CIBIL_REPORT_PDF) {
            "Expected CIBIL_REPORT_PDF handle, got ${handle.importKind}"
        }

        val extractedText = documentOpener.openInputStream(handle.uri).use { stream ->
            pdfTextExtractor.extractText(stream)
        }
        val now = clock.nowEpochMillis()
        val score = parseCibilScore(extractedText)
            ?: throw IllegalArgumentException("Could not extract a valid CIBIL score (300..900) from ${handle.displayName}")
        val factors = parseCibilFactors(extractedText)

        val record = CibilReportRecord(
            score = score,
            retrievedAtEpochMillis = now,
            sourceFileName = handle.displayName,
            factors = factors,
        )

        recordSourceSync(SourceType.CIBIL_PDF, now)
        auditEventRepository?.record(
            AuditEvent(
                id = "audit:cibil:${sha256Prefix(handle.uri)}:$now",
                entityType = "cibil_snapshot",
                entityId = handle.displayName,
                action = "IMPORT_CIBIL_PDF",
                actor = "user_saf_import",
                summary = "Imported CIBIL score ${record.score} from ${handle.displayName}",
                createdAtEpochMillis = now,
            ),
        )

        return CibilImportResult(
            record = record,
            importedAtEpochMillis = now,
        )
    }

    private suspend fun importCsvStatement(handle: SafDocumentHandle): StatementImportResult {
        val lines = documentOpener.openInputStream(handle.uri).use { stream ->
            readNonBlankLines(stream)
        }
        val now = clock.nowEpochMillis()
        val docKey = sha256Prefix(handle.uri + ":" + handle.displayName)

        val headerIndex = detectHeaderRowIndex(lines)
        if (headerIndex >= lines.lastIndex) {
            recordSourceSync(SourceType.STATEMENT_CSV, now)
            return StatementImportResult(
                sourceType = SourceType.STATEMENT_CSV,
                fileName = handle.displayName,
                totalRecordsRead = 0,
                acceptedCount = 0,
                mergedCount = 0,
                needsReviewCount = 0,
                discardedCount = 0,
                importedAtEpochMillis = now,
            )
        }

        val delimiter = detectDelimiter(lines[headerIndex])
        val headers = parseCsvRow(lines[headerIndex], delimiter).map { it.trim() }
        var totalRead = 0
        var accepted = 0
        var merged = 0
        var needsReview = 0
        var discarded = 0

        for (index in (headerIndex + 1) until lines.size) {
            val rawLine = lines[index]
            if (isSeparatorLine(rawLine)) continue
            val columns = parseCsvRow(rawLine, delimiter)
            if (columns.all { it.isBlank() } || isSummaryOrTotalLine(columns)) continue
            totalRead++

            if (SensitiveContentGuard.containsSensitiveAuthContent(rawLine)) {
                discarded++
                continue
            }

            val normalizedRowText = buildNormalizedCsvRowText(headers, columns, rawLine)

            val rawEvent = RawFinancialEvent(
                eventId = "saf-csv:$docKey:row:$index",
                sourceType = SourceType.STATEMENT_CSV,
                sourceMessageId = "$docKey:row:$index",
                sourceOrigin = handle.displayName,
                subjectOrTitle = "CSV Statement ${handle.displayName}",
                rawText = normalizedRowText,
                receivedAtEpochMillis = now,
                metadata = mapOf(
                    "fileName" to handle.displayName,
                    "mimeType" to handle.mimeType,
                    "rowIndex" to index.toString(),
                ),
            )

            when (val outcome = eventProcessor.process(rawEvent)) {
                is ProcessingOutcome.Accepted -> {
                    accepted++
                    if (outcome.isMerged) merged++
                }

                is ProcessingOutcome.NeedsReview -> needsReview++
                is ProcessingOutcome.Discarded -> discarded++
            }
        }

        recordSourceSync(SourceType.STATEMENT_CSV, now)
        recordStatementAudit(SourceType.STATEMENT_CSV, handle.displayName, accepted, merged, needsReview, discarded, now)

        return StatementImportResult(
            sourceType = SourceType.STATEMENT_CSV,
            fileName = handle.displayName,
            totalRecordsRead = totalRead,
            acceptedCount = accepted,
            mergedCount = merged,
            needsReviewCount = needsReview,
            discardedCount = discarded,
            importedAtEpochMillis = now,
        )
    }

    private suspend fun importPdfStatement(handle: SafDocumentHandle): StatementImportResult {
        val text = documentOpener.openInputStream(handle.uri).use { stream ->
            pdfTextExtractor.extractText(stream)
        }
        val now = clock.nowEpochMillis()
        val docKey = sha256Prefix(handle.uri + ":" + handle.displayName)
        val candidateLines = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        var totalRead = 0
        var accepted = 0
        var merged = 0
        var needsReview = 0
        var discarded = 0

        candidateLines.forEachIndexed { index, line ->
            if (!looksLikeStatementTransactionLine(line)) return@forEachIndexed
            totalRead++

            if (SensitiveContentGuard.containsSensitiveAuthContent(line)) {
                discarded++
                return@forEachIndexed
            }

            val rawEvent = RawFinancialEvent(
                eventId = "saf-pdf:$docKey:line:$index",
                sourceType = SourceType.STATEMENT_PDF,
                sourceMessageId = "$docKey:line:$index",
                sourceOrigin = handle.displayName,
                subjectOrTitle = "PDF Statement ${handle.displayName}",
                rawText = line,
                receivedAtEpochMillis = now,
                metadata = mapOf(
                    "fileName" to handle.displayName,
                    "mimeType" to handle.mimeType,
                    "lineIndex" to index.toString(),
                ),
            )

            when (val outcome = eventProcessor.process(rawEvent)) {
                is ProcessingOutcome.Accepted -> {
                    accepted++
                    if (outcome.isMerged) merged++
                }

                is ProcessingOutcome.NeedsReview -> needsReview++
                is ProcessingOutcome.Discarded -> discarded++
            }
        }

        recordSourceSync(SourceType.STATEMENT_PDF, now)
        recordStatementAudit(SourceType.STATEMENT_PDF, handle.displayName, accepted, merged, needsReview, discarded, now)

        return StatementImportResult(
            sourceType = SourceType.STATEMENT_PDF,
            fileName = handle.displayName,
            totalRecordsRead = totalRead,
            acceptedCount = accepted,
            mergedCount = merged,
            needsReviewCount = needsReview,
            discardedCount = discarded,
            importedAtEpochMillis = now,
        )
    }

    private suspend fun recordSourceSync(sourceType: SourceType, now: Long) {
        val repo = sourceSyncStateRepository ?: return
        val existing = repo.get(sourceType)
        repo.upsert(
            (existing ?: SourceSyncState(
                sourceType = sourceType,
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
            )).copy(
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
                lastSyncAtEpochMillis = now,
                status = SyncStatus.SUCCEEDED,
                lastError = null,
            ),
        )
    }

    private suspend fun recordStatementAudit(
        sourceType: SourceType,
        fileName: String,
        accepted: Int,
        merged: Int,
        needsReview: Int,
        discarded: Int,
        now: Long,
    ) {
        auditEventRepository?.record(
            AuditEvent(
                id = "audit:saf:${sourceType.name.lowercase()}:$now",
                entityType = "statement_import",
                entityId = fileName,
                action = "IMPORT_${sourceType.name}",
                actor = "user_saf_import",
                summary = "Imported $fileName: accepted=$accepted, merged=$merged, review=$needsReview, discarded=$discarded",
                createdAtEpochMillis = now,
            ),
        )
    }

    private fun readNonBlankLines(inputStream: InputStream): List<String> =
        inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
            seq.map { it.trimStart('\uFEFF').trim() }
                .filter { it.isNotEmpty() }
                .toList()
        }

    internal fun detectHeaderRowIndex(lines: List<String>): Int {
        for (index in lines.indices) {
            val line = lines[index]
            if (isSeparatorLine(line)) continue
            val delim = detectDelimiter(line)
            val cols = parseCsvRow(line, delim).map { it.trim().lowercase() }
            if (cols.size < 2) continue
            val matchedKeywords = mutableSetOf<String>()
            for (col in cols) {
                for (kw in CSV_HEADER_KEYWORDS) {
                    if (col.contains(kw)) {
                        matchedKeywords.add(kw)
                    }
                }
            }
            if (matchedKeywords.size >= 2) {
                return index
            }
        }
        return 0
    }

    internal fun detectDelimiter(line: String): Char {
        var commaCount = 0
        var semicolonCount = 0
        var tabCount = 0
        var inQuotes = false
        for (ch in line) {
            when (ch) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) commaCount++
                ';' -> if (!inQuotes) semicolonCount++
                '\t' -> if (!inQuotes) tabCount++
            }
        }
        return when {
            tabCount > 0 && tabCount >= commaCount && tabCount >= semicolonCount -> '\t'
            semicolonCount > commaCount -> ';'
            else -> ','
        }
    }

    internal fun parseCsvRow(line: String, delimiter: Char = ','): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }

                ch == delimiter && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }

                else -> current.append(ch)
            }
            i++
        }
        result.add(current.toString())
        return result
    }

    private fun isSeparatorLine(line: String): Boolean =
        line.all { it == '*' || it == '-' || it == '=' || it == '_' || it == ',' || it == ';' || it == '\t' || it.isWhitespace() }

    private fun isSummaryOrTotalLine(columns: List<String>): Boolean {
        val firstCell = columns.firstOrNull { it.isNotBlank() }?.trim()?.lowercase() ?: return true
        return SUMMARY_ROW_REGEX.matches(firstCell)
    }

    private fun buildNormalizedCsvRowText(
        headers: List<String>,
        columns: List<String>,
        rawLine: String,
    ): String {
        val parts = mutableListOf<String>()
        var directionHint: String? = null

        headers.zip(columns).forEach { (header, rawValue) ->
            val value = rawValue.trim()
            if (value.isNotBlank()) {
                parts.add("$header: $value")
                if (directionHint == null) {
                    val amountToken = extractPositiveAmountToken(value)
                    if (amountToken != null) {
                        when {
                            isDebitHeader(header) -> directionHint = "debited Rs. $amountToken"
                            isCreditHeader(header) -> directionHint = "credited Rs. $amountToken"
                        }
                    }
                }
            }
        }

        if (directionHint != null) {
            parts.add(directionHint!!)
        }

        return parts.joinToString(" | ").ifBlank { rawLine.trim() }
    }

    private fun isDebitHeader(header: String): Boolean {
        val lower = header.trim().lowercase()
        return lower.contains("withdrawal") ||
            lower.contains("debit") ||
            lower == "dr" ||
            lower.contains("(dr)")
    }

    private fun isCreditHeader(header: String): Boolean {
        val lower = header.trim().lowercase()
        return lower.contains("deposit") ||
            lower.contains("credit") ||
            lower == "cr" ||
            lower.contains("(cr)")
    }

    private fun extractPositiveAmountToken(rawValue: String): String? {
        val cleaned = rawValue
            .replace("Rs.", "", ignoreCase = true)
            .replace("INR", "", ignoreCase = true)
            .replace("₹", "")
            .trim()
        if (cleaned.isEmpty() || cleaned == "-" || cleaned == "--") return null
        val numeric = cleaned.replace(",", "").toBigDecimalOrNull() ?: return null
        return if (numeric > java.math.BigDecimal.ZERO) cleaned else null
    }

    private fun looksLikeStatementTransactionLine(line: String): Boolean {
        val hasDate = DATE_PATTERN.containsMatchIn(line)
        val hasAmount = AMOUNT_PATTERN.containsMatchIn(line)
        return hasDate && hasAmount
    }

    private fun parseCibilScore(text: String): Int? {
        val labeled = CIBIL_SCORE_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (labeled != null && labeled in 300..900) return labeled
        return null
    }

    private fun parseCibilFactors(text: String): List<String> {
        return text.lineSequence()
            .map { it.trim() }
            .filter { line ->
                CIBIL_FACTOR_PREFIXES.any { prefix -> line.startsWith(prefix, ignoreCase = true) }
            }
            .map { it.removePrefix("-").removePrefix("*").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    private fun sha256Prefix(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val CSV_HEADER_KEYWORDS = listOf(
            "date",
            "txn",
            "narration",
            "description",
            "particulars",
            "remark",
            "debit",
            "credit",
            "withdrawal",
            "deposit",
            "amount",
            "balance",
        )

        private val SUMMARY_ROW_REGEX = Regex(
            """^(?:grand\s+total|total(?:\s+(?:debit|credit|withdrawal|deposit|amount)s?)?|opening\s+balance|closing\s+balance|statement\s+summary|balance\s+(?:b/f|c/f)|brought\s+forward|carried\s+forward)(?:\s*[:\-].*)?$""",
            RegexOption.IGNORE_CASE,
        )

        private val DATE_PATTERN = Regex(
            """\b(?:\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{4}-\d{2}-\d{2}|\d{1,2}\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{2,4})\b""",
            RegexOption.IGNORE_CASE,
        )

        private val AMOUNT_PATTERN = Regex(
            """(?:rs\.?|inr|₹)?\s*\d[\d,]*(?:\.\d{2})\b""",
            RegexOption.IGNORE_CASE,
        )

        private val CIBIL_SCORE_REGEX = Regex(
            """(?:cibil\s*(?:transunion\s*)?score|credit\s+score)\s*[:\-]?\s*(\d{3})\b""",
            RegexOption.IGNORE_CASE,
        )

        private val CIBIL_FACTOR_PREFIXES = listOf(
            "Factor:",
            "Key Factor:",
            "Credit Utilization:",
            "Payment History:",
            "Active Accounts:",
            "Recent Enquiries:",
            "- ",
            "* ",
        )
    }
}
