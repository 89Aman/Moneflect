package com.moneflect.app.integration.part2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.service.FinancialEventProcessor
import com.moneflect.part2.contracts.service.ProcessingOutcome
import com.moneflect.part2.reconciliation.filter.SensitiveDataGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scans the device SMS inbox (`content://sms/inbox`) in memory for financial alerts.
 *
 * OTPs, PINs, and verification codes are immediately discarded via [SensitiveDataGuard]
 * before reaching [FinancialEventProcessor]. Raw SMS bodies are never persisted.
 */
class PhoneSmsScanner(
    private val context: Context,
    private val eventProcessor: FinancialEventProcessor,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxMessages: Int = DEFAULT_MAX_MESSAGES,
    private val knownSmsIdsProvider: suspend () -> Set<String> = { emptySet() },
    private val lastScanEpochMsProvider: suspend () -> Long? = { null },
    private val onScanCompletedEpochMs: suspend (Long) -> Unit = {},
    private val targetCountsProvider: suspend () -> Pair<Int, Int>? = { null },
    private val discoveredCountsProvider: suspend () -> Pair<Int, Int> = { 0 to 0 },
) {
    sealed interface ScanResult {
        data object PermissionMissing : ScanResult

        data class Completed(
            val scannedCount: Int,
            val addedCount: Int,
            val mergedCount: Int,
            val needsReviewCount: Int,
            val discardedCount: Int,
        ) : ScanResult
    }

    suspend fun scanInbox(forceFullScan: Boolean = false): ScanResult = withContext(Dispatchers.IO) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return@withContext ScanResult.PermissionMissing
        }

        val knownIds = runCatching { knownSmsIdsProvider() }.getOrDefault(emptySet())
        val sinceMs = if (!forceFullScan) {
            runCatching { lastScanEpochMsProvider() }.getOrNull()?.let { (it - 86_400_000L).coerceAtLeast(0L) }
        } else {
            null
        }
        val selection = if (sinceMs != null) "${Telephony.Sms.DATE} > ?" else null
        val selectionArgs = if (sinceMs != null) arrayOf(sinceMs.toString()) else null

        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
        )

        var maxSeenDateMs = sinceMs ?: 0L
        val targetCounts = runCatching { targetCountsProvider() }.getOrNull()

        val candidates = try {
            val list = mutableListOf<RawFinancialEvent>()
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)

                var readCount = 0
                while (cursor.moveToNext() && readCount < maxMessages) {
                    readCount++
                    val smsId = cursor.getString(idIdx)?.takeIf { it.isNotBlank() } ?: continue
                    val dateMs = cursor.getLong(dateIdx).takeIf { it > 0L } ?: clockMs()
                    if (dateMs > maxSeenDateMs) {
                        maxSeenDateMs = dateMs
                    }
                    if (smsId in knownIds || "sms:$smsId" in knownIds) {
                        continue
                    }
                    val body = cursor.getString(bodyIdx)?.takeIf { it.isNotBlank() } ?: continue
                    if (!looksLikeFinancialSms(body)) {
                        continue
                    }
                    if (SensitiveDataGuard.containsSensitiveAuthData(body)) {
                        continue
                    }

                    val address = cursor.getString(addressIdx)?.trim()?.takeIf { it.isNotBlank() } ?: "SMS"
                    val metadata = buildMap {
                        put("channel", "sms_inbox")
                        put("sender", address)
                        extractBankName(address, body)?.let { put("bankName", it) }
                        extractAvailableBalanceMinor(body)?.let { put("availableBalanceMinor", it.toString()) }
                        if (isCreditCardMessage(body)) {
                            put("isCreditCard", "true")
                        }
                    }

                    list.add(
                        RawFinancialEvent(
                            eventId = "sms:$smsId",
                            sourceType = SourceType.NOTIFICATION,
                            sourceMessageId = smsId,
                            sourceOrigin = address,
                            subjectOrTitle = address,
                            rawText = body,
                            receivedAtEpochMillis = dateMs,
                            metadata = metadata,
                        ),
                    )
                }
            }
            list
        } catch (_: SecurityException) {
            return@withContext ScanResult.PermissionMissing
        }

        var addedCount = 0
        var mergedCount = 0
        var needsReviewCount = 0
        var discardedCount = 0

        for ((index, event) in candidates.withIndex()) {
            if (targetCounts != null && index >= 60 && index % 25 == 0) {
                val (discoveredAccounts, discoveredCards) = runCatching { discoveredCountsProvider() }.getOrDefault(0 to 0)
                if (discoveredAccounts >= targetCounts.first && discoveredCards >= targetCounts.second) {
                    break
                }
            }
            try {
                when (val outcome = eventProcessor.process(event)) {
                    is ProcessingOutcome.Accepted -> {
                        if (outcome.isMerged) {
                            mergedCount++
                        } else {
                            addedCount++
                        }
                    }
                    is ProcessingOutcome.NeedsReview -> needsReviewCount++
                    is ProcessingOutcome.Discarded -> discardedCount++
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                discardedCount++
            }
        }

        if (maxSeenDateMs > 0L) {
            runCatching { onScanCompletedEpochMs(maxSeenDateMs) }
        }

        ScanResult.Completed(
            scannedCount = candidates.size,
            addedCount = addedCount,
            mergedCount = mergedCount,
            needsReviewCount = needsReviewCount,
            discardedCount = discardedCount,
        )
    }

    companion object {
        const val DEFAULT_MAX_MESSAGES: Int = 2000

        private val bankSenderRules: List<Pair<Regex, String>> = listOf(
            Regex("""(?:HDFCBK|HDFC)""", RegexOption.IGNORE_CASE) to "HDFC",
            Regex("""(?:SBIINB|SBIPSG|SBI)""", RegexOption.IGNORE_CASE) to "SBI",
            Regex("""(?:ICICIB|ICICI)""", RegexOption.IGNORE_CASE) to "ICICI",
            Regex("""(?:AXISBK|AXIS)""", RegexOption.IGNORE_CASE) to "Axis",
            Regex("""(?:KOTAKB|KOTAK)""", RegexOption.IGNORE_CASE) to "Kotak",
            Regex("""(?:IDFCFB|IDFC)""", RegexOption.IGNORE_CASE) to "IDFC First",
            Regex("""(?:INDUSB|INDUSIND)""", RegexOption.IGNORE_CASE) to "IndusInd",
            Regex("""(?:YESBNK|\bYES\b)""", RegexOption.IGNORE_CASE) to "Yes Bank",
            Regex("""(?:PNBSMS|PNB)""", RegexOption.IGNORE_CASE) to "PNB",
            Regex("""(?:BOBSMS|BOB)""", RegexOption.IGNORE_CASE) to "Bank of Baroda",
            Regex("""(?:FEDBNK|FEDERAL)""", RegexOption.IGNORE_CASE) to "Federal",
            Regex("""(?:AMEXIN|AMEX)""", RegexOption.IGNORE_CASE) to "Amex",
            Regex("""(?:CITIIN|CITI)""", RegexOption.IGNORE_CASE) to "Citi",
            Regex("""(?:RBLBNK|RBL)""", RegexOption.IGNORE_CASE) to "RBL",
            Regex("""(?:CANBNK|CANARA)""", RegexOption.IGNORE_CASE) to "Canara",
            Regex("""(?:UBIN|UNIONB)""", RegexOption.IGNORE_CASE) to "Union Bank",
            Regex("""(?:HSBCIN|HSBC)""", RegexOption.IGNORE_CASE) to "HSBC",
            Regex("""(?:AUBANK|AUSFB)""", RegexOption.IGNORE_CASE) to "AU Bank",
            Regex("""(?:ONECARD|FPLABS)""", RegexOption.IGNORE_CASE) to "OneCard",
            Regex("""(?:SLICE|SLICEIT)""", RegexOption.IGNORE_CASE) to "Slice",
            Regex("""(?:JUPITR|JUPITER)""", RegexOption.IGNORE_CASE) to "Jupiter",
            Regex("""(?:FIMONY|FIBANK)""", RegexOption.IGNORE_CASE) to "Fi Money",
        )

        private val bankBodyRules: List<Pair<Regex, String>> = listOf(
            Regex("""\b(?:HDFCBK|HDFC)\b""", RegexOption.IGNORE_CASE) to "HDFC",
            Regex("""\b(?:SBIINB|SBIPSG|SBI)\b""", RegexOption.IGNORE_CASE) to "SBI",
            Regex("""\b(?:ICICIB|ICICI)\b""", RegexOption.IGNORE_CASE) to "ICICI",
            Regex("""\b(?:AXISBK|AXIS)\b""", RegexOption.IGNORE_CASE) to "Axis",
            Regex("""\b(?:KOTAKB|KOTAK)\b""", RegexOption.IGNORE_CASE) to "Kotak",
            Regex("""\b(?:IDFCFB|IDFC)\b""", RegexOption.IGNORE_CASE) to "IDFC First",
            Regex("""\b(?:INDUSB|INDUSIND)\b""", RegexOption.IGNORE_CASE) to "IndusInd",
            Regex("""\b(?:YESBNK|YES\s+BANK)\b""", RegexOption.IGNORE_CASE) to "Yes Bank",
            Regex("""\b(?:PNBSMS|PNB)\b""", RegexOption.IGNORE_CASE) to "PNB",
            Regex("""\b(?:BOBSMS|BANK\s+OF\s+BARODA|BOB)\b""", RegexOption.IGNORE_CASE) to "Bank of Baroda",
            Regex("""\b(?:FEDBNK|FEDERAL)\b""", RegexOption.IGNORE_CASE) to "Federal",
            Regex("""\b(?:AMEXIN|AMEX)\b""", RegexOption.IGNORE_CASE) to "Amex",
            Regex("""\b(?:CITIIN|CITI)\b""", RegexOption.IGNORE_CASE) to "Citi",
            Regex("""\b(?:RBLBNK|RBL)\b""", RegexOption.IGNORE_CASE) to "RBL",
            Regex("""\b(?:CANBNK|CANARA\s+BANK)\b""", RegexOption.IGNORE_CASE) to "Canara",
            Regex("""\b(?:UNION\s+BANK|UBIN)\b""", RegexOption.IGNORE_CASE) to "Union Bank",
            Regex("""\bHSBC\b""", RegexOption.IGNORE_CASE) to "HSBC",
            Regex("""\bAU\s+SMALL\s+FINANCE|AUBANK\b""", RegexOption.IGNORE_CASE) to "AU Bank",
            Regex("""\bONECARD\b""", RegexOption.IGNORE_CASE) to "OneCard",
            Regex("""\bSLICE\b""", RegexOption.IGNORE_CASE) to "Slice",
            Regex("""\bJUPITER\b""", RegexOption.IGNORE_CASE) to "Jupiter",
        )

        private val financialSignalRegex = Regex(
            pattern = """(?i)\b(?:debited|credited|spent|paid|received|sent|purchase|emi|autopay|mandate|refund|withdrawn|deposited|txn|upi|imps|neft|rtgs|avl\.?\s*bal|available\s+bal|a/c|acct|card|bill|statement|rs\.?|inr)\b|₹""",
        )

        fun looksLikeFinancialSms(body: String): Boolean =
            body.length >= 15 && financialSignalRegex.containsMatchIn(body)

        private val availableBalanceRegex = Regex(
            pattern = """(?i)\b(?:avl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|clear\s+bal(?:ance)?|clr\.?\s*bal(?:ance)?|bal(?:ance)?\s+is)\b[\s:.\-]*(?:is\s+)?(?:rs\.?|inr|₹)?\s*([\d,]+(?:\.\d{1,2})?)|\bbal(?:ance)?\s*[:\-]\s*(?:rs\.?|inr|₹)\s*([\d,]+(?:\.\d{1,2})?)""",
        )

        private val creditCardRegex = Regex(
            pattern = """(?i)\b(?:credit\s*card|cc)\b|\b(?:card\s*(?:ending|no\.?|number|xx|x{2,}|\*{2,})|spent\s+on\s+(?:your\s+)?card)\b""",
        )

        fun extractBankName(sender: String, body: String): String? {
            if (sender.isNotBlank()) {
                bankSenderRules.firstOrNull { (regex, _) -> regex.containsMatchIn(sender) }
                    ?.let { return it.second }
            }
            if (body.isNotBlank()) {
                bankBodyRules.firstOrNull { (regex, _) -> regex.containsMatchIn(body) }
                    ?.let { return it.second }
            }
            return null
        }

        fun extractAvailableBalanceMinor(body: String): Long? {
            val match = availableBalanceRegex.find(body) ?: return null
            val rawAmount = (match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() })
                ?: return null
            val cleaned = rawAmount.replace(",", "")
            return cleaned.toBigDecimalOrNull()
                ?.movePointRight(2)
                ?.toLong()
        }

        fun isCreditCardMessage(body: String): Boolean =
            creditCardRegex.containsMatchIn(body)
    }
}
