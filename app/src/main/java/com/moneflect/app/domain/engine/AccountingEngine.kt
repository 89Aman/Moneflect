package com.moneflect.app.domain.engine

import com.moneflect.app.domain.model.AccountDelta
import com.moneflect.app.domain.model.AccountType
import com.moneflect.app.domain.model.AccountingEffect
import com.moneflect.app.domain.model.LedgerTransaction
import com.moneflect.app.domain.model.Money
import com.moneflect.app.domain.model.PeriodSummary
import com.moneflect.app.domain.model.TransactionDirection
import com.moneflect.app.domain.model.TransactionType

/**
 * Pure Kotlin deterministic accounting engine implementing Moneflect's ledger rules.
 *
 * Guarantees:
 * - No double-counting of credit card purchases and bill payments.
 * - Transfers, FD deposits, FD principal returns, and cash withdrawals never inflate spending or income.
 * - Refunds reduce expenses rather than creating unrelated income.
 * - Soft-deleted transactions are excluded from aggregate calculations.
 */
class AccountingEngine {

    fun evaluate(transaction: LedgerTransaction): AccountingEffect {
        val zero = Money.zero(transaction.amount.currencyCode)
        return when (transaction.type) {
            TransactionType.EXPENSE -> evaluateExpense(transaction, zero)
            TransactionType.INCOME -> evaluateIncome(transaction, zero)
            TransactionType.INTERNAL_TRANSFER -> evaluateInternalTransfer(transaction, zero)
            TransactionType.CREDIT_CARD_PURCHASE -> evaluateCreditCardPurchase(transaction, zero)
            TransactionType.CREDIT_CARD_PAYMENT -> evaluateCreditCardPayment(transaction, zero)
            TransactionType.REFUND -> evaluateRefund(transaction, zero)
            TransactionType.FD_DEPOSIT -> evaluateFdDeposit(transaction, zero)
            TransactionType.FD_MATURITY_PRINCIPAL -> evaluateFdMaturityPrincipal(transaction, zero)
            TransactionType.FD_INTEREST -> evaluateFdInterest(transaction, zero)
            TransactionType.CASH_WITHDRAWAL -> evaluateCashWithdrawal(transaction, zero)
            TransactionType.BANK_FEE -> evaluateBankFee(transaction, zero)
        }
    }

    fun evaluateAll(transactions: List<LedgerTransaction>): List<AccountingEffect> =
        transactions
            .filterNot { it.isDeleted }
            .map(::evaluate)

    fun summarizePeriod(
        transactions: List<LedgerTransaction>,
        currencyCode: String = Money.DEFAULT_CURRENCY,
    ): PeriodSummary {
        val zero = Money.zero(currencyCode)
        var totalIncome = zero
        var interestIncome = zero
        var totalExpenses = zero
        var totalRefunds = zero
        var internalTransferVolume = zero
        var creditCardSettlementVolume = zero
        val accountDeltas = linkedMapOf<String, Money>()

        for (tx in transactions) {
            if (tx.isDeleted) continue
            require(tx.amount.currencyCode == currencyCode) {
                "Transaction ${tx.id} currency ${tx.amount.currencyCode} does not match summary currency $currencyCode"
            }
            val effect = evaluate(tx)
            totalIncome += effect.incomeDelta
            interestIncome += effect.interestIncomeDelta
            totalExpenses += effect.expenseDelta

            if (tx.type == TransactionType.REFUND) {
                totalRefunds += tx.amount
            }
            if (tx.type == TransactionType.INTERNAL_TRANSFER || tx.type == TransactionType.CASH_WITHDRAWAL) {
                internalTransferVolume += tx.amount
            }
            if (tx.type == TransactionType.CREDIT_CARD_PAYMENT) {
                creditCardSettlementVolume += tx.amount
            }

            for (delta in effect.accountDeltas) {
                val previous = accountDeltas[delta.accountId] ?: zero
                accountDeltas[delta.accountId] = previous + delta.delta
            }
        }

        return PeriodSummary(
            totalIncome = totalIncome,
            interestIncome = interestIncome,
            totalExpenses = totalExpenses,
            totalRefunds = totalRefunds,
            netCashFlow = totalIncome - totalExpenses,
            internalTransferVolume = internalTransferVolume,
            creditCardSettlementVolume = creditCardSettlementVolume,
            accountBalanceDeltas = accountDeltas.toMap(),
        )
    }

    fun calculateAccountBalance(
        openingBalance: Money,
        accountId: String,
        transactions: List<LedgerTransaction>,
    ): Money {
        var balance = openingBalance
        for (effect in evaluateAll(transactions)) {
            for (delta in effect.accountDeltas) {
                if (delta.accountId == accountId) {
                    balance += delta.delta
                }
            }
        }
        return balance
    }

    fun validateRefundAgainstOriginal(
        refund: LedgerTransaction,
        originalExpense: LedgerTransaction,
    ): Boolean {
        if (refund.type != TransactionType.REFUND) return false
        if (refund.direction != TransactionDirection.CREDIT) return false
        val isRefundableType = originalExpense.type == TransactionType.EXPENSE ||
            originalExpense.type == TransactionType.CREDIT_CARD_PURCHASE ||
            originalExpense.type == TransactionType.BANK_FEE
        if (!isRefundableType) return false
        if (refund.amount.currencyCode != originalExpense.amount.currencyCode) return false
        if (refund.amount > originalExpense.amount) return false
        if (refund.linkedTransactionId != null && refund.linkedTransactionId != originalExpense.id) {
            return false
        }
        return true
    }

    private fun evaluateExpense(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.DEBIT) {
            "Expense ${tx.id} must be a DEBIT"
        }
        require(tx.accountType.isAsset && tx.accountType != AccountType.FIXED_DEPOSIT) {
            "Bank/UPI/Cash expense ${tx.id} must use a bank or cash account, got ${tx.accountType}"
        }
        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = tx.amount,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(AccountDelta(tx.accountId, tx.accountType, -tx.amount)),
            isInternalMovement = false,
            notes = "Bank/UPI/cash debit to merchant recorded as expense",
        )
    }

    private fun evaluateIncome(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.CREDIT) {
            "Income ${tx.id} must be a CREDIT"
        }
        require(tx.accountType.isAsset) {
            "Income ${tx.id} must credit an asset account, got ${tx.accountType}"
        }
        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = tx.amount,
            interestIncomeDelta = zero,
            accountDeltas = listOf(AccountDelta(tx.accountId, tx.accountType, tx.amount)),
            isInternalMovement = false,
            notes = "External incoming payment recorded as income",
        )
    }

    private fun evaluateInternalTransfer(tx: LedgerTransaction, zero: Money): AccountingEffect {
        val counterId = requireNotNull(tx.counterAccountId) {
            "Internal transfer ${tx.id} requires a counterAccountId"
        }
        val counterType = requireNotNull(tx.counterAccountType) {
            "Internal transfer ${tx.id} requires a counterAccountType"
        }
        require(counterId != tx.accountId) {
            "Internal transfer ${tx.id} source and destination accounts must differ"
        }
        require(tx.accountType.isAsset && counterType.isAsset) {
            "Internal transfer ${tx.id} must move between own asset accounts"
        }

        val deltas = if (tx.direction == TransactionDirection.DEBIT) {
            listOf(
                AccountDelta(tx.accountId, tx.accountType, -tx.amount),
                AccountDelta(counterId, counterType, tx.amount),
            )
        } else {
            listOf(
                AccountDelta(tx.accountId, tx.accountType, tx.amount),
                AccountDelta(counterId, counterType, -tx.amount),
            )
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = deltas,
            isInternalMovement = true,
            notes = "Internal transfer between own accounts (no expense, no income)",
        )
    }

    private fun evaluateCreditCardPurchase(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.accountType == AccountType.CREDIT_CARD) {
            "Credit card purchase ${tx.id} must belong to a CREDIT_CARD account, got ${tx.accountType}"
        }
        require(tx.direction == TransactionDirection.DEBIT) {
            "Credit card purchase ${tx.id} must be a DEBIT"
        }
        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = tx.amount,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(AccountDelta(tx.accountId, AccountType.CREDIT_CARD, tx.amount)),
            isInternalMovement = false,
            notes = "Credit card purchase recorded as expense with matching liability increase",
        )
    }

    private fun evaluateCreditCardPayment(tx: LedgerTransaction, zero: Money): AccountingEffect {
        val counterId = requireNotNull(tx.counterAccountId) {
            "Credit card payment ${tx.id} requires counterAccountId"
        }
        val counterType = requireNotNull(tx.counterAccountType) {
            "Credit card payment ${tx.id} requires counterAccountType"
        }

        val deltas = when {
            tx.accountType.isAsset && counterType == AccountType.CREDIT_CARD -> {
                require(tx.direction == TransactionDirection.DEBIT) {
                    "Credit card payment ${tx.id} from asset account must be a DEBIT"
                }
                listOf(
                    AccountDelta(tx.accountId, tx.accountType, -tx.amount),
                    AccountDelta(counterId, AccountType.CREDIT_CARD, -tx.amount),
                )
            }
            tx.accountType == AccountType.CREDIT_CARD && counterType.isAsset -> {
                require(tx.direction == TransactionDirection.CREDIT) {
                    "Credit card payment ${tx.id} recorded on card account must be a CREDIT"
                }
                listOf(
                    AccountDelta(tx.accountId, AccountType.CREDIT_CARD, -tx.amount),
                    AccountDelta(counterId, counterType, -tx.amount),
                )
            }
            else -> throw IllegalArgumentException(
                "Credit card payment ${tx.id} must link an asset account and a CREDIT_CARD account"
            )
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = deltas,
            isInternalMovement = true,
            notes = "Credit card liability settlement (no second expense)",
        )
    }

    private fun evaluateRefund(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.CREDIT) {
            "Refund ${tx.id} must be a CREDIT"
        }
        val accountDelta = when {
            tx.accountType == AccountType.CREDIT_CARD ->
                AccountDelta(tx.accountId, AccountType.CREDIT_CARD, -tx.amount)
            tx.accountType.isAsset ->
                AccountDelta(tx.accountId, tx.accountType, tx.amount)
            else -> throw IllegalArgumentException(
                "Refund ${tx.id} unsupported for account type ${tx.accountType}"
            )
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = -tx.amount,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(accountDelta),
            isInternalMovement = false,
            adjustsExpenseTransactionId = tx.linkedTransactionId,
            notes = "Refund reverses or adjusts original expense (not unrelated income)",
        )
    }

    private fun evaluateFdDeposit(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.DEBIT) {
            "FD deposit ${tx.id} must be a DEBIT from bank account"
        }
        require(tx.accountType.isBankAccount) {
            "FD deposit ${tx.id} source must be a bank account, got ${tx.accountType}"
        }
        val fdAccountId = requireNotNull(tx.counterAccountId) {
            "FD deposit ${tx.id} requires counterAccountId for the fixed deposit"
        }
        require(tx.counterAccountType == AccountType.FIXED_DEPOSIT) {
            "FD deposit ${tx.id} destination must be FIXED_DEPOSIT, got ${tx.counterAccountType}"
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(
                AccountDelta(tx.accountId, tx.accountType, -tx.amount),
                AccountDelta(fdAccountId, AccountType.FIXED_DEPOSIT, tx.amount),
            ),
            isInternalMovement = true,
            notes = "FD deposit moves principal from bank asset to FD asset (never spending)",
        )
    }

    private fun evaluateFdMaturityPrincipal(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.DEBIT) {
            "FD maturity principal ${tx.id} must be a DEBIT from FD account"
        }
        require(tx.accountType == AccountType.FIXED_DEPOSIT) {
            "FD maturity principal ${tx.id} source must be FIXED_DEPOSIT, got ${tx.accountType}"
        }
        val receivingAccountId = requireNotNull(tx.counterAccountId) {
            "FD maturity principal ${tx.id} requires counterAccountId for receiving bank account"
        }
        val receivingType = requireNotNull(tx.counterAccountType) {
            "FD maturity principal ${tx.id} requires counterAccountType"
        }
        require(receivingType.isBankAccount) {
            "FD maturity principal ${tx.id} destination must be a bank account, got $receivingType"
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(
                AccountDelta(tx.accountId, AccountType.FIXED_DEPOSIT, -tx.amount),
                AccountDelta(receivingAccountId, receivingType, tx.amount),
            ),
            isInternalMovement = true,
            notes = "FD maturity principal returned from FD asset to bank asset (not new income)",
        )
    }

    private fun evaluateFdInterest(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.CREDIT) {
            "FD interest ${tx.id} must be a CREDIT"
        }
        require(tx.accountType.isAsset) {
            "FD interest ${tx.id} must credit an asset account, got ${tx.accountType}"
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = tx.amount,
            interestIncomeDelta = tx.amount,
            accountDeltas = listOf(AccountDelta(tx.accountId, tx.accountType, tx.amount)),
            isInternalMovement = false,
            notes = "FD interest credited as separate interest income",
        )
    }

    private fun evaluateCashWithdrawal(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.DEBIT) {
            "Cash withdrawal ${tx.id} must be a DEBIT from bank account"
        }
        require(tx.accountType.isBankAccount) {
            "Cash withdrawal ${tx.id} source must be a bank account, got ${tx.accountType}"
        }
        val cashAccountId = requireNotNull(tx.counterAccountId) {
            "Cash withdrawal ${tx.id} requires counterAccountId for tracked cash account"
        }
        require(tx.counterAccountType == AccountType.CASH) {
            "Cash withdrawal ${tx.id} destination must be CASH, got ${tx.counterAccountType}"
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = zero,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(
                AccountDelta(tx.accountId, tx.accountType, -tx.amount),
                AccountDelta(cashAccountId, AccountType.CASH, tx.amount),
            ),
            isInternalMovement = true,
            notes = "Cash withdrawal transferred from bank to tracked cash (not consumption)",
        )
    }

    private fun evaluateBankFee(tx: LedgerTransaction, zero: Money): AccountingEffect {
        require(tx.direction == TransactionDirection.DEBIT) {
            "Bank fee ${tx.id} must be a DEBIT"
        }
        val accountDelta = when {
            tx.accountType == AccountType.CREDIT_CARD ->
                AccountDelta(tx.accountId, AccountType.CREDIT_CARD, tx.amount)
            tx.accountType.isAsset ->
                AccountDelta(tx.accountId, tx.accountType, -tx.amount)
            else -> throw IllegalArgumentException(
                "Bank fee ${tx.id} unsupported for account type ${tx.accountType}"
            )
        }

        return AccountingEffect(
            transactionId = tx.id,
            transactionType = tx.type,
            expenseDelta = tx.amount,
            incomeDelta = zero,
            interestIncomeDelta = zero,
            accountDeltas = listOf(accountDelta),
            isInternalMovement = false,
            notes = "Bank fee or GST recorded as expense linked to account",
        )
    }
}
