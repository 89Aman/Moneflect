package com.moneflect.part2.localai.runtime

import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.localai.download.ModelArtifactManager
import com.moneflect.part2.localai.model.LiteRtLmConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Abstraction over Google AI Edge LiteRT-LM on-device runtime.
 * Implementations execute strictly on local verified `.litertlm` files with zero external network calls.
 */
interface LiteRtLmRuntime {
    val isLoaded: Boolean
    val loadedModelPath: Path?

    suspend fun load(modelPath: Path, config: LiteRtLmConfig)

    suspend fun generate(prompt: String, maxOutputTokens: Int): String

    suspend fun unload()
}

/**
 * Injectable memory availability probe for enforcing low-memory fallback.
 */
fun interface MemoryMonitor {
    fun availableMemoryBytes(): Long
}

/**
 * Explicit reason why local AI declined or fell back to deterministic parsing / manual review.
 */
enum class FallbackReason {
    AI_DISABLED,
    MODEL_NOT_INSTALLED,
    LOW_MEMORY,
    NOT_AMBIGUOUS,
    SENSITIVE_CONTENT_BLOCKED,
    INVALID_MODEL_OUTPUT,
    RUNTIME_ERROR,
}

/**
 * Result wrapper for all local AI operations.
 */
sealed interface LocalAiResult<out T> {
    data class Success<T>(val value: T) : LocalAiResult<T>
    data class Fallback(val reason: FallbackReason, val detail: String) : LocalAiResult<Nothing>
}

/**
 * Manages the lifecycle of [LiteRtLmRuntime]:
 * - Runs all model load, inference, and unload work on a background [CoroutineDispatcher].
 * - Enforces low-memory guardrails before loading or running inference.
 * - Automatically unloads the model after [LiteRtLmConfig.idleUnloadTimeoutMillis] of inactivity.
 * - Ensures clean unload when the user deletes the downloaded model.
 */
class ManagedLiteRtLmEngine(
    private val runtime: LiteRtLmRuntime,
    private val artifactManager: ModelArtifactManager,
    private val memoryMonitor: MemoryMonitor,
    private val clockProvider: ClockProvider,
    private val config: LiteRtLmConfig = LiteRtLmConfig(),
    private val backgroundDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val lifecycleScope: CoroutineScope? = null,
) {
    private val mutex = Mutex()
    private var lastUsedAtEpochMillis: Long? = null
    private var idleUnloadJob: Job? = null

    val isModelLoaded: Boolean
        get() = runtime.isLoaded

    suspend fun isReadyForInference(): Boolean = withContext(backgroundDispatcher) {
        if (!artifactManager.aiEnabled.value) return@withContext false
        if (artifactManager.activeModelPath() == null) return@withContext false
        if (memoryMonitor.availableMemoryBytes() < config.minAvailableMemoryBytes) return@withContext false
        true
    }

    /**
     * Runs a single bounded on-device inference call on [backgroundDispatcher].
     * Never throws to callers; returns [LocalAiResult.Fallback] on low memory, missing model, or runtime failure.
     */
    suspend fun generate(prompt: String): LocalAiResult<String> = withContext(backgroundDispatcher) {
        mutex.withLock {
            if (!artifactManager.aiEnabled.value) {
                unloadLocked()
                return@withLock LocalAiResult.Fallback(
                    FallbackReason.AI_DISABLED,
                    "Local AI is disabled in Settings",
                )
            }

            val modelPath = artifactManager.activeModelPath()
            if (modelPath == null) {
                unloadLocked()
                return@withLock LocalAiResult.Fallback(
                    FallbackReason.MODEL_NOT_INSTALLED,
                    "No verified on-device AI model is installed",
                )
            }

            val availableMem = memoryMonitor.availableMemoryBytes()
            if (availableMem < config.minAvailableMemoryBytes) {
                unloadLocked()
                return@withLock LocalAiResult.Fallback(
                    FallbackReason.LOW_MEMORY,
                    "Available memory ($availableMem bytes) is below minimum (${config.minAvailableMemoryBytes} bytes)",
                )
            }

            try {
                val effectiveConfig = if (config.runtimeCacheDir != null) {
                    config
                } else {
                    config.copy(runtimeCacheDir = artifactManager.runtimeCacheDir)
                }

                if (!runtime.isLoaded || runtime.loadedModelPath != modelPath) {
                    if (runtime.isLoaded) {
                        runtime.unload()
                    }
                    runtime.load(modelPath, effectiveConfig)
                }

                idleUnloadJob?.cancel()
                val rawOutput = runtime.generate(prompt, effectiveConfig.maxOutputTokens)
                lastUsedAtEpochMillis = clockProvider.nowEpochMillis()
                scheduleIdleUnloadLocked()
                LocalAiResult.Success(rawOutput)
            } catch (oom: OutOfMemoryError) {
                runCatching { unloadLocked() }
                LocalAiResult.Fallback(
                    FallbackReason.LOW_MEMORY,
                    "OutOfMemoryError during local inference: ${oom.message ?: "low memory"}",
                )
            } catch (t: Throwable) {
                LocalAiResult.Fallback(
                    FallbackReason.RUNTIME_ERROR,
                    t.message ?: "Local runtime inference failed",
                )
            }
        }
    }

    /**
     * Unloads the model if it has been idle for at least [LiteRtLmConfig.idleUnloadTimeoutMillis].
     * Returns true if an unload occurred.
     */
    suspend fun unloadIfIdle(): Boolean = withContext(backgroundDispatcher) {
        mutex.withLock {
            val lastUsed = lastUsedAtEpochMillis ?: return@withLock false
            if (!runtime.isLoaded) return@withLock false
            val elapsed = clockProvider.nowEpochMillis() - lastUsed
            if (elapsed >= config.idleUnloadTimeoutMillis) {
                unloadLocked()
                true
            } else {
                false
            }
        }
    }

    /**
     * Immediately unloads the runtime (e.g., on model deletion, low-memory callback, or shutdown).
     */
    suspend fun unloadNow() = withContext(backgroundDispatcher) {
        mutex.withLock {
            unloadLocked()
        }
    }

    /**
     * Convenience hook that unloads the runtime before deleting the downloaded model artifact.
     */
    suspend fun deleteModelAndUnload() {
        artifactManager.deleteDownloadedModel(onBeforeDelete = { unloadNow() })
    }

    private suspend fun unloadLocked() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        if (runtime.isLoaded) {
            runtime.unload()
        }
        lastUsedAtEpochMillis = null
    }

    private fun scheduleIdleUnloadLocked() {
        val scope = lifecycleScope ?: return
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch(backgroundDispatcher) {
            delay(config.idleUnloadTimeoutMillis)
            unloadIfIdle()
        }
    }
}
