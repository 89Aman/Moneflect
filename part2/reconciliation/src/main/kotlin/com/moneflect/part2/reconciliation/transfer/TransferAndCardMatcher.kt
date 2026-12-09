package com.moneflect.part2.reconciliation.transfer

import com.moneflect.part2.contracts.model.AccountDescriptor
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.ReconciliationState
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.repository.TransactionRepository
import kotlin.math.abs

data class TransferMatchOutcome(
    val resolvedAccountId: String?,
    val resolvedType: TransactionType,
    val counterpartyAccountId: String?,
    val reconciliationState: ReconciliationState,
    val linkedCounterpartTransaction: NormalizedTransaction? = null,
)

/**
 * Step 4 of the Part 2 reconciliation pipeline.
 * Detects own-account internal transfers and credit card bill repayments so they never
 * double-count as income or expenses.
 */
class TransferAndCardMatcher(
    private val accountsProvider: () -> List<AccountDescriptor>,
    private val transactionRepository: TransactionRepository,
    private val transferWindowMillis: Long = 24L * 60L * 60L * 1000L, // 24 hours for bank-to-bank transfer
    private val cardRepaymentWindowMillis: Long = 72L * 60L * 60L * 1000L, // 72 hours for card bill settlement
) {

    private val cardBillerPattern = Regex(
        pattern = """\b(credit\s*card|card\s*bill|cred\b|billdesk.*card|sbi\s*card|hdfc\s*card|icici\s*card|axis\s*card)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val ownTransferPattern = Regex(
        pattern = """\b(self\s*transfer|own\s*account|own\s*a/c|internal\s*transfer)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    suspend fun classifyAndMatch(
        candidate: ParsedEventCandidate,
        nowEpochMillis: Long,
    ): TransferMatchOutcome {
        val accounts = accountsProvider()
        val accountById = accounts.associateBy { it.id }
        val resolvedAccount = resolveAccount(candidate.maskedAccountSuffix, accounts)

        // 1. Check for opposing-leg counterpart already in the ledger (same amount, currency, opposite direction).
        val counterpart = findCounterpartTransaction(candidate, resolvedAccount, accountById)
        if (counterpart != null) {
            val counterpartAccount = counterpart.accountId?.let(accountById::get)
            val isCardRepayment = (resolvedAccount?.isCreditCard == true && counterpartAccount?.isCreditCard == false) ||
                (resolvedAccount?.isCreditCard == false && counterpartAccount?.isCreditCard == true) ||
                candidate.inferredType == TransactionType.CREDIT_CARD_REPAYMENT ||
                counterpart.type == TransactionType.CREDIT_CARD_REPAYMENT

            val linkedType = if (isCardRepayment) {
                TransactionType.CREDIT_CARD_REPAYMENT
            } else {
                TransactionType.INTERNAL_TRANSFER
            }

            val updatedCounterpart = counterpart.copy(
                type = linkedType,
                counterpartyAccountId = counterpart.counterpartyAccountId ?: resolvedAccount?.id,
                reconciliationState = ReconciliationState.TRANSFER_LINKED,
                updatedAtEpochMillis = nowEpochMillis,
            )

            return TransferMatchOutcome(
                resolvedAccountId = resolvedAccount?.id,
                resolvedType = linkedType,
                counterpartyAccountId = counterpart.accountId,
                reconciliationState = ReconciliationState.TRANSFER_LINKED,
                linkedCounterpartTransaction = updatedCounterpart,
            )
        }

        // 2. Single-leg detection for credit card repayment from bank debit or credit card credit.
        if (candidate.inferredType == TransactionType.CREDIT_CARD_REPAYMENT ||
            isCardBillPaymentCue(candidate, resolvedAccount)
        ) {
            val targetCard = findMentionedCreditCard(candidate, accounts, resolvedAccount?.id)
            return TransferMatchOutcome(
                resolvedAccountId = resolvedAccount?.id,
                resolvedType = TransactionType.CREDIT_CARD_REPAYMENT,
                counterpartyAccountId = targetCard?.id,
                reconciliationState = ReconciliationState.UNRECONCILED,
            )
        }

        // 3. Single-leg detection for credit card purchase (DEBIT on a known credit card).
        if (resolvedAccount?.isCreditCard == true && candidate.direction == TransactionDirection.DEBIT) {
            val type = when (candidate.inferredType) {
                TransactionType.BANK_FEE -> TransactionType.BANK_FEE
                else -> TransactionType.CREDIT_CARD_PURCHASE
            }
            return TransferMatchOutcome(
                resolvedAccountId = resolvedAccount.id,
                resolvedType = type,
                counterpartyAccountId = null,
                reconciliationState = ReconciliationState.UNRECONCILED,
            )
        }

        // 4. Single-leg detection for own-account transfer (merchant mentions another own account or self transfer).
        val mentionedOwnAccount = findMentionedOtherAccount(candidate, accounts, resolvedAccount?.id)
        if (mentionedOwnAccount != null ||
            candidate.inferredType == TransactionType.INTERNAL_TRANSFER ||
            ownTransferPattern.containsMatchIn(candidate.merchant)
        ) {
            val isCardTarget = mentionedOwnAccount?.isCreditCard == true || resolvedAccount?.isCreditCard == true
            return TransferMatchOutcome(
                resolvedAccountId = resolvedAccount?.id,
                resolvedType = if (isCardTarget) TransactionType.CREDIT_CARD_REPAYMENT else TransactionType.INTERNAL_TRANSFER,
                counterpartyAccountId = mentionedOwnAccount?.id,
                reconciliationState = ReconciliationState.UNRECONCILED,
            )
        }

        // 5. Default: preserve deterministic inferred type.
        return TransferMatchOutcome(
            resolvedAccountId = resolvedAccount?.id,
            resolvedType = candidate.inferredType,
            counterpartyAccountId = null,
            reconciliationState = ReconciliationState.UNRECONCILED,
        )
    }

    private suspend fun findCounterpartTransaction(
        candidate: ParsedEventCandidate,
        resolvedAccount: AccountDescriptor?,
        accountById: Map<String, AccountDescriptor>,
    ): NormalizedTransaction? {
        val window = maxOf(transferWindowMillis, cardRepaymentWindowMillis)
        val nearby = transactionRepository.findByTimeWindow(
            startEpochMillis = candidate.occurredAtEpochMillis - window,
            endEpochMillis = candidate.occurredAtEpochMillis + window,
        ).filter { !it.isSoftDeleted }

        return nearby.firstOrNull { existing ->
            if (existing.amountMinor != candidate.amountMinor) return@firstOrNull false
            if (!existing.currency.equals(candidate.currency, ignoreCase = true)) return@firstOrNull false
            if (existing.direction == candidate.direction) return@firstOrNull false

            // Must belong to two distinct known own accounts (or one explicitly marked card repayment / transfer).
            val existingAccount = existing.accountId?.let(accountById::get)
            val distinctKnownAccounts = resolvedAccount != null && existingAccount != null &&
                resolvedAccount.id != existingAccount.id
            if (!distinctKnownAccounts) return@firstOrNull false

            val isCardPair = resolvedAccount.isCreditCard != existingAccount.isCreditCard
            val maxAllowedDelta = if (isCardPair) cardRepaymentWindowMillis else transferWindowMillis

            val sameRef = !candidate.referenceId.isNullOrBlank() &&
                !existing.referenceId.isNullOrBlank() &&
                candidate.referenceId.equals(existing.referenceId, ignoreCase = true)

            sameRef || abs(existing.occurredAtEpochMillis - candidate.occurredAtEpochMillis) <= maxAllowedDelta
        }
    }

    private fun resolveAccount(
        maskedSuffix: String?,
        accounts: List<AccountDescriptor>,
    ): AccountDescriptor? {
        if (maskedSuffix.isNullOrBlank()) return null
        val normalized = maskedSuffix.takeLast(4)
        return accounts.firstOrNull { it.maskedSuffix?.takeLast(4) == normalized }
    }

    private fun isCardBillPaymentCue(
        candidate: ParsedEventCandidate,
        resolvedAccount: AccountDescriptor?,
    ): Boolean {
        val text = "${candidate.merchant} ${candidate.description.orEmpty()}"
        if (resolvedAccount?.isCreditCard == true && candidate.direction == TransactionDirection.CREDIT) {
            return candidate.inferredType != TransactionType.REFUND
        }
        return candidate.direction == TransactionDirection.DEBIT && cardBillerPattern.containsMatchIn(text)
    }

    private fun findMentionedCreditCard(
        candidate: ParsedEventCandidate,
        accounts: List<AccountDescriptor>,
        excludeAccountId: String?,
    ): AccountDescriptor? {
        val text = "${candidate.merchant} ${candidate.description.orEmpty()}".lowercase()
        return accounts.firstOrNull { acct ->
            val suffix = acct.maskedSuffix
            acct.isCreditCard && acct.id != excludeAccountId && (
                (!suffix.isNullOrBlank() && text.contains(suffix.takeLast(4))) ||
                    text.contains(acct.name.lowercase())
                )
        }
    }

    private fun findMentionedOtherAccount(
        candidate: ParsedEventCandidate,
        accounts: List<AccountDescriptor>,
        excludeAccountId: String?,
    ): AccountDescriptor? {
        val text = "${candidate.merchant} ${candidate.description.orEmpty()}".lowercase()
        return accounts.firstOrNull { acct ->
            val suffix = acct.maskedSuffix
            acct.id != excludeAccountId &&
                !suffix.isNullOrBlank() &&
                text.contains(suffix.takeLast(4))
        }
    }
}
