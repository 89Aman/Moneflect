package com.moneflect.part2.connectors.onboarding

import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.IngestionPermission
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import kotlinx.serialization.Serializable

/**
 * Guided onboarding sequence for Part 2 automated ingestion & permissions.
 */
@Serializable
enum class OnboardingStep {
    WELCOME,
    GMAIL_CONSENT,
    BANK_NOTIFICATIONS,
    APP_NOTIFICATIONS,
    INITIAL_IMPORT,
    REVIEW_SUMMARY,
    COMPLETED,
}

/**
 * Human-readable rationale shown to the user BEFORE requesting any optional permission.
 */
@Serializable
data class PermissionExplanation(
    val permission: IngestionPermission,
    val title: String,
    val rationale: String,
    val privacyGuarantee: String,
    val isOptional: Boolean = true,
)

/**
 * Expected scope preview shown before running the initial date-ranged import.
 */
@Serializable
data class InitialImportScope(
    val dateRange: DateRange,
    val enabledSources: Set<SourceType>,
    val allowedBankingPackages: Set<String>,
)

/**
 * Summary of the initial date-ranged import displayed in [OnboardingStep.REVIEW_SUMMARY].
 */
@Serializable
data class InitialImportSummary(
    val dateRange: DateRange,
    val sourcesProcessed: Set<SourceType>,
    val acceptedCount: Int = 0,
    val mergedCount: Int = 0,
    val needsReviewCount: Int = 0,
    val discardedCount: Int = 0,
) {
    init {
        require(acceptedCount >= 0) { "acceptedCount must be non-negative" }
        require(mergedCount >= 0) { "mergedCount must be non-negative" }
        require(needsReviewCount >= 0) { "needsReviewCount must be non-negative" }
        require(discardedCount >= 0) { "discardedCount must be non-negative" }
    }
}

/**
 * Immutable snapshot of the Part 2 onboarding state machine.
 */
@Serializable
data class OnboardingState(
    val currentStep: OnboardingStep = OnboardingStep.WELCOME,
    val privacyOverviewAcknowledged: Boolean = false,
    val explanationsShown: Set<IngestionPermission> = emptySet(),
    val permissionStatuses: Map<IngestionPermission, PermissionStatus> =
        IngestionPermission.entries.associateWith { PermissionStatus.NOT_REQUESTED },
    val selectedBankingPackages: Set<String> = emptySet(),
    val selectedImportRange: DateRange? = null,
    val importSummary: InitialImportSummary? = null,
    val canUseCoreApp: Boolean = true,
) {
    val isCompleted: Boolean
        get() = currentStep == OnboardingStep.COMPLETED
}

/**
 * Platform adapter for requesting an optional ingestion permission.
 * Never requests READ_SMS or RECEIVE_SMS.
 */
fun interface PermissionRequester {
    suspend fun request(permission: IngestionPermission): PermissionStatus
}

/**
 * Adapter that executes the initial date-ranged import across enabled sources during onboarding.
 */
fun interface InitialImportRunner {
    suspend fun runInitialImport(scope: InitialImportScope): InitialImportSummary
}
