package com.moneflect.part2.connectors

import com.moneflect.part2.connectors.gmail.GmailConnector
import com.moneflect.part2.connectors.gmail.GmailConnectorConfig
import com.moneflect.part2.connectors.gmail.GmailMessage
import com.moneflect.part2.connectors.gmail.GmailPage
import com.moneflect.part2.connectors.gmail.GmailQueryBuilder
import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GmailConnectorTest {

    @Test
    fun `config enforces gmail readonly scope and Testing mode`() {
        val defaultConfig = GmailConnectorConfig(testUserEmail = "owner@gmail.com")
        assertEquals(GmailConnectorConfig.GMAIL_READONLY_SCOPE, defaultConfig.oauthScope)
        assertTrue(defaultConfig.testingMode)

        assertThrows(IllegalArgumentException::class.java) {
            GmailConnectorConfig(oauthScope = "https://mail.google.com/")
        }
    }

    @Test
    fun `query builder builds inclusive date-range query and enforces initial range cap`() {
        val range = DateRange(
            startEpochMillis = 1_733_011_200_000L, // 2024-12-01T00:00:00Z
            endEpochMillis = 1_735_603_200_000L,   // 2024-12-31T00:00:00Z (30 days)
        )
        val query = GmailQueryBuilder.buildDateRangeQuery(range, maxRangeDays = 90)
        assertEquals("after:1733011200 before:1735603201", query)

        val tooWideRange = DateRange(
            startEpochMillis = 1_700_000_000_000L,
            endEpochMillis = 1_735_603_200_000L,
        )
        assertThrows(IllegalArgumentException::class.java) {
            GmailQueryBuilder.buildDateRangeQuery(tooWideRange, maxRangeDays = 90)
        }
    }

    @Test
    fun `sync filters financial alerts locally, discards unrelated and OTP emails, and advances cursor`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.GMAIL,
                isEnabled = true,
                permissionStatus = PermissionStatus.GRANTED,
                syncCursor = "hist-100",
            ),
        )

        val messages = listOf(
            GmailMessage(
                messageId = "msg-hdfc-1",
                fromAddress = "alerts@hdfcbank.net",
                subject = "Transaction alert on your HDFC Bank Credit Card",
                bodyText = "Rs. 1,499.00 was spent on your HDFC Bank Card XX1234 at AMAZON INDIA on 2026-04-10. Ref UTR 410023991.",
                internalDateEpochMillis = 1_744_243_200_000L,
                historyId = "hist-101",
            ),
            GmailMessage(
                messageId = "msg-otp-1",
                fromAddress = "alerts@hdfcbank.net",
                subject = "Your OTP for HDFC Bank transaction",
                bodyText = "Use OTP 849201 to verify your Rs. 1,499.00 payment. Do not share this code with anyone.",
                internalDateEpochMillis = 1_744_243_100_000L,
                historyId = "hist-102",
            ),
            GmailMessage(
                messageId = "msg-promo-1",
                fromAddress = "offers@hdfcbank.net",
                subject = "Exclusive Offer: Pre-approved Loan just for you!",
                bodyText = "Apply now for an instant loan offer with zero paperwork.",
                internalDateEpochMillis = 1_744_243_300_000L,
                historyId = "hist-103",
            ),
            GmailMessage(
                messageId = "msg-friend-1",
                fromAddress = "alex@example.com",
                subject = "Weekend dinner plans",
                bodyText = "Are we still on for Saturday?",
                internalDateEpochMillis = 1_744_243_400_000L,
                historyId = "hist-104",
            ),
        )

        val apiClient = RecordingGmailApiClient { _, _, _ ->
            GmailPage(messages = messages, nextSyncCursor = "hist-105")
        }
        val processor = RecordingEventProcessor()
        val clock = MutableClock(1_744_250_000_000L)

        val connector = GmailConnector(
            config = GmailConnectorConfig(testingMode = true, testUserEmail = "me@gmail.com"),
            apiClient = apiClient,
            sourceSyncStateRepository = syncRepo,
            eventProcessor = processor,
            clock = clock,
        )

        val range = DateRange(1_744_200_000_000L, 1_744_250_000_000L)
        val result = connector.sync(range, enforceInitialRangeLimit = true)

        assertEquals(4, result.fetchedCount)
        assertEquals(1, result.acceptedCount)
        assertEquals(1, result.discardedSensitiveCount)
        assertEquals(2, result.discardedUnrelatedCount)
        assertEquals("hist-105", result.nextSyncCursor)
        assertEquals(1_744_250_000_000L, result.syncedAtEpochMillis)

        // Verify ONLY the legitimate financial alert reached the processor
        assertEquals(1, processor.receivedEvents.size)
        assertEquals("msg-hdfc-1", processor.receivedEvents.single().sourceMessageId)
        assertEquals(SourceType.GMAIL, processor.receivedEvents.single().sourceType)

        // Verify Gmail API was called with readonly scope and date-range query
        assertEquals(1, apiClient.calls.size)
        assertEquals(GmailConnectorConfig.GMAIL_READONLY_SCOPE, apiClient.calls.single().oauthScope)
        assertEquals("hist-100", apiClient.calls.single().syncCursor)
        assertTrue(apiClient.calls.single().query.startsWith("after:"))

        // Verify sync cursor and lastSyncAt persisted
        val savedState = syncRepo.get(SourceType.GMAIL)
        assertNotNull(savedState)
        assertEquals(SyncStatus.SUCCEEDED, savedState!!.status)
        assertEquals("hist-105", savedState.syncCursor)
        assertEquals(1_744_250_000_000L, savedState.lastSyncAtEpochMillis)
    }

    @Test
    fun `disabled Gmail source skips sync without calling API`() = runTest {
        val syncRepo = FakeSourceSyncStateRepository()
        syncRepo.upsert(
            SourceSyncState(
                sourceType = SourceType.GMAIL,
                isEnabled = false,
                permissionStatus = PermissionStatus.GRANTED,
                status = SyncStatus.DISABLED,
            ),
        )
        val apiClient = RecordingGmailApiClient { _, _, _ -> GmailPage(emptyList()) }
        val processor = RecordingEventProcessor()

        val connector = GmailConnector(
            apiClient = apiClient,
            sourceSyncStateRepository = syncRepo,
            eventProcessor = processor,
        )

        val result = connector.sync(DateRange(1_000L, 2_000L))
        assertNotNull(result.skippedReason)
        assertTrue(apiClient.calls.isEmpty())
        assertTrue(processor.receivedEvents.isEmpty())
    }
}
