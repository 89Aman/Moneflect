package com.moneflect.part2.connectors

import com.moneflect.part2.connectors.notifications.BankingNotificationProcessor
import com.moneflect.part2.connectors.notifications.IncomingNotification
import com.moneflect.part2.connectors.notifications.KnownBankingApps
import com.moneflect.part2.connectors.notifications.NotificationDiscardReason
import com.moneflect.part2.connectors.notifications.NotificationProcessResult
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.service.ProcessingOutcome
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BankingNotificationProcessorTest {

    @Test
    fun `allowlisted banking app transaction alert is processed and updates lastSyncAt`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
                allowedPackageNames = setOf(KnownBankingApps.HDFC_BANK, KnownBankingApps.GOOGLE_PAY),
            ),
        )
        val processor = RecordingEventProcessor()
        val clock = MutableClock(1_744_300_000_000L)
        val notificationProcessor = BankingNotificationProcessor(syncRepo, processor, clock)

        val result = notificationProcessor.onNotificationPosted(
            IncomingNotification(
                notificationId = "n-101",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank Alert",
                text = "Rs. 640.00 debited from A/c XX4321 via UPI to SWIGGY. Ref 510293847111.",
                postedAtEpochMillis = 1_744_299_990_000L,
            ),
        )

        assertTrue(result is NotificationProcessResult.Processed)
        val outcome = (result as NotificationProcessResult.Processed).outcome
        assertTrue(outcome is ProcessingOutcome.Accepted)
        assertEquals(1, processor.receivedEvents.size)
        assertEquals(SourceType.NOTIFICATION, processor.receivedEvents.single().sourceType)
        assertEquals(KnownBankingApps.HDFC_BANK, processor.receivedEvents.single().sourceOrigin)
        assertEquals(1_744_300_000_000L, syncRepo.get(SourceType.NOTIFICATION)?.lastSyncAtEpochMillis)
    }

    @Test
    fun `non-allowlisted package notifications are immediately discarded without forwarding`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
                allowedPackageNames = setOf(KnownBankingApps.HDFC_BANK),
            ),
        )
        val processor = RecordingEventProcessor()
        val notificationProcessor = BankingNotificationProcessor(syncRepo, processor)

        val whatsappResult = notificationProcessor.onNotificationPosted(
            IncomingNotification(
                notificationId = "n-wa-1",
                packageName = "com.whatsapp",
                title = "Mom",
                text = "Paid Rs. 500 for groceries",
                postedAtEpochMillis = 1_744_300_000_000L,
            ),
        )
        val unselectedBankResult = notificationProcessor.onNotificationPosted(
            IncomingNotification(
                notificationId = "n-icici-1",
                packageName = KnownBankingApps.ICICI_IMOBILE,
                title = "ICICI Alert",
                text = "INR 1,200.00 debited from A/c XX9999",
                postedAtEpochMillis = 1_744_300_001_000L,
            ),
        )

        assertEquals(
            NotificationDiscardReason.PACKAGE_NOT_ALLOWLISTED,
            (whatsappResult as NotificationProcessResult.Discarded).reason,
        )
        assertEquals(
            NotificationDiscardReason.PACKAGE_NOT_ALLOWLISTED,
            (unselectedBankResult as NotificationProcessResult.Discarded).reason,
        )
        assertTrue(processor.receivedEvents.isEmpty())
    }

    @Test
    fun `OTP, PIN, CVV, and verification code notifications from allowlisted bank apps are strictly discarded`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
                allowedPackageNames = setOf(KnownBankingApps.HDFC_BANK),
            ),
        )
        val processor = RecordingEventProcessor()
        val notificationProcessor = BankingNotificationProcessor(syncRepo, processor)

        val sensitivePayloads = listOf(
            "Your OTP is 492817 for Rs. 2,500.00 payment on HDFC Card XX1234. Do not share.",
            "Use verification code 992811 to complete Rs. 500 debit.",
            "Your UPI PIN was reset successfully for Rs. 1.00 mandate.",
            "Enter 654321 to authenticate your Rs. 999.00 transfer. Valid for 5 minutes.",
            "Never share your CVV or password for Rs. 1,000 transaction.",
        )

        sensitivePayloads.forEachIndexed { idx, body ->
            val result = notificationProcessor.onNotificationPosted(
                IncomingNotification(
                    notificationId = "n-otp-$idx",
                    packageName = KnownBankingApps.HDFC_BANK,
                    title = "HDFC Bank Security",
                    text = body,
                    postedAtEpochMillis = 1_744_300_000_000L + idx,
                ),
            )
            assertTrue(result is NotificationProcessResult.Discarded, "Expected discard for: $body")
            assertEquals(
                NotificationDiscardReason.SENSITIVE_AUTH_CONTENT,
                (result as NotificationProcessResult.Discarded).reason,
            )
        }

        assertTrue(processor.receivedEvents.isEmpty())
    }

    @Test
    fun `non-financial nudges from allowlisted bank apps are discarded`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
                allowedPackageNames = setOf(KnownBankingApps.HDFC_BANK),
            ),
        )
        val processor = RecordingEventProcessor()
        val notificationProcessor = BankingNotificationProcessor(syncRepo, processor)

        val result = notificationProcessor.onNotificationPosted(
            IncomingNotification(
                notificationId = "n-nudge-1",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank",
                text = "Update your KYC online in 2 minutes!",
                postedAtEpochMillis = 1_744_300_000_000L,
            ),
        )

        assertEquals(
            NotificationDiscardReason.NON_FINANCIAL_CONTENT,
            (result as NotificationProcessResult.Discarded).reason,
        )
        assertTrue(processor.receivedEvents.isEmpty())
    }

    @Test
    fun `disabled notification source immediately discards all notifications`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = false,
                permissionStatus = PermissionStatus.GRANTED,
                allowedPackageNames = setOf(KnownBankingApps.HDFC_BANK),
            ),
        )
        val processor = RecordingEventProcessor()
        val notificationProcessor = BankingNotificationProcessor(syncRepo, processor)

        val result = notificationProcessor.onNotificationPosted(
            IncomingNotification(
                notificationId = "n-disabled-1",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank Alert",
                text = "Rs. 500.00 debited at ZOMATO",
                postedAtEpochMillis = 1_744_300_000_000L,
            ),
        )

        assertEquals(
            NotificationDiscardReason.SOURCE_DISABLED,
            (result as NotificationProcessResult.Discarded).reason,
        )
        assertTrue(processor.receivedEvents.isEmpty())
    }
}
