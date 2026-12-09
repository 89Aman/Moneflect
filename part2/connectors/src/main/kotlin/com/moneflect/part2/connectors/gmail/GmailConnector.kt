package com.moneflect.part2.connectors.gmail

import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.FinancialEventProcessor
import com.moneflect.part2.contracts.service.ProcessingOutcome

/**
 * Gmail source connector (`gmail.readonly`, Google Cloud Testing mode).
 *
 * Fetches messages within a user-selected [DateRange], filters financial senders/subjects locally,
 * immediately discards unrelated and OTP/PIN emails without storing them, and tracks sync cursor
 * and last-sync timestamp in [SourceSyncStateRepository].
 */
class GmailConnector(
    private val config: GmailConnectorConfig = GmailConnectorConfig(),
    private val apiClient: GmailApiClient,
    private val filter: LocalGmailFinancialFilter = LocalGmailFinancialFilter(),
    private val sourceSyncStateRepository: SourceSyncStateRepository,
    private val eventProcessor: FinancialEventProcessor,
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
) {
    /**
     * Runs a date-ranged Gmail sync.
     *
     * @param enforceInitialRangeLimit when true, enforces [GmailConnectorConfig.maxInitialRangeDays].
     */
    suspend fun sync(
        dateRange: DateRange,
        enforceInitialRangeLimit: Boolean = false,
    ): GmailSyncResult {
        val currentState = sourceSyncStateRepository.get(SourceType.GMAIL)
        if (currentState == null || !currentState.isEnabled) {
            return GmailSyncResult(skippedReason = "Gmail source is disabled")
        }
        if (currentState.permissionStatus != PermissionStatus.GRANTED) {
            return GmailSyncResult(skippedReason = "Gmail read-only permission is not granted")
        }

        val query = GmailQueryBuilder.buildDateRangeQuery(
            dateRange = dateRange,
            maxRangeDays = if (enforceInitialRangeLimit) config.maxInitialRangeDays else null,
        )

        sourceSyncStateRepository.upsert(
            currentState.copy(
                status = SyncStatus.SYNCING,
                lastError = null,
            ),
        )

        return try {
            val page = apiClient.fetchMessages(
                query = query,
                syncCursor = currentState.syncCursor,
                oauthScope = config.oauthScope,
            )

            var accepted = 0
            var merged = 0
            var needsReview = 0
            var discardedUnrelated = 0
            var discardedSensitive = 0
            var discardedByProcessor = 0

            for (message in page.messages) {
                when (filter.evaluate(message)) {
                    is GmailFilterDecision.DiscardUnrelated -> {
                        discardedUnrelated++
                    }

                    is GmailFilterDecision.DiscardSensitive -> {
                        discardedSensitive++
                    }

                    GmailFilterDecision.Accept -> {
                        val rawEvent = RawFinancialEvent(
                            eventId = "gmail:${message.messageId}",
                            sourceType = SourceType.GMAIL,
                            sourceMessageId = message.messageId,
                            sourceOrigin = message.fromAddress,
                            subjectOrTitle = message.subject,
                            rawText = message.bodyText,
                            receivedAtEpochMillis = message.internalDateEpochMillis,
                            metadata = buildMap {
                                message.threadId?.let { put("threadId", it) }
                                message.historyId?.let { put("historyId", it) }
                                put("testingMode", config.testingMode.toString())
                            },
                        )
                        when (val outcome = eventProcessor.process(rawEvent)) {
                            is ProcessingOutcome.Accepted -> {
                                accepted++
                                if (outcome.isMerged) merged++
                            }

                            is ProcessingOutcome.NeedsReview -> needsReview++
                            is ProcessingOutcome.Discarded -> discardedByProcessor++
                        }
                    }
                }
            }

            val now = clock.nowEpochMillis()
            val updatedCursor = page.nextSyncCursor
                ?: page.messages.mapNotNull { it.historyId }.lastOrNull()
                ?: currentState.syncCursor

            sourceSyncStateRepository.upsert(
                currentState.copy(
                    status = SyncStatus.SUCCEEDED,
                    lastSyncAtEpochMillis = now,
                    syncCursor = updatedCursor,
                    lastError = null,
                ),
            )

            GmailSyncResult(
                fetchedCount = page.messages.size,
                acceptedCount = accepted,
                mergedCount = merged,
                needsReviewCount = needsReview,
                discardedUnrelatedCount = discardedUnrelated,
                discardedSensitiveCount = discardedSensitive,
                discardedByProcessorCount = discardedByProcessor,
                nextSyncCursor = updatedCursor,
                syncedAtEpochMillis = now,
            )
        } catch (ex: Exception) {
            sourceSyncStateRepository.upsert(
                currentState.copy(
                    status = SyncStatus.FAILED,
                    lastError = ex.message ?: ex::class.simpleName,
                ),
            )
            throw ex
        }
    }
}
