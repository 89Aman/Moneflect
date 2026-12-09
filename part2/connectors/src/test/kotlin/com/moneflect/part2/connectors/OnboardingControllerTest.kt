package com.moneflect.part2.connectors

import com.moneflect.part2.connectors.notifications.KnownBankingApps
import com.moneflect.part2.connectors.onboarding.InitialImportRunner
import com.moneflect.part2.connectors.onboarding.InitialImportSummary
import com.moneflect.part2.connectors.onboarding.OnboardingController
import com.moneflect.part2.connectors.onboarding.OnboardingStep
import com.moneflect.part2.connectors.onboarding.PermissionRequester
import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.IngestionPermission
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnboardingControllerTest {

    private val range = DateRange(
        startEpochMillis = 1_733_000_000_000L,
        endEpochMillis = 1_735_000_000_000L,
    )

    @Test
    fun `happy path completes all Part 2 onboarding steps and persists enabled sources`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        val requested = mutableListOf<IngestionPermission>()
        val requester = PermissionRequester { permission ->
            requested.add(permission)
            PermissionStatus.GRANTED
        }
        val importRunner = InitialImportRunner { scope ->
            InitialImportSummary(
                dateRange = scope.dateRange,
                sourcesProcessed = scope.enabledSources,
                acceptedCount = 12,
                mergedCount = 2,
                needsReviewCount = 1,
                discardedCount = 9,
            )
        }

        val controller = OnboardingController(
            permissionRequester = requester,
            sourceSyncStateRepository = syncRepo,
            initialImportRunner = importRunner,
        )

        assertEquals(OnboardingStep.WELCOME, controller.state.value.currentStep)
        controller.acknowledgeWelcome()
        assertEquals(OnboardingStep.GMAIL_CONSENT, controller.state.value.currentStep)

        assertTrue(controller.explanationFor(IngestionPermission.GMAIL_READONLY).isOptional)
        controller.markExplanationShown(IngestionPermission.GMAIL_READONLY)
        controller.requestGmailConsent()
        assertEquals(OnboardingStep.BANK_NOTIFICATIONS, controller.state.value.currentStep)

        controller.markExplanationShown(IngestionPermission.NOTIFICATION_LISTENER)
        controller.requestBankNotificationAccess(setOf(KnownBankingApps.HDFC_BANK, KnownBankingApps.GOOGLE_PAY))
        assertEquals(OnboardingStep.APP_NOTIFICATIONS, controller.state.value.currentStep)

        controller.markExplanationShown(IngestionPermission.POST_NOTIFICATIONS)
        controller.requestPostNotifications()
        assertEquals(OnboardingStep.INITIAL_IMPORT, controller.state.value.currentStep)

        val scope = controller.previewInitialImportScope(range)
        assertEquals(setOf(SourceType.GMAIL, SourceType.NOTIFICATION), scope.enabledSources)
        assertEquals(setOf(KnownBankingApps.HDFC_BANK, KnownBankingApps.GOOGLE_PAY), scope.allowedBankingPackages)

        controller.runInitialImport(range)
        assertEquals(OnboardingStep.REVIEW_SUMMARY, controller.state.value.currentStep)
        assertEquals(12, controller.state.value.importSummary?.acceptedCount)
        assertEquals(2, controller.state.value.importSummary?.mergedCount)

        val finalState = controller.completeOnboarding()
        assertTrue(finalState.isCompleted)
        assertTrue(finalState.canUseCoreApp)
        assertEquals(
            listOf(
                IngestionPermission.GMAIL_READONLY,
                IngestionPermission.NOTIFICATION_LISTENER,
                IngestionPermission.POST_NOTIFICATIONS,
            ),
            requested,
        )
    }

    @Test
    fun `requesting any permission without showing explanation first is blocked`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        val controller = OnboardingController(
            permissionRequester = { PermissionStatus.GRANTED },
            sourceSyncStateRepository = syncRepo,
        )

        controller.acknowledgeWelcome()
        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { controller.requestGmailConsent() }
        }

        controller.skipGmailConsent()
        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking {
                controller.requestBankNotificationAccess(setOf(KnownBankingApps.HDFC_BANK))
            }
        }

        controller.skipBankNotificationAccess()
        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { controller.requestPostNotifications() }
        }
    }

    @Test
    fun `declining all optional permissions never blocks onboarding or core app usability`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        val controller = OnboardingController(
            permissionRequester = { PermissionStatus.DENIED },
            sourceSyncStateRepository = syncRepo,
        )

        controller.acknowledgeWelcome()

        controller.markExplanationShown(IngestionPermission.GMAIL_READONLY)
        controller.requestGmailConsent()
        assertTrue(controller.state.value.canUseCoreApp)
        assertEquals(PermissionStatus.DENIED, controller.state.value.permissionStatuses[IngestionPermission.GMAIL_READONLY])
        assertFalse(syncRepo.get(SourceType.GMAIL)!!.isEnabled)

        controller.markExplanationShown(IngestionPermission.NOTIFICATION_LISTENER)
        controller.requestBankNotificationAccess(setOf(KnownBankingApps.ICICI_IMOBILE))
        assertTrue(controller.state.value.canUseCoreApp)
        assertEquals(PermissionStatus.DENIED, controller.state.value.permissionStatuses[IngestionPermission.NOTIFICATION_LISTENER])
        assertFalse(syncRepo.get(SourceType.NOTIFICATION)!!.isEnabled)

        controller.markExplanationShown(IngestionPermission.POST_NOTIFICATIONS)
        controller.requestPostNotifications()
        assertTrue(controller.state.value.canUseCoreApp)
        assertEquals(PermissionStatus.DENIED, controller.state.value.permissionStatuses[IngestionPermission.POST_NOTIFICATIONS])

        controller.runInitialImport(range)
        assertEquals(OnboardingStep.REVIEW_SUMMARY, controller.state.value.currentStep)
        assertNotNull(controller.state.value.importSummary)
        assertTrue(controller.state.value.importSummary!!.sourcesProcessed.isEmpty())

        val done = controller.completeOnboarding()
        assertTrue(done.isCompleted)
        assertTrue(done.canUseCoreApp)
    }

    @Test
    fun `skipping features never invokes PermissionRequester`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        val requested = mutableListOf<IngestionPermission>()
        val controller = OnboardingController(
            permissionRequester = { permission ->
                requested.add(permission)
                PermissionStatus.GRANTED
            },
            sourceSyncStateRepository = syncRepo,
        )

        controller.acknowledgeWelcome()
        controller.skipGmailConsent()
        controller.skipBankNotificationAccess()
        controller.skipPostNotifications()
        controller.runInitialImport(range)
        controller.completeOnboarding()

        assertTrue(requested.isEmpty())
        assertTrue(controller.state.value.isCompleted)
        assertTrue(controller.state.value.canUseCoreApp)
    }

    @Test
    fun `no READ_SMS or RECEIVE_SMS permission exists anywhere in onboarding`() {
        val allNames = IngestionPermission.entries.map { it.name }.toSet()
        assertFalse(allNames.any { it.contains("SMS", ignoreCase = true) })
        assertTrue("android.permission.READ_SMS" in OnboardingController.FORBIDDEN_PERMISSIONS)
        assertTrue("android.permission.RECEIVE_SMS" in OnboardingController.FORBIDDEN_PERMISSIONS)
    }
}
