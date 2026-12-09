package com.moneflect.part2.connectors.saf

import com.moneflect.part2.contracts.model.CibilReportRecord
import com.moneflect.part2.contracts.model.SourceType
import kotlinx.serialization.Serializable
import java.io.InputStream

/**
 * Explicit document category selected by the user via Android's Storage Access Framework (SAF).
 */
@Serializable
enum class SafImportKind {
    BANK_STATEMENT_CSV,
    BANK_STATEMENT_PDF,
    CIBIL_REPORT_PDF,
}

/**
 * Explicit user-selected SAF document handle.
 * Rejects broad storage paths (`file://`, `/sdcard/`, `/storage/`) so broad storage access is never used.
 */
@Serializable
data class SafDocumentHandle(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val importKind: SafImportKind,
) {
    init {
        require(uri.isNotBlank()) { "SAF document URI must not be blank" }
        require(uri.startsWith("content://")) {
            "Only explicit Storage Access Framework content:// URIs are permitted (no broad storage access), got: $uri"
        }
        require(!uri.contains("..")) { "SAF document URI must not contain path traversal segments" }
        require(!uri.contains("/tree/", ignoreCase = true) || uri.contains("/document/", ignoreCase = true)) {
            "Broad directory tree URIs are not permitted; user must pick an explicit document"
        }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(mimeType.isNotBlank()) { "mimeType must not be blank" }
    }
}

/**
 * Platform adapter wrapping Android's `ContentResolver.openInputStream(uri)`.
 */
fun interface SafDocumentOpener {
    fun openInputStream(uri: String): InputStream
}

/**
 * Adapter for extracting plain text from a PDF [InputStream] (e.g. PdfBox on Android/JVM).
 */
fun interface PdfTextExtractor {
    fun extractText(inputStream: InputStream): String
}

/**
 * Default UTF-8 text extractor useful for tests and plain-text fixtures.
 */
object PlainTextPdfExtractor : PdfTextExtractor {
    override fun extractText(inputStream: InputStream): String =
        inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}

/**
 * Outcome of importing a CSV or PDF bank statement via SAF.
 */
@Serializable
data class StatementImportResult(
    val sourceType: SourceType,
    val fileName: String,
    val totalRecordsRead: Int,
    val acceptedCount: Int,
    val mergedCount: Int,
    val needsReviewCount: Int,
    val discardedCount: Int,
    val importedAtEpochMillis: Long,
)

/**
 * Outcome of importing a CIBIL PDF report via SAF.
 */
@Serializable
data class CibilImportResult(
    val record: CibilReportRecord,
    val importedAtEpochMillis: Long,
)
