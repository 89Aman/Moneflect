package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.CategoryPeriodComparisonRow
import com.moneflect.app.data.local.dao.CategorySpendRow
import com.moneflect.app.data.local.dao.CreditUtilizationRow
import com.moneflect.app.data.local.dao.InsightsDao
import com.moneflect.app.data.local.dao.InterestIncomeRow
import com.moneflect.app.data.local.dao.MerchantSpendRow
import com.moneflect.app.data.local.dao.MonthlyCashflowRow
import com.moneflect.app.data.local.dao.RecurringItemRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class ExplainableSpendingAlert(
    val categoryId: String?,
    val categoryName: String,
    val currentPeriodMinor: Long,
    val previousPeriodMinor: Long,
    val percentChange: Double,
    val transactionCount: Int,
    val explanation: String
)

class InsightsRepository(
    private val insightsDao: InsightsDao
) {

    fun observeMonthlyCashflow(fromDate: Long, toDate: Long): Flow<List<MonthlyCashflowRow>> =
        insightsDao.observeMonthlyCashflow(fromDate, toDate)

    fun observeCategoryBreakdown(fromDate: Long, toDate: Long): Flow<List<CategorySpendRow>> =
        insightsDao.observeCategoryBreakdown(fromDate, toDate)

    fun observeMerchantSpending(
        fromDate: Long,
        toDate: Long,
        limit: Int = 20
    ): Flow<List<MerchantSpendRow>> = insightsDao.observeMerchantSpending(fromDate, toDate, limit)

    fun observeRecurringItems(fromDate: Long, limit: Int = 20): Flow<List<RecurringItemRow>> =
        insightsDao.observeRecurringItems(fromDate, limit)

    fun observeCreditUtilization(): Flow<List<CreditUtilizationRow>> =
        insightsDao.observeCreditUtilization()

    fun observeInterestIncome(fromDate: Long, toDate: Long): Flow<List<InterestIncomeRow>> =
        insightsDao.observeInterestIncome(fromDate, toDate)

    /**
     * Computes explainable spending alerts when a category's spend rises by at least
     * [increaseThresholdRatio] (default 25%) compared to the prior period.
     */
    fun observeExplainableSpendingAlerts(
        currentFrom: Long,
        currentTo: Long,
        previousFrom: Long,
        previousTo: Long,
        increaseThresholdRatio: Double = 0.25
    ): Flow<List<ExplainableSpendingAlert>> =
        insightsDao.observeCategoryPeriodComparison(
            currentFrom = currentFrom,
            currentTo = currentTo,
            previousFrom = previousFrom,
            previousTo = previousTo
        ).map { rows ->
            computeAlerts(rows, increaseThresholdRatio)
        }

    companion object {
        fun computeAlerts(
            rows: List<CategoryPeriodComparisonRow>,
            increaseThresholdRatio: Double = 0.25
        ): List<ExplainableSpendingAlert> = rows.mapNotNull { row ->
            if (row.previousPeriodMinor <= 0L || row.currentPeriodMinor <= row.previousPeriodMinor) {
                return@mapNotNull null
            }
            val ratio = (row.currentPeriodMinor - row.previousPeriodMinor).toDouble() /
                row.previousPeriodMinor.toDouble()
            if (ratio < increaseThresholdRatio) {
                return@mapNotNull null
            }
            val pct = ratio * 100.0
            val roundedPct = kotlin.math.round(pct).toInt()
            ExplainableSpendingAlert(
                categoryId = row.categoryId,
                categoryName = row.categoryName,
                currentPeriodMinor = row.currentPeriodMinor,
                previousPeriodMinor = row.previousPeriodMinor,
                percentChange = pct,
                transactionCount = row.currentCount,
                explanation = "${row.categoryName} is up $roundedPct% across ${row.currentCount} transactions compared to the prior period."
            )
        }
    }
}
