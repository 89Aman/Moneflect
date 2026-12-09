package com.moneflect.part2.connectors

import com.moneflect.part2.connectors.gmail.GmailApiClient
import com.moneflect.part2.connectors.gmail.GmailPage
import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.repository.TransactionRepository
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.FinancialEventProcessor
import com.moneflect.part2.contracts.service.ProcessingOutcome

internal class FakeSourceSyncStateRepository : SourceSyncStateRepository {
    private val states = mutableMapOf<SourceType, SourceSyncState>()

    override suspend fun get(sourceType: SourceType): SourceSyncState? = states[sourceType]

    override suspend fun getAll(): List<SourceSyncState> = states.values.toList()

    override suspend fun upsert(state: SourceSyncState) {
        states[state.sourceType] = state
    }
}

internal class FakeAuditEventRepository : AuditEventRepository {
    val events = mutableListOf<AuditEvent>()

    override suspend fun record(event: AuditEvent) {
        events.add(event)
    }

    override suspend fun findByEntity(entityType: String, entityId: String): List<AuditEvent> =
        events.filter { it.entityType == entityType && it.entityId == entityId }

    override suspend fun findAll(): List<AuditEvent> = events.toList()
}

internal class FakeTransactionRepository : TransactionRepository {
    private val store = linkedMapOf<String, NormalizedTransaction>()

    override suspend fun findById(id: String): NormalizedTransaction? = store[id]

    override suspend fun findByReferenceId(referenceId: String): List<NormalizedTransaction> =
        store.values.filter { it.referenceId == referenceId }

    override suspend fun findByTimeWindow(startEpochMillis: Long, endEpochMillis: Long): List<NormalizedTransaction> =
        store.values.filter { it.occurredAtEpochMillis in startEpochMillis..endEpochMillis }

    override suspend fun findAllActive(): List<NormalizedTransaction> =
        store.values.filter { !it.isSoftDeleted }

    override suspend fun upsert(transaction: NormalizedTransaction) {
        store[transaction.id] = transaction
    }

    override suspend fun updateCategory(
        transactionId: String,
        categoryId: String,
        state: CategorizationState,
        isUserConfirmed: Boolean,
        updatedAtEpochMillis: Long,
    ) {
        val current = store[transactionId] ?: return
        store[transactionId] = current.copy(
            categoryId = categoryId,
            userConfirmedCategoryId = if (isUserConfirmed) categoryId else current.userConfirmedCategoryId,
            categorizationState = state,
            updatedAtEpochMillis = updatedAtEpochMillis,
        )
    }
}

internal class RecordingEventProcessor(
    private val handler: suspend (RawFinancialEvent) -> ProcessingOutcome = { event ->
        ProcessingOutcome.Accepted(
            transactionId = "tx-${event.sourceMessageId}",
            sourceId = "src-${event.sourceMessageId}",
            isMerged = false,
        )
    },
) : FinancialEventProcessor {
    val receivedEvents = mutableListOf<RawFinancialEvent>()

    override suspend fun process(event: RawFinancialEvent): ProcessingOutcome {
        receivedEvents.add(event)
        return handler(event)
    }
}

internal class RecordingGmailApiClient(
    private val responder: suspend (query: String, syncCursor: String?, oauthScope: String) -> GmailPage,
) : GmailApiClient {
    data class Call(val query: String, val syncCursor: String?, val oauthScope: String)

    val calls = mutableListOf<Call>()

    override suspend fun fetchMessages(
        query: String,
        syncCursor: String?,
        oauthScope: String,
    ): GmailPage {
        calls.add(Call(query, syncCursor, oauthScope))
        return responder(query, syncCursor, oauthScope)
    }
}

internal class MutableClock(var currentMillis: Long) : ClockProvider {
    override fun nowEpochMillis(): Long = currentMillis
}

internal fun sampleTransaction(
    id: String = "tx-1",
    sourceType: SourceType = SourceType.GMAIL,
    now: Long = 1_735_000_000_000L,
): NormalizedTransaction = NormalizedTransaction(
    id = id,
    amountMinor = 45_000L,
    currency = "INR",
    direction = TransactionDirection.DEBIT,
    type = TransactionType.EXPENSE,
    merchant = "Swiggy",
    occurredAtEpochMillis = now,
    primarySourceType = sourceType,
    createdAtEpochMillis = now,
    updatedAtEpochMillis = now,
)
