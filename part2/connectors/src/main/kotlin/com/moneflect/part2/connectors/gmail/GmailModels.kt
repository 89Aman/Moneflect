package com.moneflect.part2.connectors.gmail

import kotlinx.serialization.Serializable

/**
 * Configuration for the Gmail connector.
 * Enforces read-only Gmail scope (`gmail.readonly`) and personal-first Google Cloud Testing mode.
 */
@Serializable
data class GmailConnectorConfig(
    val oauthScope: String = GMAIL_READONLY_SCOPE,
    val testingMode: Boolean = true,
    val testUserEmail: String? = null,
    val maxInitialRangeDays: Int = 90,
) {
    init {
        require(oauthScope == GMAIL_READONLY_SCOPE) {
            "Only read-only Gmail scope ($GMAIL_READONLY_SCOPE) is permitted, got: $oauthScope"
        }
        require(maxInitialRangeDays in 1..365) {
            "maxInitialRangeDays must be between 1 and 365, got: $maxInitialRangeDays"
        }
        if (testUserEmail != null) {
            require(testUserEmail.isNotBlank() && "@" in testUserEmail) {
                "testUserEmail must be a valid email address"
            }
        }
    }

    companion object {
        const val GMAIL_READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
    }
}

/**
 * Ephemeral Gmail message returned by [GmailApiClient].
 * Unrelated or sensitive messages are discarded in memory and never persisted.
 */
@Serializable
data class GmailMessage(
    val messageId: String,
    val threadId: String? = null,
    val fromAddress: String,
    val subject: String,
    val bodyText: String,
    val internalDateEpochMillis: Long,
    val historyId: String? = null,
) {
    init {
        require(messageId.isNotBlank()) { "messageId must not be blank" }
        require(fromAddress.isNotBlank()) { "fromAddress must not be blank" }
    }
}

/**
 * Page of messages returned by [GmailApiClient.fetchMessages] along with the updated sync cursor.
 */
@Serializable
data class GmailPage(
    val messages: List<GmailMessage>,
    val nextSyncCursor: String? = null,
)

/**
 * Abstraction over the Gmail REST API (`gmail.readonly`).
 */
interface GmailApiClient {
    suspend fun fetchMessages(
        query: String,
        syncCursor: String?,
        oauthScope: String,
    ): GmailPage
}

/**
 * Outcome summary of a Gmail sync run.
 */
@Serializable
data class GmailSyncResult(
    val fetchedCount: Int = 0,
    val acceptedCount: Int = 0,
    val mergedCount: Int = 0,
    val needsReviewCount: Int = 0,
    val discardedUnrelatedCount: Int = 0,
    val discardedSensitiveCount: Int = 0,
    val discardedByProcessorCount: Int = 0,
    val nextSyncCursor: String? = null,
    val syncedAtEpochMillis: Long? = null,
    val skippedReason: String? = null,
) {
    val totalDiscardedCount: Int
        get() = discardedUnrelatedCount + discardedSensitiveCount + discardedByProcessorCount
}
