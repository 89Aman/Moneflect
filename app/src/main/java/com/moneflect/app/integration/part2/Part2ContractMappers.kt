package com.moneflect.app.integration.part2

import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.ReconciliationStates
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import com.moneflect.app.data.local.entity.TransactionSourceTypes
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.part2.contracts.model.AccountDescriptor
import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.ReconciliationState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionSource
import com.moneflect.part2.contracts.model.TransactionType

internal fun TransactionEntity.toPart2Model(): NormalizedTransaction {
    val mappedDirection = when (direction.uppercase()) {
        TransactionDirections.CREDIT -> TransactionDirection.CREDIT
        else -> TransactionDirection.DEBIT
    }
    val mappedCatState = when (categorizationState.uppercase()) {
        CategorizationStates.USER_CONFIRMED -> CategorizationState.USER_CONFIRMED
        CategorizationStates.AUTO_RULE -> CategorizationState.RULE_MATCHED
        CategorizationStates.AI_SUGGESTED -> CategorizationState.AI_SUGGESTED
        else -> CategorizationState.NEEDS_USER_INPUT
    }
    val mappedRecState = when (reconciliationState.uppercase()) {
        ReconciliationStates.RECONCILED -> ReconciliationState.MATCHED
        ReconciliationStates.DUPLICATE_SUSPECTED,
        ReconciliationStates.MISMATCH,
        -> ReconciliationState.NEEDS_REVIEW
        else -> ReconciliationState.UNRECONCILED
    }
    return NormalizedTransaction(
        id = id,
        amountMinor = amountMinor,
        currency = currency,
        direction = mappedDirection,
        type = mapPart1TypeToPart2(transactionType),
        merchant = merchantOrDescription.ifBlank { "Transaction" },
        description = notes,
        categoryId = categoryId,
        userConfirmedCategoryId = if (mappedCatState == CategorizationState.USER_CONFIRMED) categoryId else null,
        accountId = accountId,
        counterpartyAccountId = counterpartyAccountId,
        referenceId = sourceReference,
        occurredAtEpochMillis = transactionDate,
        primarySourceType = mapPart1SourceToPart2(sourceType),
        primarySourceReference = sourceReference,
        categorizationState = mappedCatState,
        reconciliationState = mappedRecState,
        isSoftDeleted = isDeleted,
        createdAtEpochMillis = createdAt,
        updatedAtEpochMillis = updatedAt,
    )
}

internal fun NormalizedTransaction.toPart1Entity(
    resolvedAccountId: String,
    existing: TransactionEntity? = null,
): TransactionEntity {
    val mappedDirection = when (direction) {
        TransactionDirection.CREDIT -> TransactionDirections.CREDIT
        TransactionDirection.DEBIT -> TransactionDirections.DEBIT
    }
    val mappedCatState = when (categorizationState) {
        CategorizationState.USER_CONFIRMED -> CategorizationStates.USER_CONFIRMED
        CategorizationState.RULE_MATCHED -> CategorizationStates.AUTO_RULE
        CategorizationState.AI_SUGGESTED -> CategorizationStates.AI_SUGGESTED
        CategorizationState.UNCATEGORIZED,
        CategorizationState.NEEDS_USER_INPUT,
        -> CategorizationStates.NEEDS_REVIEW
    }
    val mappedRecState = when (reconciliationState) {
        ReconciliationState.MATCHED,
        ReconciliationState.DUPLICATE_MERGED,
        ReconciliationState.TRANSFER_LINKED,
        -> ReconciliationStates.RECONCILED
        ReconciliationState.NEEDS_REVIEW -> ReconciliationStates.MISMATCH
        ReconciliationState.UNRECONCILED -> ReconciliationStates.UNRECONCILED
    }
    return TransactionEntity(
        id = id,
        amountMinor = amountMinor,
        currency = currency,
        direction = mappedDirection,
        transactionType = mapPart2TypeToPart1(type, direction),
        merchantOrDescription = merchant,
        categoryId = effectiveCategoryId,
        accountId = resolvedAccountId,
        counterpartyAccountId = counterpartyAccountId,
        creditCardId = existing?.creditCardId,
        relatedTransactionId = existing?.relatedTransactionId,
        transactionDate = occurredAtEpochMillis,
        sourceType = mapPart2SourceToPart1(primarySourceType),
        sourceReference = referenceId ?: primarySourceReference,
        categorizationState = mappedCatState,
        reconciliationState = mappedRecState,
        notes = description ?: existing?.notes,
        tags = existing?.tags,
        isRecurring = existing?.isRecurring ?: false,
        isDeleted = isSoftDeleted,
        createdAt = existing?.createdAt ?: createdAtEpochMillis,
        updatedAt = updatedAtEpochMillis,
    )
}

internal fun TransactionSourceEntity.toPart2Model(): TransactionSource =
    TransactionSource(
        id = id,
        transactionId = transactionId,
        sourceType = mapPart1SourceToPart2(sourceType),
        sourceMessageId = externalSourceId,
        bankReferenceId = bankReferenceId,
        capturedAtEpochMillis = ingestedAt,
    )

internal fun TransactionSource.toPart1Entity(): TransactionSourceEntity =
    TransactionSourceEntity(
        id = id,
        transactionId = transactionId,
        sourceType = mapPart2SourceToPart1(sourceType),
        externalSourceId = sourceMessageId,
        bankReferenceId = bankReferenceId,
        sourceTimestamp = capturedAtEpochMillis,
        ingestedAt = capturedAtEpochMillis,
    )

internal fun MerchantRuleEntity.toPart2Model(): MerchantRule =
    MerchantRule(
        id = id,
        merchantPattern = merchantPattern,
        categoryId = categoryId,
        isUserApproved = isUserApproved,
        priority = priority,
        createdAtEpochMillis = createdAt,
        updatedAtEpochMillis = updatedAt,
    )

internal fun MerchantRule.toPart1Entity(): MerchantRuleEntity =
    MerchantRuleEntity(
        id = id,
        merchantPattern = merchantPattern,
        matchType = "CONTAINS",
        categoryId = categoryId,
        isUserApproved = isUserApproved,
        priority = priority,
        createdAt = createdAtEpochMillis,
        updatedAt = updatedAtEpochMillis,
    )

internal fun CategoryEntity.toPart2Model(): Category =
    Category(
        id = id,
        name = name,
        parentId = parentCategoryId,
        isSystem = isSystem,
    )

internal fun Category.toPart1Entity(nowMillis: Long): CategoryEntity =
    CategoryEntity(
        id = id,
        name = name,
        parentCategoryId = parentId,
        iconKey = "category",
        isSystem = isSystem,
        createdAt = nowMillis,
    )

internal fun AuditEventEntity.toPart2Model(): AuditEvent =
    AuditEvent(
        id = id,
        entityType = entityType,
        entityId = entityId,
        action = action,
        actor = actor,
        summary = newValueSummary ?: reason ?: action,
        createdAtEpochMillis = createdAt,
    )

internal fun AuditEvent.toPart1Entity(): AuditEventEntity =
    AuditEventEntity(
        id = id,
        entityType = entityType,
        entityId = entityId,
        action = action,
        newValueSummary = summary,
        actor = actor,
        createdAt = createdAtEpochMillis,
    )

internal fun AccountEntity.toPart2Descriptor(): AccountDescriptor =
    AccountDescriptor(
        id = id,
        name = nickname,
        maskedSuffix = maskedIdentifier?.takeLast(4),
        isCreditCard = accountType == AccountTypes.MANUAL_DEBT,
        currency = currency,
    )

internal fun CreditCardEntity.toPart2Descriptor(): AccountDescriptor =
    AccountDescriptor(
        id = id,
        name = nickname,
        maskedSuffix = maskedIdentifier?.takeLast(4),
        isCreditCard = true,
        currency = currency,
    )

private fun mapPart1TypeToPart2(type: String): TransactionType = when (type.uppercase()) {
    TransactionTypes.EXPENSE -> TransactionType.EXPENSE
    TransactionTypes.INCOME -> TransactionType.INCOME
    TransactionTypes.INTERNAL_TRANSFER -> TransactionType.INTERNAL_TRANSFER
    TransactionTypes.CREDIT_CARD_PURCHASE -> TransactionType.CREDIT_CARD_PURCHASE
    TransactionTypes.CREDIT_CARD_PAYMENT -> TransactionType.CREDIT_CARD_REPAYMENT
    TransactionTypes.REFUND -> TransactionType.REFUND
    TransactionTypes.FD_DEPOSIT -> TransactionType.FD_DEPOSIT
    TransactionTypes.FD_MATURITY_PRINCIPAL -> TransactionType.FD_MATURITY
    TransactionTypes.FD_INTEREST -> TransactionType.INTEREST_INCOME
    TransactionTypes.CASH_WITHDRAWAL -> TransactionType.CASH_WITHDRAWAL
    TransactionTypes.BANK_FEE -> TransactionType.BANK_FEE
    else -> TransactionType.UNKNOWN
}

private fun mapPart2TypeToPart1(type: TransactionType, direction: TransactionDirection): String =
    when (type) {
        TransactionType.EXPENSE -> TransactionTypes.EXPENSE
        TransactionType.INCOME -> TransactionTypes.INCOME
        TransactionType.INTERNAL_TRANSFER -> TransactionTypes.INTERNAL_TRANSFER
        TransactionType.CREDIT_CARD_PURCHASE -> TransactionTypes.CREDIT_CARD_PURCHASE
        TransactionType.CREDIT_CARD_REPAYMENT -> TransactionTypes.CREDIT_CARD_PAYMENT
        TransactionType.REFUND -> TransactionTypes.REFUND
        TransactionType.FD_DEPOSIT -> TransactionTypes.FD_DEPOSIT
        TransactionType.FD_MATURITY -> TransactionTypes.FD_MATURITY_PRINCIPAL
        TransactionType.INTEREST_INCOME -> TransactionTypes.FD_INTEREST
        TransactionType.CASH_WITHDRAWAL -> TransactionTypes.CASH_WITHDRAWAL
        TransactionType.BANK_FEE -> TransactionTypes.BANK_FEE
        TransactionType.UNKNOWN -> if (direction == TransactionDirection.CREDIT) {
            TransactionTypes.INCOME
        } else {
            TransactionTypes.EXPENSE
        }
    }

internal fun mapPart1SourceToPart2(source: String): SourceType = when (source.uppercase()) {
    TransactionSourceTypes.GMAIL -> SourceType.GMAIL
    TransactionSourceTypes.NOTIFICATION -> SourceType.NOTIFICATION
    "STATEMENT_CSV", TransactionSourceTypes.IMPORTED_FILE -> SourceType.STATEMENT_CSV
    "STATEMENT_PDF" -> SourceType.STATEMENT_PDF
    "CIBIL_PDF" -> SourceType.CIBIL_PDF
    else -> SourceType.MANUAL
}

internal fun mapPart2SourceToPart1(source: SourceType): String = when (source) {
    SourceType.MANUAL -> TransactionSourceTypes.MANUAL
    SourceType.GMAIL -> TransactionSourceTypes.GMAIL
    SourceType.NOTIFICATION -> TransactionSourceTypes.NOTIFICATION
    SourceType.STATEMENT_CSV,
    SourceType.STATEMENT_PDF,
    SourceType.CIBIL_PDF,
    -> TransactionSourceTypes.IMPORTED_FILE
}
