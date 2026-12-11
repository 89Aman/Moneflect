package com.moneflect.app.integration.part2

import com.moneflect.part2.localai.model.LiteRtLmConfig
import com.moneflect.part2.localai.runtime.LiteRtLmRuntime
import com.moneflect.part2.localai.runtime.MemoryMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

/**
 * Android [LiteRtLmRuntime] adapter that validates local `.litertlm` model files and available
 * memory on load, and falls back gracefully when no native LiteRT-LM JNI engine is bundled.
 */
class AndroidLiteRtLmRuntime(
    private val memoryMonitor: MemoryMonitor,
) : LiteRtLmRuntime {

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var currentModelPath: Path? = null

    @Volatile
    private var currentConfig: LiteRtLmConfig? = null

    override val isLoaded: Boolean
        get() = loaded

    override val loadedModelPath: Path?
        get() = currentModelPath

    override suspend fun load(modelPath: Path, config: LiteRtLmConfig) = withContext(Dispatchers.IO) {
        require(Files.isRegularFile(modelPath) && Files.isReadable(modelPath)) {
            "Model file does not exist or is not readable: $modelPath"
        }
        val sizeBytes = Files.size(modelPath)
        require(sizeBytes > 0L) {
            "Model file is empty: $modelPath"
        }
        val availableMem = memoryMonitor.availableMemoryBytes()
        check(availableMem >= config.minAvailableMemoryBytes) {
            "Available memory ($availableMem bytes) is below minimum (${config.minAvailableMemoryBytes} bytes)"
        }

        currentModelPath = modelPath
        currentConfig = config
        loaded = true
    }

    override suspend fun generate(prompt: String, maxOutputTokens: Int): String {
        val modelPath = currentModelPath
        check(loaded && modelPath != null && Files.isRegularFile(modelPath)) {
            "No .litertlm model is currently loaded"
        }
        val minMem = currentConfig?.minAvailableMemoryBytes ?: 0L
        val availableMem = memoryMonitor.availableMemoryBytes()
        check(availableMem >= minMem) {
            "Available memory ($availableMem bytes) is below minimum ($minMem bytes)"
        }
        throw IllegalStateException(
            "LiteRT-LM native JNI engine is not bundled; falling back to deterministic parsing.",
        )
    }

    override suspend fun unload() {
        loaded = false
        currentModelPath = null
        currentConfig = null
    }
}
