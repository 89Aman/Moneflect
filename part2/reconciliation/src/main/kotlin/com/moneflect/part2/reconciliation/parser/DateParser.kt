package com.moneflect.part2.reconciliation.parser

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * Deterministic parser for common Indian bank alert, email, and CSV date/timestamp formats.
 */
object DateParser {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    private val dateTimePatterns: List<Pair<Regex, DateTimeFormatter>> = listOf(
        Regex("""\b(\d{2}-\d{2}-\d{4}\s+\d{2}:\d{2}:\d{2})\b""") to formatter("dd-MM-yyyy HH:mm:ss"),
        Regex("""\b(\d{2}/\d{2}/\d{4}\s+\d{2}:\d{2}:\d{2})\b""") to formatter("dd/MM/yyyy HH:mm:ss"),
        Regex("""\b(\d{2}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})\b""") to formatter("dd-MM-yy HH:mm:ss"),
        Regex("""\b(\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2})\b""") to formatter("yyyy-MM-dd HH:mm:ss"),
        Regex("""\b(\d{2}-[A-Za-z]{3}-\d{4}\s+\d{2}:\d{2}:\d{2})\b""") to formatter("dd-MMM-yyyy HH:mm:ss"),
        Regex("""\b(\d{2}\s+[A-Za-z]{3}\s+\d{4}\s+\d{2}:\d{2})\b""") to formatter("dd MMM yyyy HH:mm"),
        Regex("""\b(\d{2}-\d{2}-\d{4}\s+\d{2}:\d{2})\b""") to formatter("dd-MM-yyyy HH:mm"),
    )

    private val dateOnlyPatterns: List<Pair<Regex, DateTimeFormatter>> = listOf(
        Regex("""\b(\d{2}-[A-Za-z]{3}-\d{4})\b""") to formatter("dd-MMM-yyyy"),
        Regex("""\b(\d{2}-[A-Za-z]{3}-\d{2})\b""") to formatter("dd-MMM-yy"),
        Regex("""\b(\d{2}[A-Za-z]{3}\d{4})\b""") to formatter("ddMMMyyyy"),
        Regex("""\b(\d{2}[A-Za-z]{3}\d{2})\b""") to formatter("ddMMMyy"),
        Regex("""\b(\d{2}\s+[A-Za-z]{3}\s+\d{4})\b""") to formatter("dd MMM yyyy"),
        Regex("""\b(\d{4}-\d{2}-\d{2})\b""") to formatter("yyyy-MM-dd"),
        Regex("""\b(\d{2}-\d{2}-\d{4})\b""") to formatter("dd-MM-yyyy"),
        Regex("""\b(\d{2}/\d{2}/\d{4})\b""") to formatter("dd/MM/yyyy"),
        Regex("""\b(\d{2}-\d{2}-\d{2})\b""") to formatter("dd-MM-yy"),
        Regex("""\b(\d{2}/\d{2}/\d{2})\b""") to formatter("dd/MM/yy"),
    )

    fun extractEpochMillis(text: String, fallbackEpochMillis: Long, zoneId: ZoneId = IST): Long {
        for ((regex, fmt) in dateTimePatterns) {
            val match = regex.find(text) ?: continue
            val normalized = match.groupValues[1].replace('T', ' ')
            runCatching {
                return LocalDateTime.parse(normalized, fmt).atZone(zoneId).toInstant().toEpochMilli()
            }
        }
        for ((regex, fmt) in dateOnlyPatterns) {
            val match = regex.find(text) ?: continue
            runCatching {
                val date = LocalDate.parse(match.groupValues[1], fmt)
                return date.atStartOfDay(zoneId).toInstant().toEpochMilli()
            }
        }
        return fallbackEpochMillis
    }

    private fun formatter(pattern: String): DateTimeFormatter =
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern(pattern)
            .toFormatter(Locale.ENGLISH)
}
