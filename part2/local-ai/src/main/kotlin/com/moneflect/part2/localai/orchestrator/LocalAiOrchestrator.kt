package com.moneflect.part2.localai.orchestrator

import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.FixedDepositNotice
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.service.AiCategorySuggestion
import com.moneflect.part2.contracts.service.LocalAiFallbackService
import com.moneflect.part2.localai.privacy.SanitizationResult
import com.moneflect.part2.localai.privacy.SensitiveDataSanitizer
import com.moneflect.part2.localai.runtime.FallbackReason
import com.moneflect.part2.localai.runtime.LocalAiResult
import com.moneflect.part2.localai.runtime.ManagedLiteRtLmEngine
import com.moneflect.part2.localai.validation.AiOutputValidator
import com.moneflect.part2.localai.validation.LocalQaAnswer
import com.moneflect.part2.localai.validation.ValidationOutcome
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Immutable read-only financial summary computed by local SQL queries.
 * Passed to the local AI for read-only Q&A without ever granting ledger write access.
 */
@Serializable
data class LocalFinancialSummary(
    val periodLabel: String,
    val currency: String = "INR",
    val totalIncomeMinor: Long,
    val totalExpenseMinor: Long,
    val netSavingsMinor: Long,
    val categoryTotalsMinor: Map<String, Long> = emptyMap(),
    val topMerchantsMinor: Map<String, Long> = emptyMap(),
    val accountBalancesMinor: Map<String, Long> = emptyMap(),
    val fixedDepositTotalMinor: Long = 0L,
    val creditCardOutstandingMinor: Long = 0L,
) {
    init {
        require(periodLabel.isNotBlank()) { "periodLabel must not be blank" }
        require(currency.isNotBlank()) { "currency must not be blank" }
    }
}

/**
 * Read-only provider of local SQL financial summaries for on-device Q&A.
 * Intentionally exposes zero write or mutation operations.
 */
fun interface ReadOnlySummaryProvider {
    suspend fun loadSummary(periodLabel: String): LocalFinancialSummary
}

/**
 * Strict Local AI Boundary & Fallback Orchestrator implementing [LocalAiFallbackService].
 *
 * Guarantees:
 * - Invoked ONLY as a fallback for ambiguous parsing/categorization, FD notice extraction,
 *   or read-only Q&A over local SQL summaries.
 * - Executes exclusively on the engine's background coroutine dispatcher.
 * - Zero external LLM API calls; zero direct ledger write access.
 * - Blocks/redacts OTPs, PINs, passwords, CVVs, and full card PANs before any model invocation.
 * - Validates every model output against strict JSON schemas and deterministic financial sanity checks.
 * - Falls back cleanly when the model is missing, disabled, offline, or under low memory.
 */
class LocalAiOrchestrator(
    private val engine: ManagedLiteRtLmEngine,
    private val validator: AiOutputValidator = AiOutputValidator(),
) : LocalAiFallbackService {

    private val promptJson = Json { prettyPrint = false }

    override suspend fun isAvailable(): Boolean = engine.isReadyForInference()

    override suspend fun suggestCategory(
        merchant: String,
        amountMinor: Long,
        currency: String,
        direction: TransactionDirection,
        availableCategories: List<Category>,
    ): AiCategorySuggestion? = when (
        val result = suggestCategoryResult(
            merchant = merchant,
            amountMinor = amountMinor,
            currency = currency,
            direction = direction,
            availableCategories = availableCategories,
        )
    ) {
        is LocalAiResult.Success -> result.value
        is LocalAiResult.Fallback -> null
    }

    suspend fun suggestCategoryResult(
        merchant: String,
        amountMinor: Long,
        currency: String,
        direction: TransactionDirection,
        availableCategories: List<Category>,
    ): LocalAiResult<AiCategorySuggestion> {
        if (availableCategories.isEmpty()) {
            return LocalAiResult.Fallback(
                FallbackReason.INVALID_MODEL_OUTPUT,
                "No available categories provided",
            )
        }

        val sanitizedMerchant = when (val s = SensitiveDataSanitizer.sanitizeForLocalAi(merchant)) {
            is SanitizationResult.Blocked -> {
                return LocalAiResult.Fallback(FallbackReason.SENSITIVE_CONTENT_BLOCKED, s.reason)
            }
            is SanitizationResult.Sanitized -> s.redactedText
        }

        val categoryList = availableCategories.joinToString(separator = ", ") { "${it.id}:${it.name}" }
        val prompt = buildString {
            append("Task: Suggest one categoryId from the allowed list for this transaction. ")
            append("Respond strictly with JSON: {\"categoryId\":\"...\",\"confidence\":0.0,\"rationale\":\"...\"}.\n")
            append("Merchant: ").append(sanitizedMerchant).append('\n')
            append("AmountMinor: ").append(amountMinor).append(' ').append(currency).append('\n')
            append("Direction: ").append(direction.name).append('\n')
            append("AllowedCategories: [").append(categoryList).append(']')
        }

        return when (val raw = engine.generate(prompt)) {
            is LocalAiResult.Fallback -> raw
            is LocalAiResult.Success -> when (
                val validated = validator.validateCategorySuggestion(raw.value, availableCategories)
            ) {
                is ValidationOutcome.Valid -> LocalAiResult.Success(validated.value)
                is ValidationOutcome.Invalid -> LocalAiResult.Fallback(
                    FallbackReason.INVALID_MODEL_OUTPUT,
                    validated.reason,
                )
            }
        }
    }

    /**
     * Enforces the fallback-only rule: if the deterministic parser already produced an unambiguous
     * [deterministicCandidate], returns it immediately without ever invoking the local AI runtime.
     */
    suspend fun parseIfAmbiguous(
        deterministicCandidate: ParsedEventCandidate?,
        redactedSummary: String,
        sourceType: SourceType,
        receivedAtEpochMillis: Long,
        eventId: String = "ai-evt-${UUID.randomUUID()}",
        sourceMessageId: String = eventId,
        sourceOrigin: String = sourceType.name.lowercase(),
    ): LocalAiResult<ParsedEventCandidate> {
        if (deterministicCandidate != null && !deterministicCandidate.isAmbiguous) {
            return LocalAiResult.Fallback(
                FallbackReason.NOT_AMBIGUOUS,
                "Deterministic parser already succeeded unambiguously; local AI skipped",
            )
        }
        return parseAmbiguousEventResult(
            redactedSummary = redactedSummary,
            sourceType = sourceType,
            receivedAtEpochMillis = receivedAtEpochMillis,
            eventId = eventId,
            sourceMessageId = sourceMessageId,
            sourceOrigin = sourceOrigin,
        )
    }

    override suspend fun parseAmbiguousEvent(
        redactedSummary: String,
        sourceType: SourceType,
        receivedAtEpochMillis: Long,
    ): ParsedEventCandidate? = when (
        val result = parseAmbiguousEventResult(
            redactedSummary = redactedSummary,
            sourceType = sourceType,
            receivedAtEpochMillis = receivedAtEpochMillis,
        )
    ) {
        is LocalAiResult.Success -> result.value
        is LocalAiResult.Fallback -> null
    }

    suspend fun parseAmbiguousEventResult(
        redactedSummary: String,
        sourceType: SourceType,
        receivedAtEpochMillis: Long,
        eventId: String = "ai-evt-${UUID.randomUUID()}",
        sourceMessageId: String = eventId,
        sourceOrigin: String = sourceType.name.lowercase(),
    ): LocalAiResult<ParsedEventCandidate> {
        val sanitized = when (val s = SensitiveDataSanitizer.sanitizeForLocalAi(redactedSummary)) {
            is SanitizationResult.Blocked -> {
                return LocalAiResult.Fallback(FallbackReason.SENSITIVE_CONTENT_BLOCKED, s.reason)
            }
            is SanitizationResult.Sanitized -> s.redactedText
        }

        val prompt = buildString {
            append("Task: Extract structured transaction fields from this ambiguous financial message. ")
            append("Respond strictly with JSON: {\"amountMinor\":100,\"currency\":\"INR\",\"direction\":\"DEBIT\",")
            append("\"inferredType\":\"EXPENSE\",\"merchant\":\"...\",\"maskedAccountSuffix\":\"1234\",")
            append("\"referenceId\":\"...\",\"confidence\":0.8}.\n")
            append("SourceType: ").append(sourceType.name).append('\n')
            append("ReceivedAtEpochMillis: ").append(receivedAtEpochMillis).append('\n')
            append("Message: ").append(sanitized)
        }

        return when (val raw = engine.generate(prompt)) {
            is LocalAiResult.Fallback -> raw
            is LocalAiResult.Success -> when (
                val validated = validator.validateParsedEventCandidate(
                    rawModelOutput = raw.value,
                    eventId = eventId,
                    sourceType = sourceType,
                    sourceMessageId = sourceMessageId,
                    sourceOrigin = sourceOrigin,
                    receivedAtEpochMillis = receivedAtEpochMillis,
                )
            ) {
                is ValidationOutcome.Valid -> LocalAiResult.Success(validated.value)
                is ValidationOutcome.Invalid -> LocalAiResult.Fallback(
                    FallbackReason.INVALID_MODEL_OUTPUT,
                    validated.reason,
                )
            }
        }
    }

    override suspend fun extractFixedDepositNotice(
        redactedText: String,
    ): FixedDepositNotice? = when (val result = extractFixedDepositNoticeResult(redactedText)) {
        is LocalAiResult.Success -> result.value
        is LocalAiResult.Fallback -> null
    }

    suspend fun extractFixedDepositNoticeResult(
        redactedText: String,
    ): LocalAiResult<FixedDepositNotice> {
        val sanitized = when (val s = SensitiveDataSanitizer.sanitizeForLocalAi(redactedText)) {
            is SanitizationResult.Blocked -> {
                return LocalAiResult.Fallback(FallbackReason.SENSITIVE_CONTENT_BLOCKED, s.reason)
            }
            is SanitizationResult.Sanitized -> s.redactedText
        }

        val prompt = buildString {
            append("Task: Extract fixed deposit notice details. ")
            append("Respond strictly with JSON: {\"bankName\":\"...\",\"principalMinor\":1000000,")
            append("\"interestRatePercent\":7.25,\"startEpochMillis\":1700000000000,")
            append("\"maturityEpochMillis\":1731536000000,\"maturityValueMinor\":1072500,\"currency\":\"INR\"}.\n")
            append("Notice: ").append(sanitized)
        }

        return when (val raw = engine.generate(prompt)) {
            is LocalAiResult.Fallback -> raw
            is LocalAiResult.Success -> when (
                val validated = validator.validateFixedDepositNotice(raw.value)
            ) {
                is ValidationOutcome.Valid -> LocalAiResult.Success(validated.value)
                is ValidationOutcome.Invalid -> LocalAiResult.Fallback(
                    FallbackReason.INVALID_MODEL_OUTPUT,
                    validated.reason,
                )
            }
        }
    }

    /**
     * Read-only Q&A over pre-aggregated local SQL summaries.
     * The model never queries or writes to the ledger directly.
     */
    suspend fun answerReadOnlyQuestion(
        question: String,
        summary: LocalFinancialSummary,
    ): LocalAiResult<LocalQaAnswer> {
        val sanitizedQuestion = when (val s = SensitiveDataSanitizer.sanitizeForLocalAi(question)) {
            is SanitizationResult.Blocked -> {
                return LocalAiResult.Fallback(FallbackReason.SENSITIVE_CONTENT_BLOCKED, s.reason)
            }
            is SanitizationResult.Sanitized -> s.redactedText
        }

        val summaryPayload = promptJson.encodeToString(summary)
        val prompt = buildString {
            append("Task: Answer the user's question using ONLY the read-only local SQL summary JSON below. ")
            append("Do not invent numbers or claim to modify any account or transaction. ")
            append("Respond strictly with JSON: {\"answer\":\"...\",\"citedMetrics\":[\"...\"],\"confidence\":0.9}.\n")
            append("Summary: ").append(summaryPayload).append('\n')
            append("Question: ").append(sanitizedQuestion)
        }

        return when (val raw = engine.generate(prompt)) {
            is LocalAiResult.Fallback -> raw
            is LocalAiResult.Success -> when (val validated = validator.validateQaAnswer(raw.value)) {
                is ValidationOutcome.Valid -> LocalAiResult.Success(validated.value)
                is ValidationOutcome.Invalid -> LocalAiResult.Fallback(
                    FallbackReason.INVALID_MODEL_OUTPUT,
                    validated.reason,
                )
            }
        }
    }

    suspend fun answerReadOnlyQuestion(
        question: String,
        periodLabel: String,
        summaryProvider: ReadOnlySummaryProvider,
    ): LocalAiResult<LocalQaAnswer> {
        val summary = summaryProvider.loadSummary(periodLabel)
        return answerReadOnlyQuestion(question = question, summary = summary)
    }
}
