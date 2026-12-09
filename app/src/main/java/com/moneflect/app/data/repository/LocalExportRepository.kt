package com.moneflect.app.data.repository

import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.BudgetDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.BudgetEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import java.util.UUID

data class LocalExportSnapshot(
    val exportedAt: Long,
    val schemaVersion: Int,
    val accounts: List<AccountEntity>,
    val transactions: List<TransactionEntity>,
    val categories: List<CategoryEntity>,
    val creditCards: List<CreditCardEntity>,
    val cardStatements: List<CardStatementEntity>,
    val cardPayments: List<CardPaymentEntity>,
    val fixedDeposits: List<FixedDepositEntity>,
    val cibilSnapshots: List<CibilSnapshotEntity>,
    val budgets: List<BudgetEntity>
)

/**
 * Exports local financial ledger data to JSON or RFC-4180 CSV without exposing
 * encryption keys, passphrases, Keystore material, or raw message bodies.
 */
class LocalExportRepository(
    private val accountDao: AccountDao,
    private val transactionDao: TransactionDao,
    private val categoryDao: CategoryDao,
    private val creditCardDao: CreditCardDao,
    private val fixedDepositDao: FixedDepositDao,
    private val cibilSnapshotDao: CibilSnapshotDao,
    private val budgetDao: BudgetDao,
    private val auditEventDao: AuditEventDao,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    suspend fun exportJson(): String {
        val snapshot = captureSnapshot()
        val json = formatAsJson(snapshot)
        recordExportAudit("JSON", snapshot.transactions.size, snapshot.exportedAt)
        return json
    }

    suspend fun exportTransactionsCsv(): String {
        val now = clockMs()
        val transactions = transactionDao.getAllActive()
        val csv = formatTransactionsAsCsv(transactions)
        recordExportAudit("CSV", transactions.size, now)
        return csv
    }

    private suspend fun captureSnapshot(): LocalExportSnapshot = LocalExportSnapshot(
        exportedAt = clockMs(),
        schemaVersion = MoneflectDatabase.SCHEMA_VERSION,
        accounts = accountDao.getAllAccounts(),
        transactions = transactionDao.getAllActive(),
        categories = categoryDao.getAll(),
        creditCards = creditCardDao.getAllCards(),
        cardStatements = creditCardDao.getAllStatements(),
        cardPayments = creditCardDao.getAllPayments(),
        fixedDeposits = fixedDepositDao.getAllDeposits(),
        cibilSnapshots = cibilSnapshotDao.getAll(),
        budgets = budgetDao.getAll()
    )

    private suspend fun recordExportAudit(format: String, transactionCount: Int, now: Long) {
        auditEventDao.insert(
            AuditEventEntity(
                id = UUID.randomUUID().toString(),
                entityType = AuditEntityTypes.DATA_EXPORT,
                entityId = "local_export_$now",
                action = AuditActions.EXPORT,
                newValueSummary = "format=$format,transactions=$transactionCount",
                actor = AuditActors.USER,
                createdAt = now
            )
        )
    }

    companion object {
        fun formatTransactionsAsCsv(transactions: List<TransactionEntity>): String {
            val sb = StringBuilder()
            sb.appendLine(
                "id,transaction_date,amount_minor,currency,direction,transaction_type," +
                    "merchant_or_description,category_id,account_id,counterparty_account_id," +
                    "credit_card_id,source_type,source_reference,categorization_state,reconciliation_state,notes,tags"
            )
            for (tx in transactions) {
                sb.append(csvCell(tx.id)).append(',')
                sb.append(tx.transactionDate).append(',')
                sb.append(tx.amountMinor).append(',')
                sb.append(csvCell(tx.currency)).append(',')
                sb.append(csvCell(tx.direction)).append(',')
                sb.append(csvCell(tx.transactionType)).append(',')
                sb.append(csvCell(tx.merchantOrDescription)).append(',')
                sb.append(csvCell(tx.categoryId)).append(',')
                sb.append(csvCell(tx.accountId)).append(',')
                sb.append(csvCell(tx.counterpartyAccountId)).append(',')
                sb.append(csvCell(tx.creditCardId)).append(',')
                sb.append(csvCell(tx.sourceType)).append(',')
                sb.append(csvCell(tx.sourceReference)).append(',')
                sb.append(csvCell(tx.categorizationState)).append(',')
                sb.append(csvCell(tx.reconciliationState)).append(',')
                sb.append(csvCell(tx.notes)).append(',')
                sb.append(csvCell(tx.tags)).appendLine()
            }
            return sb.toString()
        }

        fun formatAsJson(snapshot: LocalExportSnapshot): String {
            val sb = StringBuilder()
            sb.append('{')
            sb.append("\"exportedAt\":").append(snapshot.exportedAt).append(',')
            sb.append("\"schemaVersion\":").append(snapshot.schemaVersion).append(',')
            sb.append("\"accounts\":")
            appendJsonArray(sb, snapshot.accounts) { a ->
                "{\"id\":${jsonStr(a.id)},\"nickname\":${jsonStr(a.nickname)}," +
                    "\"bankOrProvider\":${jsonStr(a.bankOrProvider)},\"accountType\":${jsonStr(a.accountType)}," +
                    "\"maskedIdentifier\":${jsonStr(a.maskedIdentifier)},\"currency\":${jsonStr(a.currency)}," +
                    "\"openingBalanceMinor\":${a.openingBalanceMinor},\"calculatedBalanceMinor\":${a.calculatedBalanceMinor}," +
                    "\"confirmedBalanceMinor\":${a.confirmedBalanceMinor ?: "null"}," +
                    "\"balanceConfidence\":${jsonStr(a.balanceConfidence)},\"isArchived\":${a.isArchived}}"
            }
            sb.append(",\"transactions\":")
            appendJsonArray(sb, snapshot.transactions) { t ->
                "{\"id\":${jsonStr(t.id)},\"amountMinor\":${t.amountMinor},\"currency\":${jsonStr(t.currency)}," +
                    "\"direction\":${jsonStr(t.direction)},\"transactionType\":${jsonStr(t.transactionType)}," +
                    "\"merchantOrDescription\":${jsonStr(t.merchantOrDescription)},\"categoryId\":${jsonStr(t.categoryId)}," +
                    "\"accountId\":${jsonStr(t.accountId)},\"creditCardId\":${jsonStr(t.creditCardId)}," +
                    "\"transactionDate\":${t.transactionDate},\"sourceType\":${jsonStr(t.sourceType)}," +
                    "\"sourceReference\":${jsonStr(t.sourceReference)},\"categorizationState\":${jsonStr(t.categorizationState)}," +
                    "\"reconciliationState\":${jsonStr(t.reconciliationState)},\"notes\":${jsonStr(t.notes)},\"tags\":${jsonStr(t.tags)}}"
            }
            sb.append(",\"categories\":")
            appendJsonArray(sb, snapshot.categories) { c ->
                "{\"id\":${jsonStr(c.id)},\"name\":${jsonStr(c.name)},\"isSystem\":${c.isSystem},\"isIncomeCategory\":${c.isIncomeCategory}}"
            }
            sb.append(",\"creditCards\":")
            appendJsonArray(sb, snapshot.creditCards) { c ->
                "{\"id\":${jsonStr(c.id)},\"issuer\":${jsonStr(c.issuer)},\"nickname\":${jsonStr(c.nickname)}," +
                    "\"maskedIdentifier\":${jsonStr(c.maskedIdentifier)},\"creditLimitMinor\":${c.creditLimitMinor}," +
                    "\"currentOutstandingMinor\":${c.currentOutstandingMinor},\"currency\":${jsonStr(c.currency)}}"
            }
            sb.append(",\"cardStatements\":")
            appendJsonArray(sb, snapshot.cardStatements) { s ->
                "{\"id\":${jsonStr(s.id)},\"creditCardId\":${jsonStr(s.creditCardId)},\"statementDate\":${s.statementDate}," +
                    "\"statementBalanceMinor\":${s.statementBalanceMinor},\"minimumDueMinor\":${s.minimumDueMinor}," +
                    "\"dueDate\":${s.dueDate},\"paidAmountMinor\":${s.paidAmountMinor},\"status\":${jsonStr(s.status)}}"
            }
            sb.append(",\"cardPayments\":")
            appendJsonArray(sb, snapshot.cardPayments) { p ->
                "{\"id\":${jsonStr(p.id)},\"creditCardId\":${jsonStr(p.creditCardId)},\"statementId\":${jsonStr(p.statementId)}," +
                    "\"amountMinor\":${p.amountMinor},\"paymentDate\":${p.paymentDate}}"
            }
            sb.append(",\"fixedDeposits\":")
            appendJsonArray(sb, snapshot.fixedDeposits) { f ->
                "{\"id\":${jsonStr(f.id)},\"bankOrProvider\":${jsonStr(f.bankOrProvider)},\"principalMinor\":${f.principalMinor}," +
                    "\"annualInterestRateBps\":${f.annualInterestRateBps},\"startDate\":${f.startDate},\"maturityDate\":${f.maturityDate}," +
                    "\"expectedMaturityValueMinor\":${f.expectedMaturityValueMinor},\"renewalStatus\":${jsonStr(f.renewalStatus)}}"
            }
            sb.append(",\"cibilSnapshots\":")
            appendJsonArray(sb, snapshot.cibilSnapshots) { c ->
                "{\"id\":${jsonStr(c.id)},\"score\":${c.score},\"retrievedAt\":${c.retrievedAt},\"source\":${jsonStr(c.source)}}"
            }
            sb.append(",\"budgets\":")
            appendJsonArray(sb, snapshot.budgets) { b ->
                "{\"id\":${jsonStr(b.id)},\"categoryId\":${jsonStr(b.categoryId)},\"monthlyLimitMinor\":${b.monthlyLimitMinor}," +
                    "\"effectiveMonth\":${jsonStr(b.effectiveMonth)},\"isActive\":${b.isActive}}"
            }
            sb.append('}')
            return sb.toString()
        }

        private inline fun <T> appendJsonArray(
            sb: StringBuilder,
            items: List<T>,
            render: (T) -> String
        ) {
            sb.append('[')
            items.forEachIndexed { index, item ->
                if (index > 0) sb.append(',')
                sb.append(render(item))
            }
            sb.append(']')
        }

        private fun jsonStr(value: String?): String {
            if (value == null) return "null"
            val out = StringBuilder(value.length + 2)
            out.append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\b' -> out.append("\\b")
                    '\u000C' -> out.append("\\f")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    else -> if (ch.code < 0x20) {
                        out.append(String.format("\\u%04x", ch.code))
                    } else {
                        out.append(ch)
                    }
                }
            }
            out.append('"')
            return out.toString()
        }

        private fun csvCell(value: String?): String {
            if (value == null) return ""
            val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
            return if (needsQuotes) {
                "\"${value.replace("\"", "\"\"")}\""
            } else {
                value
            }
        }
    }
}
