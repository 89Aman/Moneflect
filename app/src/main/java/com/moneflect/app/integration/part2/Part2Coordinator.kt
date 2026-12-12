package com.moneflect.app.integration.part2

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import androidx.core.net.toUri
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.part2.connectors.gmail.GmailApiClient
import com.moneflect.part2.connectors.gmail.GmailConnector
import com.moneflect.part2.connectors.gmail.GmailPage
import com.moneflect.part2.connectors.notifications.BankingNotificationProcessor
import com.moneflect.part2.connectors.notifications.IncomingNotification
import com.moneflect.part2.connectors.notifications.KnownBankingApps
import com.moneflect.part2.connectors.notifications.NotificationProcessResult
import com.moneflect.part2.connectors.saf.CibilImportResult
import com.moneflect.part2.connectors.saf.PdfFlateTextExtractor
import com.moneflect.part2.connectors.saf.SafDocumentHandle
import com.moneflect.part2.connectors.saf.SafDocumentImporter
import com.moneflect.part2.connectors.saf.SafDocumentOpener
import com.moneflect.part2.connectors.saf.SafImportKind
import com.moneflect.part2.connectors.saf.StatementImportResult
import com.moneflect.part2.connectors.settings.SourceSettingsManager
import com.moneflect.part2.connectors.settings.SourceSettingsSnapshot
import com.moneflect.part2.connectors.settings.SyncNowResult
import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.localai.download.ArtifactDownloader
import com.moneflect.part2.localai.download.ModelArtifactManager
import com.moneflect.part2.localai.download.NetworkPolicyChecker
import com.moneflect.part2.localai.download.NetworkState
import com.moneflect.part2.localai.download.Sha256Verifier
import com.moneflect.part2.localai.model.LiteRtLmConfig
import com.moneflect.part2.localai.model.ModelArtifactSpec
import com.moneflect.part2.localai.model.ModelDownloadState
import com.moneflect.part2.localai.orchestrator.LocalAiOrchestrator
import com.moneflect.part2.localai.runtime.LiteRtLmRuntime
import com.moneflect.part2.localai.runtime.ManagedLiteRtLmEngine
import com.moneflect.part2.localai.runtime.MemoryMonitor
import com.moneflect.part2.reconciliation.categorization.CategorizationEngine
import com.moneflect.part2.reconciliation.dedup.DeduplicationEngine
import com.moneflect.part2.reconciliation.filter.LocalFinancialEventFilter
import com.moneflect.part2.reconciliation.parser.DeterministicParserRegistry
import com.moneflect.part2.reconciliation.pipeline.ReconciliationPipeline
import com.moneflect.part2.reconciliation.transfer.TransferAndCardMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal object Part2BridgeRegistry {
    @Volatile
    var coordinator: Part2Coordinator? = null
}

/**
 * Coordinates Part 2 ingestion (Gmail, NotificationListener, SAF statements/CIBIL) and
 * optional on-device AI model lifecycle with Part 1's encrypted Room database.
 */
class Part2Coordinator(
    private val accountDao: AccountDao,
    private val creditCardDao: CreditCardDao,
    private val transactionDao: TransactionDao,
    private val merchantRuleDao: MerchantRuleDao,
    private val categoryDao: CategoryDao,
    private val auditEventDao: AuditEventDao,
    private val cibilSnapshotDao: CibilSnapshotDao,
    settingsRepository: SettingsRepository,
    modelsDir: Path,
    private val documentOpener: SafDocumentOpener,
    networkPolicyChecker: NetworkPolicyChecker,
    private val artifactDownloader: ArtifactDownloader,
    private val gmailApiClient: GmailApiClient? = null,
    liteRtLmRuntime: LiteRtLmRuntime = UnconfiguredLiteRtLmRuntime(),
    memoryMonitor: MemoryMonitor = DefaultMemoryMonitor(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val appContext: Context? = null,
) {
    private val isUsingNoOpGmail = gmailApiClient is NoOpGmailApiClient

    private val clock = ClockProvider { clockMs() }

    private val txRepo = Part2TransactionRepositoryAdapter(transactionDao, accountDao, creditCardDao, categoryDao)
    private val sourceRepo = Part2TransactionSourceRepositoryAdapter(transactionDao)
    private val ruleRepo = Part2MerchantRuleRepositoryAdapter(merchantRuleDao)
    private val categoryRepo = Part2CategoryRepositoryAdapter(categoryDao, clockMs)
    private val auditRepo = Part2AuditEventRepositoryAdapter(auditEventDao)
    private val syncStateRepo = Part2SourceSyncStateRepositoryAdapter(settingsRepository)

    val modelArtifactManager: ModelArtifactManager = ModelArtifactManager(
        appPrivateModelsDir = modelsDir,
        defaultSpec = DEFAULT_GEMMA_SPEC,
        downloader = artifactDownloader,
        networkPolicyChecker = networkPolicyChecker,
        clockProvider = clock,
    )

    private val aiEngine = ManagedLiteRtLmEngine(
        runtime = liteRtLmRuntime,
        artifactManager = modelArtifactManager,
        memoryMonitor = memoryMonitor,
        clockProvider = clock,
    )

    private val aiOrchestrator = LocalAiOrchestrator(engine = aiEngine)

    private val categorizationEngine = CategorizationEngine(
        transactionRepository = txRepo,
        merchantRuleRepository = ruleRepo,
        categoryRepository = categoryRepo,
        auditEventRepository = auditRepo,
        localAiFallbackService = aiOrchestrator,
        clock = clock,
    )

    @Volatile
    private var cachedDescriptors: List<com.moneflect.part2.contracts.model.AccountDescriptor> = emptyList()

    @Volatile
    private var cachedDescriptorsAtMs: Long = 0L

    private val transferAndCardMatcher = TransferAndCardMatcher(
        accountsProvider = {
            val now = clockMs()
            val cached = cachedDescriptors
            if (cached.isNotEmpty() && now - cachedDescriptorsAtMs < 2_000L) {
                cached
            } else {
                runBlocking {
                    val accounts = accountDao.getAllAccounts().filter { !it.isArchived }.map { it.toPart2Descriptor() }
                    val cards = creditCardDao.getAllCards().filter { !it.isArchived }.map { it.toPart2Descriptor() }
                    (accounts + cards).also {
                        cachedDescriptors = it
                        cachedDescriptorsAtMs = now
                    }
                }
            }
        },
        transactionRepository = txRepo,
    )

    val pipeline: ReconciliationPipeline = ReconciliationPipeline(
        eventFilter = LocalFinancialEventFilter(),
        parserRegistry = DeterministicParserRegistry(),
        transferAndCardMatcher = transferAndCardMatcher,
        deduplicationEngine = DeduplicationEngine(txRepo, sourceRepo),
        categorizationEngine = categorizationEngine,
        transactionRepository = txRepo,
        transactionSourceRepository = sourceRepo,
        categoryRepository = categoryRepo,
        localAiFallbackService = aiOrchestrator,
        clock = clock,
    )

    private val gmailConnector: GmailConnector? = gmailApiClient?.let { client ->
        GmailConnector(
            apiClient = client,
            sourceSyncStateRepository = syncStateRepo,
            eventProcessor = pipeline,
            clock = clock,
        )
    }

    val sourceSettingsManager: SourceSettingsManager = SourceSettingsManager(
        sourceSyncStateRepository = syncStateRepo,
        gmailConnector = gmailConnector,
        auditEventRepository = auditRepo,
        clock = clock,
    )

    val notificationProcessor: BankingNotificationProcessor = BankingNotificationProcessor(
        sourceSyncStateRepository = syncStateRepo,
        eventProcessor = pipeline,
        clock = clock,
    )

    val safImporter: SafDocumentImporter = SafDocumentImporter(
        documentOpener = documentOpener,
        eventProcessor = pipeline,
        pdfTextExtractor = PdfFlateTextExtractor,
        sourceSyncStateRepository = syncStateRepo,
        auditEventRepository = auditRepo,
        clock = clock,
    )

    private val settingsRepoRef = settingsRepository

    private val phoneSmsScanner: PhoneSmsScanner? = appContext?.let {
        PhoneSmsScanner(
            context = it,
            eventProcessor = pipeline,
            clockMs = clockMs,
            knownSmsIdsProvider = {
                buildSet {
                    addAll(transactionDao.getAllExternalSourceIds("NOTIFICATION"))
                    addAll(transactionDao.getAllExternalSourceIds("SMS"))
                }
            },
            lastScanEpochMsProvider = {
                settingsRepoRef.getSetting("last_sms_scan_epoch_ms")?.toLongOrNull()
            },
            onScanCompletedEpochMs = { maxEpochMs ->
                settingsRepoRef.setSetting(
                    key = "last_sms_scan_epoch_ms",
                    value = maxEpochMs.toString(),
                    recordAudit = false,
                )
            },
            targetCountsProvider = {
                val banks = settingsRepoRef.getSetting("expected_bank_accounts")?.toIntOrNull()
                val cards = settingsRepoRef.getSetting("expected_credit_cards")?.toIntOrNull()
                if (banks != null && cards != null) banks to cards else null
            },
            discoveredCountsProvider = {
                val banks = accountDao.getAllAccounts().count { !it.isArchived }
                val cards = creditCardDao.getAllCards().count { !it.isArchived }
                banks to cards
            },
        )
    }

    private val _sourceSnapshots = MutableStateFlow<List<SourceSettingsSnapshot>>(emptyList())
    val sourceSnapshots: StateFlow<List<SourceSettingsSnapshot>> = _sourceSnapshots.asStateFlow()

    private val _allowedBankingPackages = MutableStateFlow<Set<String>>(emptySet())
    val allowedBankingPackages: StateFlow<Set<String>> = _allowedBankingPackages.asStateFlow()

    private val _lastSyncMessage = MutableStateFlow<String?>(null)
    val lastSyncMessage: StateFlow<String?> = _lastSyncMessage.asStateFlow()

    val aiModelState: StateFlow<ModelDownloadState> = modelArtifactManager.state
    val aiEnabled: StateFlow<Boolean> = modelArtifactManager.aiEnabled
    val aiWifiOnly: StateFlow<Boolean> = modelArtifactManager.wifiOnlyEnabled

    fun setGmailAccessToken(token: String?) {
        val cleaned = token?.trim()?.takeIf { it.isNotEmpty() }
        (gmailApiClient as? GmailRestApiClient)?.accessToken = cleaned
        runBlocking {
            if (cleaned != null) {
                settingsRepoRef.setSetting("gmail_oauth_access_token", cleaned, recordAudit = false)
            } else {
                settingsRepoRef.setSetting("gmail_oauth_access_token", "", recordAudit = false)
            }
        }
    }

    fun hasGmailAccessToken(): Boolean {
        val client = gmailApiClient as? GmailRestApiClient ?: return false
        if (client.accessToken.isNullOrBlank()) {
            val saved = runBlocking { settingsRepoRef.getSetting("gmail_oauth_access_token") }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (saved != null) {
                client.accessToken = saved
            }
        }
        return !client.accessToken.isNullOrBlank()
    }

    suspend fun refreshSources() = withContext(Dispatchers.IO) {
        _sourceSnapshots.value = sourceSettingsManager.getAllSourceStatuses()
        _allowedBankingPackages.value = sourceSettingsManager.getAllowedBankingApps()
    }

    suspend fun runFullScanNow(forceFullScan: Boolean = false): String = withContext(Dispatchers.IO) {
        cachedDescriptorsAtMs = 0L
        detectAndImportPersistentModelIfNeeded()
        refreshSources()

        val smsSummary = when (val smsResult = phoneSmsScanner?.scanInbox(forceFullScan = forceFullScan)) {
            PhoneSmsScanner.ScanResult.PermissionMissing ->
                "Grant SMS permission to scan phone messages"
            is PhoneSmsScanner.ScanResult.Completed ->
                "Scanned ${smsResult.scannedCount} phone messages: ${smsResult.addedCount} transactions added"
            null ->
                "Full phone scan complete."
        }

        val gmailSummary = if (hasGmailAccessToken()) {
            when (val gmailResult = syncNow(SourceType.GMAIL)) {
                is SyncNowResult.GmailSynced ->
                    gmailResult.result.skippedReason
                        ?: "Gmail synced: ${gmailResult.result.acceptedCount} added (${gmailResult.result.mergedCount} merged)"
                is SyncNowResult.Skipped -> gmailResult.reason
                else -> null
            }
        } else {
            null
        }

        val summary = if (!gmailSummary.isNullOrBlank()) {
            "$smsSummary; $gmailSummary"
        } else {
            smsSummary
        }

        refreshSources()
        _lastSyncMessage.value = summary
        summary
    }

    suspend fun setSourceEnabled(
        sourceType: SourceType,
        enabled: Boolean,
        permissionStatus: PermissionStatus = if (enabled) PermissionStatus.GRANTED else PermissionStatus.NOT_REQUESTED,
    ) {
        if (enabled) {
            val defaultPkgs = if (sourceType == SourceType.NOTIFICATION && _allowedBankingPackages.value.isEmpty()) {
                KnownBankingApps.defaultCatalog.keys
            } else {
                null
            }
            sourceSettingsManager.connectSource(
                sourceType = sourceType,
                permissionStatus = permissionStatus,
                allowedPackages = defaultPkgs,
            )
        } else {
            sourceSettingsManager.disconnectSource(sourceType = sourceType)
        }
        refreshSources()
    }

    suspend fun setAllowedBankingApps(packageNames: Set<String>) {
        sourceSettingsManager.setAllowedBankingApps(packageNames)
        refreshSources()
    }

    suspend fun syncNow(
        sourceType: SourceType,
        dateRange: DateRange? = null,
    ): SyncNowResult {
        val gmailNotConnected = isUsingNoOpGmail ||
            (gmailApiClient is GmailRestApiClient && !hasGmailAccessToken())
        if (sourceType == SourceType.GMAIL && gmailNotConnected) {
            _lastSyncMessage.value = GMAIL_NOT_CONNECTED_MESSAGE
            refreshSources()
            return SyncNowResult.Skipped(
                sourceType = SourceType.GMAIL,
                reason = GMAIL_NOT_CONNECTED_MESSAGE,
            )
        }
        val result = sourceSettingsManager.syncNow(sourceType, dateRange)
        _lastSyncMessage.value = when (result) {
            is SyncNowResult.GmailSynced ->
                result.result.skippedReason
                    ?: "Gmail synced: ${result.result.acceptedCount} added (${result.result.mergedCount} merged)"
            is SyncNowResult.PassiveSourceActive ->
                "Notification listener active"
            is SyncNowResult.RequiresUserDocumentPick ->
                "Pick a ${sourceType.name} file to import"
            is SyncNowResult.Skipped ->
                result.reason
        }
        refreshSources()
        return result
    }

    suspend fun importSafDocument(handle: SafDocumentHandle): StatementImportResult {
        return try {
            val result = safImporter.importStatement(handle)
            _lastSyncMessage.value = if (
                handle.importKind == SafImportKind.BANK_STATEMENT_PDF &&
                result.totalRecordsRead == 0
            ) {
                PDF_UNREADABLE_MESSAGE
            } else {
                "Imported ${result.fileName}: ${result.acceptedCount} added (${result.mergedCount} merged)"
            }
            refreshSources()
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            _lastSyncMessage.value = if (handle.importKind == SafImportKind.BANK_STATEMENT_PDF) {
                PDF_UNREADABLE_MESSAGE
            } else {
                "Could not import ${handle.displayName}. Please check the file format and try again."
            }
            refreshSources()
            StatementImportResult(
                sourceType = if (handle.importKind == SafImportKind.BANK_STATEMENT_PDF) {
                    SourceType.STATEMENT_PDF
                } else {
                    SourceType.STATEMENT_CSV
                },
                fileName = handle.displayName,
                totalRecordsRead = 0,
                acceptedCount = 0,
                mergedCount = 0,
                needsReviewCount = 0,
                discardedCount = 0,
                importedAtEpochMillis = clockMs(),
            )
        }
    }

    suspend fun importCibilPdf(handle: SafDocumentHandle): CibilImportResult? {
        return try {
            val result = safImporter.importCibilReport(handle)
            cibilSnapshotDao.upsert(
                CibilSnapshotEntity(
                    id = UUID.randomUUID().toString(),
                    score = result.record.score,
                    retrievedAt = result.record.retrievedAtEpochMillis,
                    source = "CIBIL_PDF:${result.record.sourceFileName}",
                    notes = result.record.factors.takeIf { it.isNotEmpty() }?.joinToString("; "),
                    createdAt = clockMs(),
                ),
            )
            _lastSyncMessage.value = "Imported CIBIL score ${result.record.score}"
            refreshSources()
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            _lastSyncMessage.value = PDF_UNREADABLE_MESSAGE
            refreshSources()
            null
        }
    }

    suspend fun onNotificationPosted(notification: IncomingNotification): NotificationProcessResult {
        val result = notificationProcessor.onNotificationPosted(notification)
        refreshSources()
        return result
    }

    fun setAiEnabled(enabled: Boolean) {
        modelArtifactManager.setAiEnabled(enabled)
    }

    fun setAiWifiOnly(wifiOnly: Boolean) {
        modelArtifactManager.setWifiOnly(wifiOnly)
    }

    fun startAiModelDownload(scope: CoroutineScope, huggingFaceToken: String? = null) {
        (artifactDownloader as? HttpArtifactDownloader)?.bearerToken = huggingFaceToken?.trim()?.takeIf { it.isNotEmpty() }
        modelArtifactManager.startDownload(scope = scope, userConfirmed = true)
    }

    suspend fun importAiModelFromUri(uri: String, displayName: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            val rawName = displayName?.substringAfterLast('/')?.trim().orEmpty()
            val safeName = if (rawName.endsWith(".litertlm") && !rawName.contains("..")) {
                rawName
            } else {
                DEFAULT_GEMMA_SPEC.fileName
            }
            val stagingDir = modelArtifactManager.runtimeCacheDir.parent.resolve("staging")
            Files.createDirectories(stagingDir)
            val stagedFile = stagingDir.resolve("import-${UUID.randomUUID()}.litertlm")
            try {
                documentOpener.openInputStream(uri).use { input ->
                    Files.newOutputStream(stagedFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                val sizeBytes = Files.size(stagedFile)
                if (sizeBytes <= 0L) return@withContext false
                val sha256 = Sha256Verifier.computeSha256Hex(stagedFile)
                val spec = DEFAULT_GEMMA_SPEC.copy(
                    fileName = safeName,
                    exactSizeBytes = sizeBytes,
                    expectedSha256 = sha256,
                )
                modelArtifactManager.sideloadModel(
                    sourceFile = stagedFile,
                    spec = spec,
                    userConfirmed = true,
                ) is ModelDownloadState.Ready
            } catch (_: Exception) {
                false
            } finally {
                runCatching { Files.deleteIfExists(stagedFile) }
            }
        }

    fun cancelAiModelDownload() {
        modelArtifactManager.cancelDownload()
    }

    suspend fun deleteAiModel() {
        aiEngine.deleteModelAndUnload()
    }

    /**
     * Scans [persistentDirs] for an existing `.litertlm` model file when no model is currently active
     * and imports it into app-private storage so the model survives app updates and reinstalls.
     */
    suspend fun detectAndImportPersistentModelIfNeeded(
        persistentDirs: List<Path> = appContext?.let(::defaultPersistentModelDirs).orEmpty(),
    ): Boolean {
        if (modelArtifactManager.state.value is ModelDownloadState.Ready) {
            return false
        }

        return withContext(Dispatchers.IO) {
            for (dir in persistentDirs) {
                val candidateFile = findFirstReadableModelFile(dir) ?: continue
                val imported = try {
                    val sizeBytes = Files.size(candidateFile)
                    if (sizeBytes <= 0L) continue
                    val sha256 = Sha256Verifier.computeSha256Hex(candidateFile)
                    val spec = DEFAULT_GEMMA_SPEC.copy(
                        fileName = candidateFile.fileName.toString(),
                        exactSizeBytes = sizeBytes,
                        expectedSha256 = sha256,
                    )
                    modelArtifactManager.sideloadModel(
                        sourceFile = candidateFile,
                        spec = spec,
                        userConfirmed = true,
                    ) is ModelDownloadState.Ready
                } catch (_: SecurityException) {
                    false
                } catch (_: IOException) {
                    false
                }
                if (imported) return@withContext true
            }
            false
        }
    }

    private fun findFirstReadableModelFile(dir: Path): Path? {
        return try {
            if (!Files.isDirectory(dir)) return null
            Files.list(dir).use { stream ->
                var selected: Path? = null
                val iterator = stream.iterator()
                while (iterator.hasNext()) {
                    val path = iterator.next()
                    val name = path.fileName?.toString() ?: continue
                    if (!name.endsWith(".litertlm") || name.contains("..")) continue
                    if (Files.isRegularFile(path) && Files.isReadable(path) && Files.size(path) > 0L) {
                        if (selected == null || name < selected.fileName.toString()) {
                            selected = path
                        }
                    }
                }
                selected
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    fun clearSyncMessage() {
        _lastSyncMessage.value = null
    }

    companion object {
        internal const val GMAIL_NOT_CONNECTED_MESSAGE =
            "Gmail sync is not connected yet. Use Notification Access or Import Statement (CSV/PDF) in Data Sources."
        internal const val PDF_UNREADABLE_MESSAGE =
            "This PDF could not be read automatically. Try exporting a CSV statement from your bank."

        val DEFAULT_GEMMA_SPEC = ModelArtifactSpec(
            fileName = "gemma-3-1b-it-int4.litertlm",
            version = "1.0.0",
            exactSizeBytes = 529_000_000L,
            expectedSha256 = "0".repeat(64),
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma-3-1b-it-int4.litertlm",
        )

        fun defaultPersistentModelDirs(context: Context): List<Path> = listOfNotNull(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?.toPath()
                ?.resolve("Moneflect"),
            context.getExternalFilesDir("local-ai-models")?.toPath(),
        )

        fun create(
            context: Context,
            database: MoneflectDatabase,
            settingsRepository: SettingsRepository,
        ): Part2Coordinator {
            val appContext = context.applicationContext
            val modelsDir = appContext.filesDir.toPath().resolve("local-ai-models")
            val memoryMonitor = DefaultMemoryMonitor()
            val coordinator = Part2Coordinator(
                accountDao = database.accountDao(),
                creditCardDao = database.creditCardDao(),
                transactionDao = database.transactionDao(),
                merchantRuleDao = database.merchantRuleDao(),
                categoryDao = database.categoryDao(),
                auditEventDao = database.auditEventDao(),
                cibilSnapshotDao = database.cibilSnapshotDao(),
                settingsRepository = settingsRepository,
                modelsDir = modelsDir,
                documentOpener = SafDocumentOpener { uri ->
                    appContext.contentResolver.openInputStream(uri.toUri())
                        ?: throw IllegalStateException("Cannot open SAF document: $uri")
                },
                networkPolicyChecker = AndroidNetworkPolicyChecker(appContext),
                artifactDownloader = HttpArtifactDownloader(),
                gmailApiClient = GmailRestApiClient(),
                liteRtLmRuntime = AndroidLiteRtLmRuntime(memoryMonitor = memoryMonitor),
                memoryMonitor = memoryMonitor,
                appContext = appContext,
            )
            Part2BridgeRegistry.coordinator = coordinator
            return coordinator
        }
    }
}

private class AndroidNetworkPolicyChecker(private val context: Context) : NetworkPolicyChecker {
    override fun currentNetworkState(): NetworkState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkState.OFFLINE
        val network = cm.activeNetwork ?: return NetworkState.OFFLINE
        val caps = cm.getNetworkCapabilities(network) ?: return NetworkState.OFFLINE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkState.WIFI
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkState.CELLULAR_METERED
            else -> NetworkState.OFFLINE
        }
    }
}

private class HttpArtifactDownloader : ArtifactDownloader {
    @Volatile
    var bearerToken: String? = null

    override suspend fun download(
        spec: ModelArtifactSpec,
        destinationFile: Path,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val url = spec.downloadUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Model download URL is not configured for ${spec.artifactId}")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            bearerToken?.let { token ->
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        try {
            val code = connection.responseCode
            if (code == 401 || code == 403) {
                throw IllegalStateException(
                    "Accept the Gemma license on Hugging Face or place the .litertlm file in Downloads/Moneflect.",
                )
            }
            if (code >= 400) {
                throw IllegalStateException(
                    "Download failed (HTTP $code). You can also place the .litertlm file in Downloads/Moneflect.",
                )
            }
            val total = connection.contentLengthLong.takeIf { it > 0L } ?: spec.exactSizeBytes
            connection.inputStream.use { input ->
                copyStreamWithProgress(input, destinationFile, total, onProgress)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun copyStreamWithProgress(
        input: InputStream,
        destinationFile: Path,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        Files.newOutputStream(destinationFile).use { output ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                copied += read
                onProgress(copied, totalBytes)
            }
        }
    }
}

internal class NoOpGmailApiClient : GmailApiClient {
    override suspend fun fetchMessages(
        query: String,
        syncCursor: String?,
        oauthScope: String,
    ): GmailPage = GmailPage(messages = emptyList(), nextSyncCursor = syncCursor)
}

private class UnconfiguredLiteRtLmRuntime : LiteRtLmRuntime {
    override val isLoaded: Boolean = false
    override val loadedModelPath: Path? = null

    override suspend fun load(modelPath: Path, config: LiteRtLmConfig) = Unit

    override suspend fun generate(prompt: String, maxOutputTokens: Int): String =
        throw IllegalStateException("LiteRT-LM native runtime is not configured")

    override suspend fun unload() = Unit
}

private class DefaultMemoryMonitor : MemoryMonitor {
    override fun availableMemoryBytes(): Long = Runtime.getRuntime().freeMemory() +
        (Runtime.getRuntime().maxMemory() - Runtime.getRuntime().totalMemory())
}
