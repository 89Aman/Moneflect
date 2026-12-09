package com.moneflect.part2.connectors

import com.moneflect.part2.connectors.gmail.GmailConnector
import com.moneflect.part2.connectors.gmail.GmailMessage
import com.moneflect.part2.connectors.gmail.GmailPage
import com.moneflect.part2.connectors.notifications.BankingNotificationProcessor
import com.moneflect.part2.connectors.notifications.IncomingNotification
import com.moneflect.part2.connectors.notifications.KnownBankingApps
import com.moneflect.part2.connectors.notifications.NotificationDiscardReason
import com.moneflect.part2.connectors.notifications.NotificationProcessResult
import com.moneflect.part2.connectors.settings.SourceSettingsManager
import com.moneflect.part2.connectors.settings.SyncNowResult
import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.IngestionPermission
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceSettingsManagerTest {

    @Test
    fun `connect, allowlist management, permission status, and manual Sync Now work end to end`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        val auditRepo = FakeAuditEventRepository()
        val processor = RecordingEventProcessor()
        val clock = MutableClock(1_744_500_000_000L)

        val apiClient = RecordingGmailApiClient { _, _, _ ->
            GmailPage(
                messages = listOf(
                    GmailMessage(
                        messageId = "gm-1",
                        fromAddress = "alerts@icicibank.com",
                        subject = "Transaction alert on ICICI Bank Account",
                        bodyText = "INR 2,100.00 debited from A/c XX5678 for UPI/ZOMATO.",
                        internalDateEpochMillis = 1_744_499_000_000L,
                    ),
                ),
                nextSyncCursor = "cursor-2",
            )
        }

        val gmailConnector = GmailConnector(
            apiClient = apiClient,
            sourceSyncStateRepository = syncRepo,
            eventProcessor = processor,
            clock = clock,
        )

        val settings = SourceSettingsManager(
            sourceSyncStateRepository = syncRepo,
            gmailConnector = gmailConnector,
            auditEventRepository = auditRepo,
            clock = clock,
        )

        settings.connectSource(SourceType.GMAIL, PermissionStatus.GRANTED)
        settings.connectSource(
            SourceType.NOTIFICATION,
            PermissionStatus.GRANTED,
            allowedPackages = setOf(KnownBankingApps.HDFC_BANK),
        )
        settings.addAllowedBankingApp(KnownBankingApps.GOOGLE_PAY)
        settings.updatePermissionStatus(IngestionPermission.POST_NOTIFICATIONS, PermissionStatus.DENIED)

        assertEquals(
            setOf(KnownBankingApps.HDFC_BANK, KnownBankingApps.GOOGLE_PAY),
            settings.getAllowedBankingApps(),
        )

        val permissions = settings.getPermissionStatuses()
        assertEquals(PermissionStatus.GRANTED, permissions[IngestionPermission.GMAIL_READONLY])
        assertEquals(PermissionStatus.GRANTED, permissions[IngestionPermission.NOTIFICATION_LISTENER])
        assertEquals(PermissionStatus.DENIED, permissions[IngestionPermission.POST_NOTIFICATIONS])

        val syncResult = settings.syncNow(
            SourceType.GMAIL,
            DateRange(1_744_400_000_000L, 1_744_500_000_000L),
        )
        assertTrue(syncResult is SyncNowResult.GmailSynced)
        assertEquals(1, (syncResult as SyncNowResult.GmailSynced).result.acceptedCount)
        assertEquals(1_744_500_000_000L, settings.getLastSyncTime(SourceType.GMAIL))

        val safSync = settings.syncNow(SourceType.STATEMENT_CSV)
        assertTrue(safSync is SyncNowResult.RequiresUserDocumentPick)

        settings.removeAllowedBankingApp(KnownBankingApps.HDFC_BANK)
        assertEquals(setOf(KnownBankingApps.GOOGLE_PAY), settings.getAllowedBankingApps())
    }

    @Test
    fun `disconnecting a source stops future ingestion without deleting existing ledger records`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        val auditRepo = FakeAuditEventRepository()
        val txRepo = FakeTransactionRepository()
        val clock = MutableClock(1_744_600_000_000L)

        // Pre-populate existing ledger records from Gmail and Notifications
        txRepo.upsert(sampleTransaction(id = "tx-gmail-existing", sourceType = SourceType.GMAIL))
        txRepo.upsert(sampleTransaction(id = "tx-notif-existing", sourceType = SourceType.NOTIFICATION))

        val processor = RecordingEventProcessor()
        val apiClient = RecordingGmailApiClient { _, _, _ ->
            GmailPage(
                messages = listOf(
                    GmailMessage(
                        messageId = "gm-after-disconnect",
                        fromAddress = "alerts@hdfcbank.net",
                        subject = "Transaction alert",
                        bodyText = "Rs. 999.00 debited at AMAZON",
                        internalDateEpochMillis = 1_744_600_000_000L,
                    ),
                ),
            )
        }
        val gmailConnector = GmailConnector(
            apiClient = apiClient,
            sourceSyncStateRepository = syncRepo,
            eventProcessor = processor,
            clock = clock,
        )
        val notificationProcessor = BankingNotificationProcessor(
            sourceSyncStateRepository = syncRepo,
            eventProcessor = processor,
            clock = clock,
        )
        val settings = SourceSettingsManager(
            sourceSyncStateRepository = syncRepo,
            gmailConnector = gmailConnector,
            auditEventRepository = auditRepo,
            clock = clock,
        )

        settings.connectSource(SourceType.GMAIL, PermissionStatus.GRANTED)
        settings.connectSource(
            SourceType.NOTIFICATION,
            PermissionStatus.GRANTED,
            allowedPackages = setOf(KnownBankingApps.HDFC_BANK),
        )

        // Disconnect both sources
        val gmailDisconnected = settings.disconnectSource(SourceType.GMAIL)
        val notifDisconnected = settings.disconnectSource(SourceType.NOTIFICATION)

        assertFalse(gmailDisconnected.isEnabled)
        assertEquals(SyncStatus.DISABLED, gmailDisconnected.status)
        assertFalse(notifDisconnected.isEnabled)
        assertEquals(SyncStatus.DISABLED, notifDisconnected.status)

        // Future ingestion is completely stopped
        val syncAfterDisconnect = settings.syncNow(SourceType.GMAIL)
        assertTrue(syncAfterDisconnect is SyncNowResult.Skipped)
        assertTrue(apiClient.calls.isEmpty())

        val notifAfterDisconnect = notificationProcessor.onNotificationPosted(
            IncomingNotification(
                notificationId = "n-after-disconnect",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank Alert",
                text = "Rs. 750.00 debited at ZOMATO",
                postedAtEpochMillis = 1_744_600_100_000L,
            ),
        )
        assertEquals(
            NotificationDiscardReason.SOURCE_DISABLED,
            (notifAfterDisconnect as NotificationProcessResult.Discarded).reason,
        )
        assertTrue(processor.receivedEvents.isEmpty())

        // Existing ledger records remain 100% intact
        val remaining = txRepo.findAllActive()
        assertEquals(2, remaining.size)
        assertNotNull(txRepo.findById("tx-gmail-existing"))
        assertNotNull(txRepo.findById("tx-notif-existing"))
        assertTrue(auditRepo.events.any { it.action == "DISCONNECT_SOURCE" })
    }
}
