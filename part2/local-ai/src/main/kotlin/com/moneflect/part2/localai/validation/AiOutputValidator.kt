package com.moneflect.part2.localai.validation

import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.FixedDepositNotice
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.service.AiCategorySuggestion
import com.moneflect.part2.localai.privacy.SensitiveDataSanitizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Validated answer returned for read-only natural-language Q&A over local SQL summaries.
 */
@Serializable
data class LocalQaAnswer(
    val answer: String,
    val citedMetrics: List<String> = emptyList(),
    val confidence: Double,
) {
    init {
        require(answer.isNotBlank()) { "answer must not be blank" }
        require(confidence in 0.0..1.0) { "confidence must be in [0.0, 1.0], got $confidence" }
    }
}

sealed interface ValidationOutcome<out T> {
    data class Valid<T>(val value: T) : ValidationOutcome<T>
    data class Invalid(val reason: String) : ValidationOutcome<Nothing>
}

/**
 * Strict JSON schema validator and deterministic financial sanity checker for every local AI output.
 * Rejects malformed JSON, unknown fields, hallucinated categories, implausible monetary amounts,
 * invalid interest rates/dates, and any leaked sensitive fields.
 */
class AiOutputValidator(
    private val minConfidence: Double = DEFAULT_MIN_CONFIDENCE,
    private val maxPlausibleAmountMinor: Long = MAX_PLAUSIBLE_AMOUNT_MINOR,
) {
    private val strictJson = Json {
        ignoreUnknownKeys = false
        isLenient = false
        explicitNulls = false
    }

    fun validateCategorySuggestion(
        rawModelOutput: String,
        availableCategories: List<Category>,
    ): ValidationOutcome<AiCategorySuggestion> {
        val jsonPayload = extractJsonObject(rawModelOutput)
            ?: return ValidationOutcome.Invalid("Model output did not contain a JSON object")

        val decoded = runCatching {
            strictJson.decodeFromString<RawCategorySuggestionPayload>(jsonPayload)
        }.getOrElse { ex ->
            return ValidationOutcome.Invalid("Category JSON schema validation failed: ${ex.message}")
        }

        val validCategoryIds = availableCategories.map { it.id }.toSet()
        if (decoded.categoryId !in validCategoryIds) {
            return ValidationOutcome.Invalid("Suggested categoryId '${decoded.categoryId}' is not in available categories")
        }
        if (decoded.confidence !in 0.0..1.0 || decoded.confidence < minConfidence) {
            return ValidationOutcome.Invalid("Confidence ${decoded.confidence} is below threshold $minConfidence")
        }
        if (decoded.rationale.isBlank() || decoded.rationale.length > MAX_RATIONALE_LENGTH) {
            return ValidationOutcome.Invalid("Rationale must be non-blank and <= $MAX_RATIONALE_LENGTH chars")
        }
        if (SensitiveDataSanitizer.containsSensitiveSecret(decoded.rationale)) {
            return ValidationOutcome.Invalid("Rationale contained a sensitive secret pattern")
        }

        return ValidationOutcome.Valid(
            AiCategorySuggestion(
                categoryId = decoded.categoryId,
                confidence = decoded.confidence,
                rationale = decoded.rationale.trim(),
            ),
        )
    }

    fun validateParsedEventCandidate(
        rawModelOutput: String,
        eventId: String,
        sourceType: SourceType,
        sourceMessageId: String,
        sourceOrigin: String,
        receivedAtEpochMillis: Long,
    ): ValidationOutcome<ParsedEventCandidate> {
        val jsonPayload = extractJsonObject(rawModelOutput)
            ?: return ValidationOutcome.Invalid("Model output did not contain a JSON object")

        val decoded = runCatching {
            strictJson.decodeFromString<RawParsedEventPayload>(jsonPayload)
        }.getOrElse { ex ->
            return ValidationOutcome.Invalid("Event JSON schema validation failed: ${ex.message}")
        }

        if (decoded.amountMinor <= 0L || decoded.amountMinor > maxPlausibleAmountMinor) {
            return ValidationOutcome.Invalid(
                "amountMinor ${decoded.amountMinor} failed financial sanity bounds (1..$maxPlausibleAmountMinor)",
            )
        }
        val normalizedCurrency = decoded.currency.trim().uppercase()
        if (!ISO_CURRENCY_REGEX.matches(normalizedCurrency)) {
            return ValidationOutcome.Invalid("Invalid ISO currency code: '${decoded.currency}'")
        }
        val direction = runCatching { TransactionDirection.valueOf(decoded.direction.trim().uppercase()) }
            .getOrElse { return ValidationOutcome.Invalid("Invalid direction: '${decoded.direction}'") }
        val inferredType = decoded.inferredType?.let { rawType ->
            runCatching { TransactionType.valueOf(rawType.trim().uppercase()) }
                .getOrElse { return ValidationOutcome.Invalid("Invalid inferredType: '$rawType'") }
        } ?: TransactionType.UNKNOWN

        val merchant = decoded.merchant.trim()
        if (merchant.isBlank() || merchant.length > MAX_MERCHANT_LENGTH) {
            return ValidationOutcome.Invalid("Merchant must be non-blank and <= $MAX_MERCHANT_LENGTH chars")
        }
        if (SensitiveDataSanitizer.containsSensitiveSecret(merchant)) {
            return ValidationOutcome.Invalid("Merchant field contained a sensitive secret pattern")
        }

        val maskedSuffix = decoded.maskedAccountSuffix?.trim()?.takeIf { it.isNotEmpty() }
        if (maskedSuffix != null && !MASKED_SUFFIX_REGEX.matches(maskedSuffix)) {
            return ValidationOutcome.Invalid("maskedAccountSuffix must be 2-4 digits only, got '$maskedSuffix'")
        }

        val referenceId = decoded.referenceId?.trim()?.takeIf { it.isNotEmpty() }
        if (referenceId != null && SensitiveDataSanitizer.containsSensitiveSecret(referenceId)) {
            return ValidationOutcome.Invalid("referenceId contained a sensitive secret pattern")
        }

        if (decoded.confidence !in 0.0..1.0 || decoded.confidence < minConfidence) {
            return ValidationOutcome.Invalid("Confidence ${decoded.confidence} is below threshold $minConfidence")
        }

        val occurredAt = decoded.occurredAtEpochMillis ?: receivedAtEpochMillis
        if (occurredAt <= 0L || kotlin.math.abs(occurredAt - receivedAtEpochMillis) > MAX_TIMESTAMP_DRIFT_MILLIS) {
            return ValidationOutcome.Invalid("occurredAtEpochMillis $occurredAt failed date plausibility check")
        }

        return ValidationOutcome.Valid(
            ParsedEventCandidate(
                eventId = eventId,
                sourceType = sourceType,
                sourceMessageId = sourceMessageId,
                sourceOrigin = sourceOrigin,
                amountMinor = decoded.amountMinor,
                currency = normalizedCurrency,
                direction = direction,
                inferredType = inferredType,
                merchant = merchant,
                description = decoded.description?.trim()?.takeIf { it.isNotEmpty() && !SensitiveDataSanitizer.containsSensitiveSecret(it) },
                maskedAccountSuffix = maskedSuffix,
                referenceId = referenceId,
                occurredAtEpochMillis = occurredAt,
                parserName = LOCAL_AI_PARSER_NAME,
                confidence = decoded.confidence,
                isAmbiguous = decoded.confidence < HIGH_CONFIDENCE_THRESHOLD,
            ),
        )
    }

    fun validateFixedDepositNotice(rawModelOutput: String): ValidationOutcome<FixedDepositNotice> {
        val jsonPayload = extractJsonObject(rawModelOutput)
            ?: return ValidationOutcome.Invalid("Model output did not contain a JSON object")

        val decoded = runCatching {
            strictJson.decodeFromString<RawFixedDepositPayload>(jsonPayload)
        }.getOrElse { ex ->
            return ValidationOutcome.Invalid("FD JSON schema validation failed: ${ex.message}")
        }

        val bankName = decoded.bankName.trim()
        if (bankName.isBlank() || bankName.length > MAX_MERCHANT_LENGTH) {
            return ValidationOutcome.Invalid("bankName must be non-blank and <= $MAX_MERCHANT_LENGTH chars")
        }
        if (decoded.principalMinor <= 0L || decoded.principalMinor > maxPlausibleAmountMinor) {
            return ValidationOutcome.Invalid("principalMinor ${decoded.principalMinor} failed sanity bounds")
        }
        if (decoded.interestRatePercent !in 0.0..MAX_FD_INTEREST_RATE_PERCENT) {
            return ValidationOutcome.Invalid(
                "interestRatePercent ${decoded.interestRatePercent} failed sanity bounds (0.0..$MAX_FD_INTEREST_RATE_PERCENT)",
            )
        }
        if (decoded.startEpochMillis <= 0L || decoded.maturityEpochMillis <= decoded.startEpochMillis) {
            return ValidationOutcome.Invalid("FD maturityEpochMillis must be strictly after startEpochMillis")
        }
        if (decoded.maturityEpochMillis - decoded.startEpochMillis > MAX_FD_TENURE_MILLIS) {
            return ValidationOutcome.Invalid("FD tenure exceeds plausible 50-year maximum")
        }
        val maturityValue = decoded.maturityValueMinor
        if (maturityValue != null && (maturityValue < decoded.principalMinor || maturityValue > maxPlausibleAmountMinor)) {
            return ValidationOutcome.Invalid(
                "maturityValueMinor $maturityValue must be >= principalMinor ${decoded.principalMinor} and within bounds",
            )
        }
        val normalizedCurrency = decoded.currency.trim().uppercase()
        if (!ISO_CURRENCY_REGEX.matches(normalizedCurrency)) {
            return ValidationOutcome.Invalid("Invalid ISO currency code: '${decoded.currency}'")
        }

        return ValidationOutcome.Valid(
            FixedDepositNotice(
                bankName = bankName,
                principalMinor = decoded.principalMinor,
                interestRatePercent = decoded.interestRatePercent,
                startEpochMillis = decoded.startEpochMillis,
                maturityEpochMillis = decoded.maturityEpochMillis,
                maturityValueMinor = maturityValue,
                currency = normalizedCurrency,
            ),
        )
    }

    fun validateQaAnswer(rawModelOutput: String): ValidationOutcome<LocalQaAnswer> {
        val jsonPayload = extractJsonObject(rawModelOutput)
            ?: return ValidationOutcome.Invalid("Model output did not contain a JSON object")

        val decoded = runCatching {
            strictJson.decodeFromString<LocalQaAnswer>(jsonPayload)
        }.getOrElse { ex ->
            return ValidationOutcome.Invalid("Q&A JSON schema validation failed: ${ex.message}")
        }

        if (decoded.answer.isBlank() || decoded.answer.length > MAX_QA_ANSWER_LENGTH) {
            return ValidationOutcome.Invalid("Answer must be non-blank and <= $MAX_QA_ANSWER_LENGTH chars")
        }
        if (decoded.confidence !in 0.0..1.0 || decoded.confidence < minConfidence) {
            return ValidationOutcome.Invalid("Confidence ${decoded.confidence} is below threshold $minConfidence")
        }
        if (SensitiveDataSanitizer.containsSensitiveSecret(decoded.answer)) {
            return ValidationOutcome.Invalid("Q&A answer contained a sensitive secret pattern")
        }

        return ValidationOutcome.Valid(
            decoded.copy(answer = decoded.answer.trim()),
        )
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        val unwrapped = if (trimmed.startsWith("```")) {
            trimmed
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
        } else {
            trimmed
        }
        return if (unwrapped.startsWith("{") && unwrapped.endsWith("}")) unwrapped else null
    }

    @Serializable
    private data class RawCategorySuggestionPayload(
        val categoryId: String,
        val confidence: Double,
        val rationale: String,
    )

    @Serializable
    private data class RawParsedEventPayload(
        val amountMinor: Long,
        val currency: String = "INR",
        val direction: String,
        val inferredType: String? = null,
        val merchant: String,
        val description: String? = null,
        val maskedAccountSuffix: String? = null,
        val referenceId: String? = null,
        val occurredAtEpochMillis: Long? = null,
        val confidence: Double,
    )

    @Serializable
    private data class RawFixedDepositPayload(
        val bankName: String,
        val principalMinor: Long,
        val interestRatePercent: Double,
        val startEpochMillis: Long,
        val maturityEpochMillis: Long,
        val maturityValueMinor: Long? = null,
        val currency: String = "INR",
    )

    companion object {
        const val LOCAL_AI_PARSER_NAME: String = "local-ai-gemma3-1b"
        const val DEFAULT_MIN_CONFIDENCE: Double = 0.50
        const val HIGH_CONFIDENCE_THRESHOLD: Double = 0.85
        const val MAX_PLAUSIBLE_AMOUNT_MINOR: Long = 10_000_000_000_00L // 1000 crore INR in paise
        const val MAX_FD_INTEREST_RATE_PERCENT: Double = 25.0
        const val MAX_FD_TENURE_MILLIS: Long = 50L * 366L * 24L * 60L * 60L * 1000L
        const val MAX_TIMESTAMP_DRIFT_MILLIS: Long = 5L * 366L * 24L * 60L * 60L * 1000L
        const val MAX_MERCHANT_LENGTH: Int = 120
        const val MAX_RATIONALE_LENGTH: Int = 300
        const val MAX_QA_ANSWER_LENGTH: Int = 1200
        private val ISO_CURRENCY_REGEX = Regex("^[A-Z]{3}$")
        private val MASKED_SUFFIX_REGEX = Regex("^[0-9]{2,4}$")
    }
}
