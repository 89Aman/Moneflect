package com.moneflect.part2.connectors.gmail

import com.moneflect.part2.contracts.model.DateRange

/**
 * Builds Gmail search queries scoped strictly to a user-selected [DateRange].
 */
object GmailQueryBuilder {

    private const val MILLIS_PER_DAY: Long = 86_400_000L

    /**
     * Builds a Gmail API `q` parameter using inclusive epoch-second bounds:
     * `after:<startSec> before:<endSec + 1>`.
     *
     * @param maxRangeDays optional safeguard capping the span of an initial import window.
     */
    fun buildDateRangeQuery(
        dateRange: DateRange,
        maxRangeDays: Int? = null,
    ): String {
        if (maxRangeDays != null) {
            require(maxRangeDays > 0) { "maxRangeDays must be positive" }
            val spanMillis = dateRange.endEpochMillis - dateRange.startEpochMillis
            val maxSpanMillis = maxRangeDays.toLong() * MILLIS_PER_DAY
            require(spanMillis <= maxSpanMillis) {
                "Selected date range exceeds maximum allowed $maxRangeDays days"
            }
        }
        val afterSeconds = dateRange.startEpochMillis / 1_000L
        val beforeSeconds = (dateRange.endEpochMillis / 1_000L) + 1L
        return "after:$afterSeconds before:$beforeSeconds"
    }
}
