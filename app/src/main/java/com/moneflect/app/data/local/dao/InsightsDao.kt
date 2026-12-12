package com.moneflect.app.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class MonthlyCashflowRow(
    @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "total_income_minor") val totalIncomeMinor: Long,
    @ColumnInfo(name = "total_expense_minor") val totalExpenseMinor: Long
)

data class CategorySpendRow(
    @ColumnInfo(name = "category_id") val categoryId: String?,
    @ColumnInfo(name = "category_name") val categoryName: String,
    @ColumnInfo(name = "total_amount_minor") val totalAmountMinor: Long,
    @ColumnInfo(name = "transaction_count") val transactionCount: Int
)

data class MerchantSpendRow(
    @ColumnInfo(name = "merchant_name") val merchantName: String,
    @ColumnInfo(name = "total_amount_minor") val totalAmountMinor: Long,
    @ColumnInfo(name = "transaction_count") val transactionCount: Int,
    @ColumnInfo(name = "last_transaction_date") val lastTransactionDate: Long
)

data class RecurringItemRow(
    @ColumnInfo(name = "merchant_name") val merchantName: String,
    @ColumnInfo(name = "average_amount_minor") val averageAmountMinor: Long,
    @ColumnInfo(name = "occurrence_count") val occurrenceCount: Int,
    @ColumnInfo(name = "last_transaction_date") val lastTransactionDate: Long
)

data class CreditUtilizationRow(
    @ColumnInfo(name = "credit_card_id") val creditCardId: String,
    @ColumnInfo(name = "nickname") val nickname: String,
    @ColumnInfo(name = "credit_limit_minor") val creditLimitMinor: Long,
    @ColumnInfo(name = "current_outstanding_minor") val currentOutstandingMinor: Long,
    @ColumnInfo(name = "utilization_percent") val utilizationPercent: Double
)

data class InterestIncomeRow(
    @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "total_interest_minor") val totalInterestMinor: Long
)

data class CategoryPeriodComparisonRow(
    @ColumnInfo(name = "category_id") val categoryId: String?,
    @ColumnInfo(name = "category_name") val categoryName: String,
    @ColumnInfo(name = "current_period_minor") val currentPeriodMinor: Long,
    @ColumnInfo(name = "previous_period_minor") val previousPeriodMinor: Long,
    @ColumnInfo(name = "current_count") val currentCount: Int
)

@Dao
interface InsightsDao {

    /**
     * Monthly income vs net expenses (accounting-accurate: excludes internal transfers,
     * card bill repayments, FD principal movements, and cash withdrawals; refunds reduce expenses).
     */
    @Query(
        """
        SELECT strftime('%Y-%m', transaction_date / 1000, 'unixepoch') AS year_month,
               COALESCE(SUM(CASE WHEN transaction_type IN ('INCOME', 'FD_INTEREST') THEN amount_minor ELSE 0 END), 0) AS total_income_minor,
               COALESCE(SUM(CASE
                   WHEN transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE') THEN amount_minor
                   WHEN transaction_type = 'REFUND' THEN -amount_minor
                   ELSE 0
               END), 0) AS total_expense_minor
        FROM transactions
        WHERE is_deleted = 0
          AND transaction_type != 'INTERNAL_TRANSFER'
          AND (category_id IS NULL OR category_id != 'cat_self_transfer')
          AND transaction_date >= :fromDate
          AND transaction_date <= :toDate
        GROUP BY year_month
        ORDER BY year_month ASC
        """
    )
    fun observeMonthlyCashflow(fromDate: Long, toDate: Long): Flow<List<MonthlyCashflowRow>>

    @Query(
        """
        SELECT t.category_id AS category_id,
               COALESCE(c.name, 'Uncategorized') AS category_name,
               COALESCE(SUM(CASE
                   WHEN t.transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE') THEN t.amount_minor
                   WHEN t.transaction_type = 'REFUND' THEN -t.amount_minor
                   ELSE 0
               END), 0) AS total_amount_minor,
               COUNT(*) AS transaction_count
        FROM transactions t
        LEFT JOIN categories c ON t.category_id = c.id
        WHERE t.is_deleted = 0
          AND (t.category_id IS NULL OR t.category_id != 'cat_self_transfer')
          AND t.transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE', 'REFUND')
          AND t.transaction_date >= :fromDate
          AND t.transaction_date <= :toDate
        GROUP BY t.category_id, category_name
        HAVING total_amount_minor > 0
        ORDER BY total_amount_minor DESC
        """
    )
    fun observeCategoryBreakdown(fromDate: Long, toDate: Long): Flow<List<CategorySpendRow>>

    @Query(
        """
        SELECT merchant_or_description AS merchant_name,
               COALESCE(SUM(CASE
                   WHEN transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE') THEN amount_minor
                   WHEN transaction_type = 'REFUND' THEN -amount_minor
                   ELSE 0
               END), 0) AS total_amount_minor,
               COUNT(*) AS transaction_count,
               MAX(transaction_date) AS last_transaction_date
        FROM transactions
        WHERE is_deleted = 0
          AND transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE', 'REFUND')
          AND transaction_date >= :fromDate
          AND transaction_date <= :toDate
        GROUP BY merchant_or_description
        HAVING total_amount_minor > 0
        ORDER BY total_amount_minor DESC
        LIMIT :limit
        """
    )
    fun observeMerchantSpending(fromDate: Long, toDate: Long, limit: Int = 20): Flow<List<MerchantSpendRow>>

    @Query(
        """
        SELECT merchant_or_description AS merchant_name,
               CAST(AVG(amount_minor) AS INTEGER) AS average_amount_minor,
               COUNT(*) AS occurrence_count,
               MAX(transaction_date) AS last_transaction_date
        FROM transactions
        WHERE is_deleted = 0
          AND transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE')
          AND (is_recurring = 1 OR transaction_date >= :fromDate)
        GROUP BY merchant_or_description
        HAVING SUM(CASE WHEN is_recurring = 1 THEN 1 ELSE 0 END) > 0 OR COUNT(*) >= 2
        ORDER BY occurrence_count DESC, last_transaction_date DESC
        LIMIT :limit
        """
    )
    fun observeRecurringItems(fromDate: Long, limit: Int = 20): Flow<List<RecurringItemRow>>

    @Query(
        """
        SELECT id AS credit_card_id,
               nickname AS nickname,
               credit_limit_minor AS credit_limit_minor,
               current_outstanding_minor AS current_outstanding_minor,
               CASE
                   WHEN credit_limit_minor > 0 THEN (current_outstanding_minor * 100.0) / credit_limit_minor
                   ELSE 0.0
               END AS utilization_percent
        FROM credit_cards
        WHERE is_archived = 0
        ORDER BY utilization_percent DESC
        """
    )
    fun observeCreditUtilization(): Flow<List<CreditUtilizationRow>>

    @Query(
        """
        SELECT strftime('%Y-%m', transaction_date / 1000, 'unixepoch') AS year_month,
               COALESCE(SUM(amount_minor), 0) AS total_interest_minor
        FROM transactions
        WHERE is_deleted = 0
          AND transaction_type = 'FD_INTEREST'
          AND transaction_date >= :fromDate
          AND transaction_date <= :toDate
        GROUP BY year_month
        ORDER BY year_month ASC
        """
    )
    fun observeInterestIncome(fromDate: Long, toDate: Long): Flow<List<InterestIncomeRow>>

    @Query(
        """
        SELECT t.category_id AS category_id,
               COALESCE(c.name, 'Uncategorized') AS category_name,
               COALESCE(SUM(CASE
                   WHEN t.transaction_date >= :currentFrom AND t.transaction_date <= :currentTo THEN
                       CASE
                           WHEN t.transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE') THEN t.amount_minor
                           WHEN t.transaction_type = 'REFUND' THEN -t.amount_minor
                           ELSE 0
                       END
                   ELSE 0
               END), 0) AS current_period_minor,
               COALESCE(SUM(CASE
                   WHEN t.transaction_date >= :previousFrom AND t.transaction_date <= :previousTo THEN
                       CASE
                           WHEN t.transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE') THEN t.amount_minor
                           WHEN t.transaction_type = 'REFUND' THEN -t.amount_minor
                           ELSE 0
                       END
                   ELSE 0
               END), 0) AS previous_period_minor,
               SUM(CASE WHEN t.transaction_date >= :currentFrom AND t.transaction_date <= :currentTo THEN 1 ELSE 0 END) AS current_count
        FROM transactions t
        LEFT JOIN categories c ON t.category_id = c.id
        WHERE t.is_deleted = 0
          AND (t.category_id IS NULL OR t.category_id != 'cat_self_transfer')
          AND t.transaction_type IN ('EXPENSE', 'CREDIT_CARD_PURCHASE', 'BANK_FEE', 'REFUND')
          AND t.transaction_date >= :previousFrom
          AND t.transaction_date <= :currentTo
        GROUP BY t.category_id, category_name
        HAVING current_period_minor > 0
        ORDER BY current_period_minor DESC
        """
    )
    fun observeCategoryPeriodComparison(
        currentFrom: Long,
        currentTo: Long,
        previousFrom: Long,
        previousTo: Long
    ): Flow<List<CategoryPeriodComparisonRow>>
}
