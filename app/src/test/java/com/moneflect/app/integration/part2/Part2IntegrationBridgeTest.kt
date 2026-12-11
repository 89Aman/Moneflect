package com.moneflect.app.integration.part2

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AppSettingDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.AppSettingEntity
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.part2.connectors.gmail.GmailApiClient
import com.moneflect.part2.connectors.gmail.GmailMessage
import com.moneflect.part2.connectors.gmail.GmailPage
import com.moneflect.part2.connectors.notifications.IncomingNotification
import com.moneflect.part2.connectors.notifications.KnownBankingApps
import com.moneflect.part2.connectors.notifications.NotificationDiscardReason
import com.moneflect.part2.connectors.notifications.NotificationProcessResult
import com.moneflect.part2.connectors.saf.SafDocumentHandle
import com.moneflect.part2.connectors.saf.SafDocumentOpener
import com.moneflect.part2.connectors.saf.SafImportKind
import com.moneflect.part2.connectors.settings.SyncNowResult
import com.moneflect.part2.contracts.model.NormalizedTransaction
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.service.ProcessingOutcome
import com.moneflect.part2.localai.download.ArtifactDownloader
import com.moneflect.part2.localai.download.NetworkPolicyChecker
import com.moneflect.part2.localai.download.NetworkState
import com.moneflect.part2.localai.model.ModelDownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class Part2IntegrationBridgeTest {

    private val fixedNow = LocalDate.of(2026, 7, 1)
        .atTime(10, 0)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()

    @Test
    fun notificationAndGmailWithSameUtrDeduplicateIntoSingleTransactionWithTwoSources() = runTest {
        val harness = createHarness(
            gmailMessages = listOf(
                GmailMessage(
                    messageId = "gmail-msg-1",
                    fromAddress = "alerts@hdfcbank.net",
                    subject = "HDFC Bank Alert",
                    bodyText = "Rs.450.00 debited from A/c XX1234 to Swiggy on 01-07-2026. Ref UTR123456789.",
                    internalDateEpochMillis = fixedNow + 60_000L,
                ),
            ),
        )
        harness.seedDefaultAccount()

        harness.coordinator.setSourceEnabled(SourceType.NOTIFICATION, enabled = true)
        harness.coordinator.setAllowedBankingApps(setOf(KnownBankingApps.HDFC_BANK))
        harness.coordinator.setSourceEnabled(SourceType.GMAIL, enabled = true)

        val notifResult = harness.coordinator.onNotificationPosted(
            IncomingNotification(
                notificationId = "notif-1",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank",
                text = "Rs.450.00 debited from A/c XX1234 at Swiggy. Ref UTR123456789",
                postedAtEpochMillis = fixedNow,
            ),
        )
        assertTrue(notifResult is NotificationProcessResult.Processed)
        val processedOutcome = (notifResult as NotificationProcessResult.Processed).outcome
        assertTrue(processedOutcome is ProcessingOutcome.Accepted)

        harness.coordinator.syncNow(SourceType.GMAIL)

        val activeTxs = harness.transactionDao.getAllActive()
        assertEquals(1, activeTxs.size)
        val tx = activeTxs.first()
        assertEquals(45_000L, tx.amountMinor)
        assertEquals("acct_hdfc", tx.accountId)

        val sources = harness.transactionDao.getSourcesForTransaction(tx.id)
        assertEquals(2, sources.size)
        assertEquals(setOf("NOTIFICATION", "GMAIL"), sources.map { it.sourceType }.toSet())
    }

    @Test
    fun otpAndUnlistedPackagesAreDiscardedBeforePersisting() = runTest {
        val harness = createHarness()
        harness.seedDefaultAccount()
        harness.coordinator.setSourceEnabled(SourceType.NOTIFICATION, enabled = true)
        harness.coordinator.setAllowedBankingApps(setOf(KnownBankingApps.HDFC_BANK))

        val otpResult = harness.coordinator.onNotificationPosted(
            IncomingNotification(
                notificationId = "notif-otp",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank OTP",
                text = "Your OTP is 482910 for Rs.500.00 transaction. Do not share.",
                postedAtEpochMillis = fixedNow,
            ),
        )
        assertTrue(otpResult is NotificationProcessResult.Discarded)
        assertEquals(
            NotificationDiscardReason.SENSITIVE_AUTH_CONTENT,
            (otpResult as NotificationProcessResult.Discarded).reason,
        )

        val unlistedResult = harness.coordinator.onNotificationPosted(
            IncomingNotification(
                notificationId = "notif-chat",
                packageName = "com.whatsapp",
                title = "Friend",
                text = "Paid Rs.500.00 to Swiggy",
                postedAtEpochMillis = fixedNow,
            ),
        )
        assertTrue(unlistedResult is NotificationProcessResult.Discarded)
        assertEquals(
            NotificationDiscardReason.PACKAGE_NOT_ALLOWLISTED,
            (unlistedResult as NotificationProcessResult.Discarded).reason,
        )

        assertTrue(harness.transactionDao.getAllActive().isEmpty())
    }

    @Test
    fun safCsvImportPersistsNormalizedTransactionsAndAuditEvent() = runTest {
        val csvContent = """
            Date,Description,Debit,Credit,Reference
            2026-07-01,Swiggy Order,320.00,,UTR99887766
        """.trimIndent()

        val harness = createHarness(safContent = csvContent)
        harness.seedDefaultAccount()

        val result = harness.coordinator.importSafDocument(
            SafDocumentHandle(
                uri = "content://com.android.providers.downloads/document/statement.csv",
                displayName = "statement.csv",
                mimeType = "text/csv",
                importKind = SafImportKind.BANK_STATEMENT_CSV,
            ),
        )

        assertEquals(1, result.acceptedCount)
        assertEquals(1, harness.transactionDao.getAllActive().size)
        assertTrue(harness.auditDao.events.any { it.action == "IMPORT_STATEMENT_CSV" })
    }

    @Test
    fun persistentGemmaModelIsAutoImportedWhenPresentInExternalDir() = runTest {
        val missingDir = Files.createTempDirectory("part2-missing-parent").resolve("does-not-exist")
        val emptyDir = Files.createTempDirectory("part2-empty-models")
        val emptyHarness = createHarness()
        assertFalse(emptyHarness.coordinator.detectAndImportPersistentModelIfNeeded(listOf(missingDir, emptyDir)))
        assertTrue(emptyHarness.coordinator.aiModelState.value is ModelDownloadState.NotInstalled)

        val externalDir = Files.createTempDirectory("part2-persistent-models")
        val modelFile = externalDir.resolve("gemma-3-1b-it-int4.litertlm")
        val payload = "dummy-litertlm-weights".toByteArray(Charsets.UTF_8)
        Files.write(modelFile, payload)

        val harness = createHarness()
        val imported = harness.coordinator.detectAndImportPersistentModelIfNeeded(listOf(missingDir, externalDir))
        assertTrue(imported)

        val state = harness.coordinator.aiModelState.value
        assertTrue(state is ModelDownloadState.Ready)
        val readyState = state as ModelDownloadState.Ready
        assertEquals("gemma-3-1b-it-int4.litertlm", readyState.installed.fileName)
        assertEquals(payload.size.toLong(), readyState.installed.exactSizeBytes)

        val secondAttempt = harness.coordinator.detectAndImportPersistentModelIfNeeded(listOf(externalDir))
        assertFalse(secondAttempt)
    }

    @Test
    fun dailyScanSchedulerComputesInitialDelayToNoonBeforeAndAfterNoon() {
        val zone = ZoneId.of("Asia/Kolkata")
        val beforeNoon = ZonedDateTime.of(2026, 7, 1, 9, 30, 0, 0, zone)
        val afterNoon = ZonedDateTime.of(2026, 7, 1, 14, 15, 0, 0, zone)

        val expectedBeforeNoonMs = (2 * 60 + 30) * 60 * 1000L
        val expectedAfterNoonMs = (21 * 60 + 45) * 60 * 1000L

        assertEquals(expectedBeforeNoonMs, DailyScanScheduler.computeInitialDelayToNoonMillis(beforeNoon))
        assertEquals(expectedAfterNoonMs, DailyScanScheduler.computeInitialDelayToNoonMillis(afterNoon))
    }

    @Test
    fun noOpGmailClientReportsClearNotConnectedFeedbackOnSyncAndFullScan() = runTest {
        val harness = createHarness(gmailApiClient = NoOpGmailApiClient())
        harness.coordinator.setSourceEnabled(SourceType.GMAIL, enabled = true)

        val syncResult = harness.coordinator.syncNow(SourceType.GMAIL)
        assertTrue(syncResult is SyncNowResult.Skipped)
        assertEquals(Part2Coordinator.GMAIL_NOT_CONNECTED_MESSAGE, harness.coordinator.lastSyncMessage.value)

        harness.coordinator.clearSyncMessage()
        val scanSummary = harness.coordinator.runFullScanNow()
        assertEquals("Full phone scan complete.", scanSummary)
        assertEquals("Full phone scan complete.", harness.coordinator.lastSyncMessage.value)
    }

    @Test
    fun unreadableSafPdfAndCibilPdfReturnFriendlyMessageWithoutThrowing() = runTest {
        val harness = createHarness(safContent = "%PDF-1.4 binary-stream-without-extractable-lines")

        val statementResult = harness.coordinator.importSafDocument(
            SafDocumentHandle(
                uri = "content://com.android.providers.downloads/document/statement.pdf",
                displayName = "statement.pdf",
                mimeType = "application/pdf",
                importKind = SafImportKind.BANK_STATEMENT_PDF,
            ),
        )
        assertEquals(0, statementResult.acceptedCount)
        assertEquals(Part2Coordinator.PDF_UNREADABLE_MESSAGE, harness.coordinator.lastSyncMessage.value)

        harness.coordinator.clearSyncMessage()
        val cibilResult = harness.coordinator.importCibilPdf(
            SafDocumentHandle(
                uri = "content://com.android.providers.downloads/document/cibil.pdf",
                displayName = "cibil.pdf",
                mimeType = "application/pdf",
                importKind = SafImportKind.CIBIL_REPORT_PDF,
            ),
        )
        assertNull(cibilResult)
        assertEquals(Part2Coordinator.PDF_UNREADABLE_MESSAGE, harness.coordinator.lastSyncMessage.value)
    }

    @Test
    fun bankNamedAccountAutoDiscoveryAndBalanceUpdatesOnSpentAndReceived() = runTest {
        val harness = createHarness()
        harness.coordinator.setSourceEnabled(SourceType.NOTIFICATION, enabled = true)
        harness.coordinator.setAllowedBankingApps(setOf(KnownBankingApps.HDFC_BANK))

        val spentResult = harness.coordinator.onNotificationPosted(
            IncomingNotification(
                notificationId = "notif-spent-1",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank",
                text = "Rs.500.00 debited from HDFC Bank A/c XX9876. Ref UTR111222333",
                postedAtEpochMillis = fixedNow,
            ),
        )
        assertTrue(spentResult is NotificationProcessResult.Processed)

        val accountsAfterSpent = harness.accountDao.getAllAccounts()
        assertEquals(1, accountsAfterSpent.size)
        val discovered = accountsAfterSpent.first()
        assertEquals("9876", discovered.maskedIdentifier)
        assertEquals("HDFC ••9876", discovered.nickname)
        assertEquals("HDFC", discovered.bankOrProvider)
        assertEquals(-50_000L, discovered.calculatedBalanceMinor)

        val receivedResult = harness.coordinator.onNotificationPosted(
            IncomingNotification(
                notificationId = "notif-recv-1",
                packageName = KnownBankingApps.HDFC_BANK,
                title = "HDFC Bank",
                text = "Rs.1,200.00 credited to HDFC Bank A/c XX9876. Ref UTR444555666",
                postedAtEpochMillis = fixedNow + 60_000L,
            ),
        )
        assertTrue(receivedResult is NotificationProcessResult.Processed)

        val accountsAfterRecv = harness.accountDao.getAllAccounts()
        assertEquals(1, accountsAfterRecv.size)
        assertEquals(70_000L, accountsAfterRecv.first().calculatedBalanceMinor)
    }

    @Test
    fun creditCardAutoDiscoveryAndAvailableBalanceConfirmationWorkInRepositoryAdapter() = runTest {
        val accountDao = InMemoryAccountDao()
        val cardDao = InMemoryCreditCardDao()
        val transactionDao = InMemoryTransactionDao()
        val adapter = Part2TransactionRepositoryAdapter(
            transactionDao = transactionDao,
            accountDao = accountDao,
            creditCardDao = cardDao,
        )

        adapter.upsert(
            NormalizedTransaction(
                id = "tx-generic-1",
                amountMinor = 10_000L,
                direction = TransactionDirection.DEBIT,
                type = TransactionType.EXPENSE,
                merchant = "Local Store",
                maskedAccountSuffix = "1234",
                occurredAtEpochMillis = fixedNow,
                primarySourceType = SourceType.NOTIFICATION,
                createdAtEpochMillis = fixedNow,
                updatedAtEpochMillis = fixedNow,
            ),
        )
        assertEquals("Bank ••1234", accountDao.getAllAccounts().first().nickname)

        adapter.upsert(
            NormalizedTransaction(
                id = "tx-bank-named-2",
                amountMinor = 25_000L,
                direction = TransactionDirection.CREDIT,
                type = TransactionType.INCOME,
                merchant = "Axis Refund",
                description = "Avl Bal: Rs. 1,500.50",
                maskedAccountSuffix = "1234",
                occurredAtEpochMillis = fixedNow + 1_000L,
                primarySourceType = SourceType.NOTIFICATION,
                createdAtEpochMillis = fixedNow + 1_000L,
                updatedAtEpochMillis = fixedNow + 1_000L,
            ),
        )
        val upgradedAccount = accountDao.getAllAccounts().first()
        assertEquals("Axis ••1234", upgradedAccount.nickname)
        assertEquals("Axis", upgradedAccount.bankOrProvider)
        assertEquals(15_000L, upgradedAccount.calculatedBalanceMinor)
        assertEquals(150_050L, upgradedAccount.confirmedBalanceMinor)
        assertEquals(fixedNow + 1_000L, upgradedAccount.lastSyncedAt)

        adapter.upsert(
            NormalizedTransaction(
                id = "tx-cc-purchase-1",
                amountMinor = 40_000L,
                direction = TransactionDirection.DEBIT,
                type = TransactionType.CREDIT_CARD_PURCHASE,
                merchant = "Amazon",
                description = "HDFC Credit Card purchase",
                maskedAccountSuffix = "4321",
                occurredAtEpochMillis = fixedNow + 2_000L,
                primarySourceType = SourceType.NOTIFICATION,
                createdAtEpochMillis = fixedNow + 2_000L,
                updatedAtEpochMillis = fixedNow + 2_000L,
            ),
        )
        val cardAfterPurchase = cardDao.getAllCards().first()
        assertEquals("HDFC ••4321", cardAfterPurchase.nickname)
        assertEquals(40_000L, cardAfterPurchase.currentOutstandingMinor)

        adapter.upsert(
            NormalizedTransaction(
                id = "tx-cc-repay-1",
                amountMinor = 15_000L,
                direction = TransactionDirection.CREDIT,
                type = TransactionType.CREDIT_CARD_REPAYMENT,
                merchant = "HDFC Card Payment",
                description = "HDFC Credit Card payment",
                maskedAccountSuffix = "4321",
                occurredAtEpochMillis = fixedNow + 3_000L,
                primarySourceType = SourceType.NOTIFICATION,
                createdAtEpochMillis = fixedNow + 3_000L,
                updatedAtEpochMillis = fixedNow + 3_000L,
            ),
        )
        assertEquals(25_000L, cardDao.getAllCards().first().currentOutstandingMinor)
    }

    @Test
    fun repositoryAdapterGuardsForeignKeysWhenAccountIdIsCreditCardOrCategoryIsMissing() = runTest {
        val accountDao = InMemoryAccountDao()
        val cardDao = InMemoryCreditCardDao()
        val categoryDao = InMemoryCategoryDao()
        val txDao = InMemoryTransactionDao()
        cardDao.upsertCard(
            CreditCardEntity(
                id = "cc_auto_4321",
                issuer = "HDFC",
                nickname = "HDFC ••4321",
                maskedIdentifier = "4321",
                creditLimitMinor = 0L,
                currentOutstandingMinor = 0L,
                currency = "INR",
                balanceConfidence = com.moneflect.app.data.local.entity.BalanceConfidenceLevel.ESTIMATED,
                lastUpdatedAt = fixedNow,
                isArchived = false,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )
        val adapter = Part2TransactionRepositoryAdapter(txDao, accountDao, cardDao, categoryDao)

        adapter.upsert(
            NormalizedTransaction(
                id = "tx-fk-guard-1",
                accountId = "cc_auto_4321",
                amountMinor = 12_500L,
                direction = TransactionDirection.DEBIT,
                type = TransactionType.CREDIT_CARD_PURCHASE,
                merchant = "Amazon",
                description = "HDFC Credit Card xx4321",
                maskedAccountSuffix = "4321",
                categoryId = "cat_does_not_exist",
                occurredAtEpochMillis = fixedNow,
                primarySourceType = SourceType.NOTIFICATION,
                createdAtEpochMillis = fixedNow,
                updatedAtEpochMillis = fixedNow,
            ),
        )

        val saved = txDao.getById("tx-fk-guard-1")
        assertTrue(saved != null)
        assertTrue(accountDao.getById(saved!!.accountId) != null)
        assertEquals("cc_auto_4321", saved.creditCardId)
        assertEquals(null, saved.categoryId)
        assertTrue(accountDao.getAllAccounts().none { it.maskedIdentifier == "4321" })
    }

    private fun createHarness(
        gmailMessages: List<GmailMessage> = emptyList(),
        safContent: String = "",
        gmailApiClient: GmailApiClient? = null,
    ): TestHarness {
        val accountDao = InMemoryAccountDao()
        val cardDao = InMemoryCreditCardDao()
        val transactionDao = InMemoryTransactionDao()
        val merchantRuleDao = InMemoryMerchantRuleDao()
        val categoryDao = InMemoryCategoryDao()
        val auditDao = InMemoryAuditDao()
        val cibilDao = InMemoryCibilDao()
        val settingDao = InMemoryAppSettingDao()
        val settingsRepo = SettingsRepository(settingDao, auditDao) { fixedNow }
        val modelsDir = Files.createTempDirectory("part2-bridge-test")

        val coordinator = Part2Coordinator(
            accountDao = accountDao,
            creditCardDao = cardDao,
            transactionDao = transactionDao,
            merchantRuleDao = merchantRuleDao,
            categoryDao = categoryDao,
            auditEventDao = auditDao,
            cibilSnapshotDao = cibilDao,
            settingsRepository = settingsRepo,
            modelsDir = modelsDir,
            documentOpener = SafDocumentOpener { ByteArrayInputStream(safContent.toByteArray(Charsets.UTF_8)) },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            artifactDownloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: com.moneflect.part2.localai.model.ModelArtifactSpec,
                    destinationFile: java.nio.file.Path,
                    onProgress: (Long, Long) -> Unit,
                ) = Unit
            },
            gmailApiClient = gmailApiClient ?: object : GmailApiClient {
                override suspend fun fetchMessages(
                    query: String,
                    syncCursor: String?,
                    oauthScope: String,
                ): GmailPage = GmailPage(messages = gmailMessages, nextSyncCursor = "cursor-1")
            },
            clockMs = { fixedNow },
        )

        return TestHarness(
            coordinator = coordinator,
            accountDao = accountDao,
            transactionDao = transactionDao,
            auditDao = auditDao,
        )
    }

    private class TestHarness(
        val coordinator: Part2Coordinator,
        val accountDao: InMemoryAccountDao,
        val transactionDao: InMemoryTransactionDao,
        val auditDao: InMemoryAuditDao,
    ) {
        suspend fun seedDefaultAccount() {
            accountDao.upsert(
                AccountEntity(
                    id = "acct_hdfc",
                    nickname = "HDFC Savings",
                    bankOrProvider = "HDFC",
                    accountType = AccountTypes.BANK_SAVINGS,
                    maskedIdentifier = "XX1234",
                    openingBalanceEffectiveAt = 1_000_000L,
                    calculatedBalanceMinor = 500_000L,
                    createdAt = 1_000_000L,
                    updatedAt = 1_000_000L,
                ),
            )
        }
    }

    private class InMemoryAccountDao : AccountDao {
        private val map = LinkedHashMap<String, AccountEntity>()
        private val flow = MutableStateFlow<List<AccountEntity>>(emptyList())
        override suspend fun upsert(account: AccountEntity) {
            map[account.id] = account
            flow.value = map.values.filter { !it.isArchived }
        }
        override suspend fun update(account: AccountEntity) = upsert(account)
        override suspend fun getById(id: String): AccountEntity? = map[id]
        override fun observeActiveAccounts(): Flow<List<AccountEntity>> = flow
        override fun observeAllAccounts(): Flow<List<AccountEntity>> = flow
        override suspend fun getAllAccounts(): List<AccountEntity> = map.values.toList()
        override fun observeTotalAssetAccountsBalanceMinor(): Flow<Long> = MutableStateFlow(0L)
        override fun observeTotalManualDebtMinor(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun updateCalculatedBalance(accountId: String, calculatedBalanceMinor: Long, updatedAt: Long) {}
        override suspend fun confirmBalance(accountId: String, confirmedBalanceMinor: Long, confidence: String, source: String, syncedAt: Long) {}
        override suspend fun setArchived(accountId: String, archived: Boolean, updatedAt: Long) {}
    }

    private class InMemoryCreditCardDao : CreditCardDao {
        private val cards = LinkedHashMap<String, CreditCardEntity>()
        override suspend fun upsertCard(card: CreditCardEntity) { cards[card.id] = card }
        override suspend fun updateCard(card: CreditCardEntity) = upsertCard(card)
        override suspend fun getCardById(id: String): CreditCardEntity? = cards[id]
        override fun observeActiveCards(): Flow<List<CreditCardEntity>> = MutableStateFlow(cards.values.toList())
        override suspend fun getAllCards(): List<CreditCardEntity> = cards.values.toList()
        override fun observeTotalOutstandingMinor(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun updateOutstanding(cardId: String, outstandingMinor: Long, updatedAt: Long) {}
        override suspend fun upsertStatement(statement: CardStatementEntity) {}
        override suspend fun getStatementById(statementId: String): CardStatementEntity? = null
        override fun observeStatementsForCard(cardId: String): Flow<List<CardStatementEntity>> = MutableStateFlow(emptyList())
        override suspend fun getAllStatements(): List<CardStatementEntity> = emptyList()
        override fun observeUpcomingStatements(fromMillis: Long, toMillis: Long): Flow<List<CardStatementEntity>> = MutableStateFlow(emptyList())
        override suspend fun updateStatementPaymentProgress(statementId: String, paidAmountMinor: Long, status: String, updatedAt: Long) {}
        override suspend fun insertPayment(payment: CardPaymentEntity) {}
        override fun observePaymentsForCard(cardId: String): Flow<List<CardPaymentEntity>> = MutableStateFlow(emptyList())
        override suspend fun getAllPayments(): List<CardPaymentEntity> = emptyList()
    }

    private class InMemoryTransactionDao : TransactionDao {
        private val txs = LinkedHashMap<String, TransactionEntity>()
        private val sources = mutableListOf<TransactionSourceEntity>()
        override suspend fun upsert(transaction: TransactionEntity) { txs[transaction.id] = transaction }
        override suspend fun update(transaction: TransactionEntity) = upsert(transaction)
        override suspend fun getById(id: String): TransactionEntity? = txs[id]
        override fun observeRecent(limit: Int): Flow<List<TransactionEntity>> = MutableStateFlow(txs.values.take(limit))
        override fun observeAwaitingReview(): Flow<List<TransactionEntity>> = MutableStateFlow(emptyList())
        override fun searchFiltered(query: String?, accountId: String?, categoryId: String?, transactionType: String?, direction: String?, fromDate: Long?, toDate: Long?): Flow<List<TransactionEntity>> = MutableStateFlow(txs.values.toList())
        override fun observeByAccount(accountId: String): Flow<List<TransactionEntity>> = MutableStateFlow(emptyList())
        override fun observeByCreditCard(creditCardId: String): Flow<List<TransactionEntity>> = MutableStateFlow(emptyList())
        override fun observePeriodIncomeMinor(fromDate: Long, toDate: Long): Flow<Long> = MutableStateFlow(0L)
        override fun observePeriodNetExpenseMinor(fromDate: Long, toDate: Long): Flow<Long> = MutableStateFlow(0L)
        override suspend fun softDelete(id: String, updatedAt: Long) {}
        override suspend fun getAllActive(): List<TransactionEntity> = txs.values.filter { !it.isDeleted }
        override suspend fun insertSource(source: TransactionSourceEntity) { sources.add(source) }
        override suspend fun getSourcesForTransaction(transactionId: String): List<TransactionSourceEntity> =
            sources.filter { it.transactionId == transactionId }
        override suspend fun getSourceByExternalId(sourceType: String, externalSourceId: String): TransactionSourceEntity? =
            sources.firstOrNull { it.sourceType == sourceType && it.externalSourceId == externalSourceId }
        override suspend fun getSourcesByBankReferenceId(bankReferenceId: String): List<TransactionSourceEntity> =
            sources.filter { it.bankReferenceId.equals(bankReferenceId, ignoreCase = true) }
        override suspend fun getAllExternalSourceIds(sourceType: String): List<String> =
            sources.filter { it.sourceType == sourceType }.mapNotNull { it.externalSourceId }
    }

    private class InMemoryMerchantRuleDao : MerchantRuleDao {
        private val rules = LinkedHashMap<String, MerchantRuleEntity>()
        override suspend fun upsert(rule: MerchantRuleEntity) { rules[rule.id] = rule }
        override fun observeAll(): Flow<List<MerchantRuleEntity>> = MutableStateFlow(rules.values.toList())
        override suspend fun getAll(): List<MerchantRuleEntity> = rules.values.toList()
        override suspend fun getByPattern(pattern: String): MerchantRuleEntity? = rules.values.firstOrNull { it.merchantPattern == pattern }
        override suspend fun deleteById(id: String) { rules.remove(id) }
    }

    private class InMemoryCategoryDao : CategoryDao {
        private val categories = DefaultCategories.seedList().associateByTo(LinkedHashMap()) { it.id }
        override suspend fun insertAllIgnore(categories: List<CategoryEntity>) {
            categories.forEach { this.categories.putIfAbsent(it.id, it) }
        }
        override suspend fun upsert(category: CategoryEntity) { categories[category.id] = category }
        override fun observeAll(): Flow<List<CategoryEntity>> = MutableStateFlow(categories.values.toList())
        override suspend fun getAll(): List<CategoryEntity> = categories.values.toList()
        override suspend fun getById(id: String): CategoryEntity? = categories[id]
        override suspend fun count(): Int = categories.size
        override suspend fun deleteCustomCategory(id: String) { categories.remove(id) }
    }

    private class InMemoryAuditDao : AuditEventDao {
        val events = mutableListOf<AuditEventEntity>()
        override suspend fun insert(event: AuditEventEntity) { events.add(event) }
        override fun observeRecent(limit: Int): Flow<List<AuditEventEntity>> = MutableStateFlow(events.take(limit))
        override fun observeForEntity(entityType: String, entityId: String): Flow<List<AuditEventEntity>> = MutableStateFlow(emptyList())
        override suspend fun getAll(): List<AuditEventEntity> = events.toList()
        override suspend fun count(): Int = events.size
    }

    private class InMemoryCibilDao : CibilSnapshotDao {
        private val items = LinkedHashMap<String, CibilSnapshotEntity>()
        override suspend fun upsert(snapshot: CibilSnapshotEntity) { items[snapshot.id] = snapshot }
        override fun observeHistory(): Flow<List<CibilSnapshotEntity>> = MutableStateFlow(items.values.toList())
        override fun observeLatest(): Flow<CibilSnapshotEntity?> = MutableStateFlow(items.values.firstOrNull())
        override suspend fun getAll(): List<CibilSnapshotEntity> = items.values.toList()
        override suspend fun deleteById(id: String) { items.remove(id) }
    }

    private class InMemoryAppSettingDao : AppSettingDao {
        private val settings = LinkedHashMap<String, AppSettingEntity>()
        private val flow = MutableStateFlow<List<AppSettingEntity>>(emptyList())
        override suspend fun upsert(setting: AppSettingEntity) {
            settings[setting.key] = setting
            flow.value = settings.values.toList()
        }
        override fun observeAll(): Flow<List<AppSettingEntity>> = flow
        override fun observeValue(key: String): Flow<String?> = flow.map { list -> list.firstOrNull { it.key == key }?.value }
        override suspend fun getValue(key: String): String? = settings[key]?.value
        override suspend fun delete(key: String) {
            settings.remove(key)
            flow.value = settings.values.toList()
        }
    }
}
