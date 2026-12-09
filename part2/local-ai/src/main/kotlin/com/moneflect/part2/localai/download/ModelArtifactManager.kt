package com.moneflect.part2.localai.download

import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.localai.model.InstalledModelRecord
import com.moneflect.part2.localai.model.ModelArtifactSpec
import com.moneflect.part2.localai.model.ModelDownloadState
import com.moneflect.part2.localai.model.PreDownloadConfirmation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Manages post-install download, local sideload, SHA-256 verification, atomic version swap,
 * and isolated deletion of the on-device `.litertlm` model in app-private storage.
 *
 * Security & privacy invariants:
 * - Never bundles models in APK or downloads silently without explicit user confirmation.
 * - Never references or modifies financial ledger repositories or deterministic parsers.
 * - Keeps the previous verified model intact until any replacement finishes and passes SHA-256 verification.
 */
class ModelArtifactManager(
    private val appPrivateModelsDir: Path,
    private val defaultSpec: ModelArtifactSpec,
    private val downloader: ArtifactDownloader,
    private val networkPolicyChecker: NetworkPolicyChecker,
    private val clockProvider: ClockProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    initialWifiOnly: Boolean = true,
    initialAiEnabled: Boolean = true,
) {
    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = false
    }

    private val stagingDir: Path = appPrivateModelsDir.resolve("staging")
    private val versionsDir: Path = appPrivateModelsDir.resolve("versions")
    val runtimeCacheDir: Path = appPrivateModelsDir.resolve("runtime-cache")
    private val activePointerFile: Path = appPrivateModelsDir.resolve("active_model.json")

    private val operationMutex = Mutex()
    private var activeDownloadJob: Job? = null
    private var lastAttemptedSpec: ModelArtifactSpec? = null

    private val _wifiOnlyEnabled = MutableStateFlow(initialWifiOnly)
    val wifiOnlyEnabled: StateFlow<Boolean> = _wifiOnlyEnabled.asStateFlow()

    private val _aiEnabled = MutableStateFlow(initialAiEnabled)
    val aiEnabled: StateFlow<Boolean> = _aiEnabled.asStateFlow()

    private val _state: MutableStateFlow<ModelDownloadState>
    val state: StateFlow<ModelDownloadState>

    init {
        Files.createDirectories(appPrivateModelsDir)
        Files.createDirectories(stagingDir)
        Files.createDirectories(versionsDir)
        Files.createDirectories(runtimeCacheDir)

        val existing = loadActiveRecord()
        _state = MutableStateFlow(
            if (existing != null) {
                ModelDownloadState.Ready(existing)
            } else {
                ModelDownloadState.NotInstalled(
                    PreDownloadConfirmation(
                        spec = defaultSpec,
                        wifiOnlyEnabled = initialWifiOnly,
                    ),
                )
            },
        )
        state = _state.asStateFlow()
    }

    fun setAiEnabled(enabled: Boolean) {
        _aiEnabled.value = enabled
    }

    fun setWifiOnly(enabled: Boolean) {
        _wifiOnlyEnabled.value = enabled
        when (val current = _state.value) {
            is ModelDownloadState.NotInstalled -> {
                _state.value = ModelDownloadState.NotInstalled(
                    current.confirmation.copy(wifiOnlyEnabled = enabled),
                )
            }
            is ModelDownloadState.DeclinedByUser -> {
                _state.value = ModelDownloadState.DeclinedByUser(
                    current.confirmation.copy(wifiOnlyEnabled = enabled),
                )
            }
            else -> Unit
        }
    }

    /**
     * Records the user choosing "Not now" on the pre-download confirmation prompt.
     * The rest of the application continues normally with deterministic parsing.
     */
    fun declineDownload() {
        val currentActive = activeRecord()
        if (currentActive == null) {
            _state.value = ModelDownloadState.DeclinedByUser(
                PreDownloadConfirmation(
                    spec = defaultSpec,
                    wifiOnlyEnabled = _wifiOnlyEnabled.value,
                ),
            )
        }
    }

    /**
     * Returns the verified active model metadata, or null if no verified model is installed.
     */
    fun activeRecord(): InstalledModelRecord? = loadActiveRecord()

    /**
     * Resolves the verified active `.litertlm` file path on disk, or null if missing/uninstalled.
     */
    fun activeModelPath(): Path? {
        val record = loadActiveRecord() ?: return null
        val path = appPrivateModelsDir.resolve(record.relativeModelPath).normalize()
        if (!path.startsWith(appPrivateModelsDir.normalize())) return null
        return if (Files.isRegularFile(path)) path else null
    }

    /**
     * Starts an explicit user-confirmed download in [scope], returning the cancellable [Job].
     * Enforces explicit confirmation and Wi-Fi-only policy before touching the network.
     */
    fun startDownload(
        scope: CoroutineScope,
        spec: ModelArtifactSpec = defaultSpec,
        userConfirmed: Boolean,
    ): Job {
        val job = scope.launch(ioDispatcher) {
            confirmAndDownload(spec = spec, userConfirmed = userConfirmed)
        }
        activeDownloadJob = job
        return job
    }

    /**
     * Downloads, verifies SHA-256 + exact byte size, and atomically activates [spec].
     * Must only be invoked after explicit user confirmation (`userConfirmed = true`).
     */
    suspend fun confirmAndDownload(
        spec: ModelArtifactSpec = defaultSpec,
        userConfirmed: Boolean,
    ): ModelDownloadState {
        if (!userConfirmed) {
            val previous = loadActiveRecord()
            val blocked = if (previous != null) {
                ModelDownloadState.Failed(
                    spec = spec,
                    reason = "Explicit user confirmation is required before downloading AI model",
                    retryable = true,
                    previousActive = previous,
                )
            } else {
                ModelDownloadState.NotInstalled(
                    PreDownloadConfirmation(spec = spec, wifiOnlyEnabled = _wifiOnlyEnabled.value),
                )
            }
            _state.value = blocked
            return blocked
        }

        lastAttemptedSpec = spec
        val previousActive = loadActiveRecord()

        when (networkPolicyChecker.currentNetworkState()) {
            NetworkState.OFFLINE -> {
                val failed = ModelDownloadState.Failed(
                    spec = spec,
                    reason = "Device is offline; deterministic parsing remains available",
                    retryable = true,
                    previousActive = previousActive,
                )
                _state.value = failed
                return failed
            }
            NetworkState.CELLULAR_METERED -> {
                if (_wifiOnlyEnabled.value) {
                    val waiting = ModelDownloadState.WaitingForWifi(
                        spec = spec,
                        previousActive = previousActive,
                    )
                    _state.value = waiting
                    return waiting
                }
            }
            NetworkState.WIFI -> Unit
        }

        return operationMutex.withLock {
            withContext(ioDispatcher) {
                val stagingFile = stagingDir.resolve("${spec.version}-${UUID.randomUUID()}.partial")
                try {
                    _state.value = ModelDownloadState.Downloading(
                        spec = spec,
                        downloadedBytes = 0L,
                        totalBytes = spec.exactSizeBytes,
                        previousActive = previousActive,
                    )

                    downloader.download(spec, stagingFile) { downloadedBytes, totalBytes ->
                        _state.value = ModelDownloadState.Downloading(
                            spec = spec,
                            downloadedBytes = downloadedBytes.coerceAtLeast(0L),
                            totalBytes = if (totalBytes > 0L) totalBytes else spec.exactSizeBytes,
                            previousActive = previousActive,
                        )
                    }

                    verifyAndActivateStagedFile(
                        stagingFile = stagingFile,
                        spec = spec,
                        previousActive = previousActive,
                    )
                } catch (cancelled: CancellationException) {
                    Files.deleteIfExists(stagingFile)
                    val cancelledState = ModelDownloadState.Cancelled(
                        spec = spec,
                        previousActive = previousActive,
                    )
                    _state.value = cancelledState
                    throw cancelled
                } catch (t: Throwable) {
                    Files.deleteIfExists(stagingFile)
                    val failed = ModelDownloadState.Failed(
                        spec = spec,
                        reason = t.message ?: "Model download failed",
                        retryable = true,
                        previousActive = previousActive,
                    )
                    _state.value = failed
                    failed
                } finally {
                    activeDownloadJob = null
                }
            }
        }
    }

    /**
     * Cancels an in-flight download, cleans up partial staging data, and keeps any previously active model intact.
     */
    fun cancelDownload() {
        val currentJob = activeDownloadJob
        if (currentJob != null && currentJob.isActive) {
            currentJob.cancel(CancellationException("Model download cancelled by user"))
        } else {
            val previousActive = loadActiveRecord()
            val targetSpec = lastAttemptedSpec ?: defaultSpec
            _state.value = ModelDownloadState.Cancelled(
                spec = targetSpec,
                previousActive = previousActive,
            )
        }
    }

    /**
     * Retries the last failed/cancelled/waiting download (still honoring Wi-Fi-only policy).
     */
    suspend fun retryDownload(userConfirmed: Boolean = true): ModelDownloadState {
        val spec = lastAttemptedSpec ?: defaultSpec
        return confirmAndDownload(spec = spec, userConfirmed = userConfirmed)
    }

    /**
     * Local sideload path into app-private storage: copies a user-selected `.litertlm` file into staging,
     * verifies exact size and SHA-256 checksum, and atomically activates it.
     */
    suspend fun sideloadModel(
        sourceFile: Path,
        spec: ModelArtifactSpec = defaultSpec,
        userConfirmed: Boolean,
    ): ModelDownloadState {
        if (!userConfirmed) {
            return ModelDownloadState.Failed(
                spec = spec,
                reason = "Explicit user confirmation is required before sideloading AI model",
                retryable = true,
                previousActive = loadActiveRecord(),
            ).also { _state.value = it }
        }

        lastAttemptedSpec = spec
        val previousActive = loadActiveRecord()

        return operationMutex.withLock {
            withContext(ioDispatcher) {
                val stagingFile = stagingDir.resolve("sideload-${spec.version}-${UUID.randomUUID()}.partial")
                try {
                    if (!Files.isRegularFile(sourceFile)) {
                        val failed = ModelDownloadState.Failed(
                            spec = spec,
                            reason = "Selected sideload file does not exist",
                            retryable = true,
                            previousActive = previousActive,
                        )
                        _state.value = failed
                        return@withContext failed
                    }
                    Files.copy(sourceFile, stagingFile, StandardCopyOption.REPLACE_EXISTING)
                    verifyAndActivateStagedFile(
                        stagingFile = stagingFile,
                        spec = spec,
                        previousActive = previousActive,
                    )
                } catch (t: Throwable) {
                    Files.deleteIfExists(stagingFile)
                    val failed = ModelDownloadState.Failed(
                        spec = spec,
                        reason = t.message ?: "Model sideload failed",
                        retryable = true,
                        previousActive = previousActive,
                    )
                    _state.value = failed
                    failed
                }
            }
        }
    }

    /**
     * Settings action: "Delete downloaded AI model".
     * Unloads any active runtime via [onBeforeDelete], deletes all model artifacts and runtime cache,
     * and resets download state to [ModelDownloadState.NotInstalled].
     * Never touches financial ledger files or deterministic parsing rules.
     */
    suspend fun deleteDownloadedModel(onBeforeDelete: suspend () -> Unit = {}) {
        cancelDownload()
        operationMutex.withLock {
            onBeforeDelete()
            withContext(ioDispatcher) {
                Files.deleteIfExists(activePointerFile)
                deleteDirectoryContents(stagingDir)
                deleteDirectoryContents(versionsDir)
                deleteDirectoryContents(runtimeCacheDir)
            }
            _state.value = ModelDownloadState.NotInstalled(
                PreDownloadConfirmation(
                    spec = defaultSpec,
                    wifiOnlyEnabled = _wifiOnlyEnabled.value,
                ),
            )
        }
    }

    private fun verifyAndActivateStagedFile(
        stagingFile: Path,
        spec: ModelArtifactSpec,
        previousActive: InstalledModelRecord?,
    ): ModelDownloadState {
        _state.value = ModelDownloadState.Verifying(
            spec = spec,
            previousActive = previousActive,
        )

        val verification = Sha256Verifier.verify(
            file = stagingFile,
            expectedSizeBytes = spec.exactSizeBytes,
            expectedSha256Hex = spec.expectedSha256,
        )
        if (verification is VerificationResult.Failed) {
            Files.deleteIfExists(stagingFile)
            val failed = ModelDownloadState.Failed(
                spec = spec,
                reason = verification.reason,
                retryable = true,
                previousActive = previousActive,
            )
            _state.value = failed
            return failed
        }

        val versionFolderName = "${sanitizeSegment(spec.version)}-${UUID.randomUUID().toString().take(8)}"
        val versionDir = versionsDir.resolve(versionFolderName)
        Files.createDirectories(versionDir)
        val finalModelFile = versionDir.resolve(spec.fileName)
        moveAtomicallyOrReplace(stagingFile, finalModelFile)

        val relativePath = appPrivateModelsDir.relativize(finalModelFile).toString().replace('\\', '/')
        val newRecord = InstalledModelRecord(
            artifactId = spec.artifactId,
            modelName = spec.modelName,
            quantization = spec.quantization,
            version = spec.version,
            fileName = spec.fileName,
            exactSizeBytes = spec.exactSizeBytes,
            sha256 = spec.expectedSha256,
            relativeModelPath = relativePath,
            installedAtEpochMillis = clockProvider.nowEpochMillis(),
        )

        // Atomically update the active pointer so readers see either the old verified model or the new one.
        val tempPointer = appPrivateModelsDir.resolve("active_model.json.tmp.${UUID.randomUUID()}")
        Files.writeString(tempPointer, json.encodeToString(newRecord), Charsets.UTF_8)
        moveAtomicallyOrReplace(tempPointer, activePointerFile)

        // Clean up superseded version directory only after the atomic switch succeeds.
        if (previousActive != null && previousActive.relativeModelPath != newRecord.relativeModelPath) {
            val oldFile = appPrivateModelsDir.resolve(previousActive.relativeModelPath).normalize()
            val oldParent = oldFile.parent
            if (oldParent != null && oldParent.startsWith(versionsDir.normalize()) && oldParent != versionDir) {
                deleteRecursively(oldParent)
            }
        }

        val ready = ModelDownloadState.Ready(newRecord)
        _state.value = ready
        return ready
    }

    private fun loadActiveRecord(): InstalledModelRecord? {
        if (!Files.isRegularFile(activePointerFile)) return null
        return runCatching {
            val content = Files.readString(activePointerFile, Charsets.UTF_8)
            val record = json.decodeFromString<InstalledModelRecord>(content)
            val resolved = appPrivateModelsDir.resolve(record.relativeModelPath).normalize()
            if (resolved.startsWith(appPrivateModelsDir.normalize()) && Files.isRegularFile(resolved)) {
                record
            } else {
                null
            }
        }.getOrNull()
    }

    private fun moveAtomicallyOrReplace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sanitizeSegment(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "v" }

    private fun deleteDirectoryContents(dir: Path) {
        if (!Files.isDirectory(dir)) return
        Files.list(dir).use { stream ->
            stream.forEach { child -> deleteRecursively(child) }
        }
    }

    private fun deleteRecursively(path: Path) {
        if (!Files.exists(path)) return
        if (Files.isDirectory(path)) {
            Files.list(path).use { stream ->
                stream.forEach { child -> deleteRecursively(child) }
            }
        }
        Files.deleteIfExists(path)
    }
}
