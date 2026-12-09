package com.moneflect.part2.connectors.onboarding

import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.IngestionPermission
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * State machine for Part 2 guided onboarding and optional permission controls.
 *
 * Enforces:
 * 1. Explain every permission before requesting it.
 * 2. Request a permission only when the user opts in to that feature.
 * 3. Declining any optional permission never blocks onboarding or core app usage.
 * 4. Zero READ_SMS / RECEIVE_SMS dependency.
 */
class OnboardingController(
    private val permissionRequester: PermissionRequester,
    private val sourceSyncStateRepository: SourceSyncStateRepository,
    private val initialImportRunner: InitialImportRunner = InitialImportRunner { scope ->
        InitialImportSummary(
            dateRange = scope.dateRange,
            sourcesProcessed = scope.enabledSources,
        )
    },
) {
    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    /**
     * Returns the mandatory pre-request explanation for [permission].
     */
    fun explanationFor(permission: IngestionPermission): PermissionExplanation =
        EXPLANATIONS.getValue(permission)

    /**
     * Marks the Welcome / local-first privacy overview as acknowledged and advances to Gmail consent.
     */
    fun acknowledgeWelcome(): OnboardingState {
        requireStep(OnboardingStep.WELCOME)
        return updateState {
            it.copy(
                privacyOverviewAcknowledged = true,
                currentStep = OnboardingStep.GMAIL_CONSENT,
            )
        }
    }

    /**
     * Records that the UI has displayed the explanation for [permission] before requesting it.
     */
    fun markExplanationShown(permission: IngestionPermission): OnboardingState {
        return updateState {
            it.copy(explanationsShown = it.explanationsShown + permission)
        }
    }

    /**
     * Requests Gmail read-only OAuth consent after the user opts in and has seen the explanation.
     * Declining never blocks onboarding; it leaves Gmail disabled and advances to the next step.
     */
    suspend fun requestGmailConsent(): OnboardingState {
        requireStep(OnboardingStep.GMAIL_CONSENT)
        requireExplanationShown(IngestionPermission.GMAIL_READONLY)

        val status = permissionRequester.request(IngestionPermission.GMAIL_READONLY)
        val enabled = status == PermissionStatus.GRANTED
        sourceSyncStateRepository.upsert(
            SourceSyncState(
                sourceType = SourceType.GMAIL,
                isEnabled = enabled,
                permissionStatus = status,
                status = if (enabled) SyncStatus.IDLE else SyncStatus.DISABLED,
            ),
        )
        return updateState {
            it.copy(
                permissionStatuses = it.permissionStatuses + (IngestionPermission.GMAIL_READONLY to status),
                currentStep = OnboardingStep.BANK_NOTIFICATIONS,
            )
        }
    }

    /**
     * Skips Gmail setup without requesting any permission.
     */
    suspend fun skipGmailConsent(): OnboardingState {
        requireStep(OnboardingStep.GMAIL_CONSENT)
        sourceSyncStateRepository.upsert(
            SourceSyncState(
                sourceType = SourceType.GMAIL,
                isEnabled = false,
                permissionStatus = PermissionStatus.NOT_REQUESTED,
                status = SyncStatus.DISABLED,
            ),
        )
        return updateState {
            it.copy(currentStep = OnboardingStep.BANK_NOTIFICATIONS)
        }
    }

    /**
     * Requests NotificationListenerService access for explicitly selected banking/payment packages
     * after the user has seen the explanation. Declining never blocks onboarding.
     */
    suspend fun requestBankNotificationAccess(selectedPackages: Set<String>): OnboardingState {
        requireStep(OnboardingStep.BANK_NOTIFICATIONS)
        requireExplanationShown(IngestionPermission.NOTIFICATION_LISTENER)
        val sanitizedPackages = selectedPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        require(sanitizedPackages.isNotEmpty()) {
            "Select at least one banking/payment app package before enabling notification access"
        }

        val status = permissionRequester.request(IngestionPermission.NOTIFICATION_LISTENER)
        val enabled = status == PermissionStatus.GRANTED
        sourceSyncStateRepository.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = enabled,
                permissionStatus = status,
                status = if (enabled) SyncStatus.IDLE else SyncStatus.DISABLED,
                allowedPackageNames = sanitizedPackages,
            ),
        )
        return updateState {
            it.copy(
                permissionStatuses = it.permissionStatuses + (IngestionPermission.NOTIFICATION_LISTENER to status),
                selectedBankingPackages = sanitizedPackages,
                currentStep = OnboardingStep.APP_NOTIFICATIONS,
            )
        }
    }

    /**
     * Skips banking-app notification setup without requesting NotificationListenerService access.
     */
    suspend fun skipBankNotificationAccess(): OnboardingState {
        requireStep(OnboardingStep.BANK_NOTIFICATIONS)
        sourceSyncStateRepository.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = false,
                permissionStatus = PermissionStatus.NOT_REQUESTED,
                status = SyncStatus.DISABLED,
                allowedPackageNames = emptySet(),
            ),
        )
        return updateState {
            it.copy(
                selectedBankingPackages = emptySet(),
                currentStep = OnboardingStep.APP_NOTIFICATIONS,
            )
        }
    }

    /**
     * Requests POST_NOTIFICATIONS runtime permission after the user opts in and has seen the explanation.
     * Declining never blocks onboarding or core app features.
     */
    suspend fun requestPostNotifications(): OnboardingState {
        requireStep(OnboardingStep.APP_NOTIFICATIONS)
        requireExplanationShown(IngestionPermission.POST_NOTIFICATIONS)

        val status = permissionRequester.request(IngestionPermission.POST_NOTIFICATIONS)
        return updateState {
            it.copy(
                permissionStatuses = it.permissionStatuses + (IngestionPermission.POST_NOTIFICATIONS to status),
                currentStep = OnboardingStep.INITIAL_IMPORT,
            )
        }
    }

    /**
     * Skips POST_NOTIFICATIONS without requesting the runtime permission.
     */
    fun skipPostNotifications(): OnboardingState {
        requireStep(OnboardingStep.APP_NOTIFICATIONS)
        return updateState {
            it.copy(currentStep = OnboardingStep.INITIAL_IMPORT)
        }
    }

    /**
     * Builds the preview scope for the initial date-ranged import based on currently enabled sources.
     */
    suspend fun previewInitialImportScope(dateRange: DateRange): InitialImportScope {
        val enabledSources = sourceSyncStateRepository.getAll()
            .filter { it.isEnabled && it.permissionStatus == PermissionStatus.GRANTED }
            .map { it.sourceType }
            .toSet()
        return InitialImportScope(
            dateRange = dateRange,
            enabledSources = enabledSources,
            allowedBankingPackages = _state.value.selectedBankingPackages,
        )
    }

    /**
     * Executes the initial date-ranged import across enabled sources and transitions to [OnboardingStep.REVIEW_SUMMARY].
     * Works cleanly even when zero automated sources were enabled (manual-only / SAF import mode).
     */
    suspend fun runInitialImport(dateRange: DateRange): OnboardingState {
        requireStep(OnboardingStep.INITIAL_IMPORT)
        val scope = previewInitialImportScope(dateRange)
        val summary = if (scope.enabledSources.isEmpty()) {
            InitialImportSummary(
                dateRange = dateRange,
                sourcesProcessed = emptySet(),
            )
        } else {
            initialImportRunner.runInitialImport(scope)
        }
        return updateState {
            it.copy(
                selectedImportRange = dateRange,
                importSummary = summary,
                currentStep = OnboardingStep.REVIEW_SUMMARY,
            )
        }
    }

    /**
     * Completes onboarding after the user reviews the initial import summary.
     */
    fun completeOnboarding(): OnboardingState {
        requireStep(OnboardingStep.REVIEW_SUMMARY)
        return updateState {
            it.copy(
                currentStep = OnboardingStep.COMPLETED,
                canUseCoreApp = true,
            )
        }
    }

    private fun requireStep(expected: OnboardingStep) {
        val current = _state.value.currentStep
        check(current == expected) {
            "Expected onboarding step $expected, but current step is $current"
        }
    }

    private fun requireExplanationShown(permission: IngestionPermission) {
        check(permission in _state.value.explanationsShown) {
            "Permission explanation for $permission must be shown to the user before requesting it"
        }
    }

    private inline fun updateState(transform: (OnboardingState) -> OnboardingState): OnboardingState {
        val next = transform(_state.value)
        _state.value = next
        return next
    }

    companion object {
        /**
         * Broad SMS permissions are explicitly forbidden by Part 2 architecture.
         */
        val FORBIDDEN_PERMISSIONS: Set<String> = setOf(
            "android.permission.READ_SMS",
            "android.permission.RECEIVE_SMS",
        )

        private val EXPLANATIONS: Map<IngestionPermission, PermissionExplanation> = mapOf(
            IngestionPermission.GMAIL_READONLY to PermissionExplanation(
                permission = IngestionPermission.GMAIL_READONLY,
                title = "Connect Gmail (Read-Only)",
                rationale = "Read bank and credit card transaction alert emails within your chosen date range.",
                privacyGuarantee = "Filtered locally on-device. Unrelated emails and OTPs are discarded immediately and never stored.",
            ),
            IngestionPermission.NOTIFICATION_LISTENER to PermissionExplanation(
                permission = IngestionPermission.NOTIFICATION_LISTENER,
                title = "Banking-App Notifications",
                rationale = "Capture real-time payment alerts from only the banking and UPI apps you explicitly select.",
                privacyGuarantee = "Notifications from all other apps and any OTP/PIN messages are discarded immediately.",
            ),
            IngestionPermission.POST_NOTIFICATIONS to PermissionExplanation(
                permission = IngestionPermission.POST_NOTIFICATIONS,
                title = "Transaction Prompts & Reminders",
                rationale = "Send privacy-safe local notifications to categorize new expenses or remind you about bills.",
                privacyGuarantee = "Optional. Declining leaves manual tracking and automated ingestion fully usable.",
            ),
            IngestionPermission.STORAGE_ACCESS_FRAMEWORK to PermissionExplanation(
                permission = IngestionPermission.STORAGE_ACCESS_FRAMEWORK,
                title = "Import Statements & CIBIL Reports",
                rationale = "Let you pick specific CSV/PDF bank statements or CIBIL PDF reports via the system file picker.",
                privacyGuarantee = "Accesses only the individual file you select; broad storage permission is never requested.",
            ),
        )
    }
}
