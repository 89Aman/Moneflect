package com.moneflect.part2.localai

import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.localai.download.ArtifactDownloader
import com.moneflect.part2.localai.download.ModelArtifactManager
import com.moneflect.part2.localai.download.NetworkPolicyChecker
import com.moneflect.part2.localai.download.NetworkState
import com.moneflect.part2.localai.download.Sha256Verifier
import com.moneflect.part2.localai.model.LiteRtLmConfig
import com.moneflect.part2.localai.model.ModelArtifactSpec
import com.moneflect.part2.localai.orchestrator.LocalAiOrchestrator
import com.moneflect.part2.localai.orchestrator.LocalFinancialSummary
import com.moneflect.part2.localai.privacy.SanitizationResult
import com.moneflect.part2.localai.privacy.SensitiveDataSanitizer
import com.moneflect.part2.localai.runtime.FallbackReason
import com.moneflect.part2.localai.runtime.LiteRtLmRuntime
import com.moneflect.part2.localai.runtime.LocalAiResult
import com.moneflect.part2.localai.runtime.ManagedLiteRtLmEngine
import com.moneflect.part2.localai.runtime.MemoryMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class LocalAiBoundaryAndRuntimeTest {

    @TempDir
    lateinit var tempDir: Path

    private class FakeLiteRtLmRuntime(
        var nextResponse: (String) -> String = { "{}" },
        var throwOomOnGenerate: Boolean = false,
    ) : LiteRtLmRuntime {
        override var isLoaded: Boolean = false
            private set
        override var loadedModelPath: Path? = null
            private set

        val receivedPrompts = mutableListOf<String>()
        val executionThreadNames = mutableListOf<String>()
        var loadCount = 0
        var unloadCount = 0

        override suspend fun load(modelPath: Path, config: LiteRtLmConfig) {
            executionThreadNames += Thread.currentThread().name
            loadCount += 1
            isLoaded = true
            loadedModelPath = modelPath
        }

        override suspend fun generate(prompt: String, maxOutputTokens: Int): String {
            executionThreadNames += Thread.currentThread().name
            receivedPrompts += prompt
            if (throwOomOnGenerate) {
                throw OutOfMemoryError("Simulated low RAM OOM")
            }
            return nextResponse(prompt)
        }

        override suspend fun unload() {
            unloadCount += 1
            isLoaded = false
            loadedModelPath = null
        }
    }

    private suspend fun createReadyManager(
        modelsDir: Path,
        clockProvider: ClockProvider,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): ModelArtifactManager {
        val bytes = "gemma-3-1b-it-int4-verified-binary".toByteArray()
        val spec = ModelArtifactSpec(
            fileName = "gemma-3-1b-it-int4.litertlm",
            version = "1.0.0",
            exactSizeBytes = bytes.size.toLong(),
            expectedSha256 = Sha256Verifier.computeSha256Hex(ByteArrayInputStream(bytes)),
        )
        val manager = ModelArtifactManager(
            appPrivateModelsDir = modelsDir,
            defaultSpec = spec,
            downloader = object : ArtifactDownloader {
                override suspend fun download(
                    spec: ModelArtifactSpec,
                    destinationFile: Path,
                    onProgress: (Long, Long) -> Unit,
                ) {
                    Files.write(destinationFile, bytes)
                    onProgress(bytes.size.toLong(), bytes.size.toLong())
                }
            },
            networkPolicyChecker = NetworkPolicyChecker { NetworkState.WIFI },
            clockProvider = clockProvider,
            ioDispatcher = dispatcher,
        )
        manager.confirmAndDownload(spec, userConfirmed = true)
        return manager
    }

    @Test
    fun `sensitive data sanitizer blocks OTP, PIN, password, and CVV messages and redacts inline secrets`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = createReadyManager(tempDir.resolve("models"), { 1_700_000_000_000L }, dispatcher)
        val runtime = FakeLiteRtLmRuntime(
            nextResponse = {
                """{"amountMinor":50000,"currency":"INR","direction":"DEBIT","inferredType":"EXPENSE","merchant":"Swiggy","confidence":0.91}"""
            },
        )
        val engine = ManagedLiteRtLmEngine(
            runtime = runtime,
            artifactManager = manager,
            memoryMonitor = MemoryMonitor { 2L * 1024 * 1024 * 1024 },
            clockProvider = { 1_700_000_000_000L },
            backgroundDispatcher = dispatcher,
        )
        val orchestrator = LocalAiOrchestrator(engine)

        val blockedInputs = listOf(
            "Your OTP for HDFC login is 482910. Do not share.",
            "739201 is your verification code to sign in.",
            "Your UPI PIN is 1234. Never share with anyone.",
            "Card CVV: 842 for authentication.",
            "Your password is SuperSecret99!",
        )
        for (input in blockedInputs) {
            val result = orchestrator.parseAmbiguousEventResult(
                redactedSummary = input,
                sourceType = SourceType.NOTIFICATION,
                receivedAtEpochMillis = 1_700_000_000_000L,
            )
            assertTrue(result is LocalAiResult.Fallback, "Expected blocked fallback for: $input")
            assertEquals(
                FallbackReason.SENSITIVE_CONTENT_BLOCKED,
                (result as LocalAiResult.Fallback).reason,
            )
        }
        // Runtime was never even invoked for blocked auth messages.
        assertEquals(0, runtime.receivedPrompts.size)

        // Financial message with inline sensitive fields gets redacted before reaching the model.
        val mixedMessage =
            "INR 500.00 debited at Swiggy using card 4111-2222-3333-4444 CVV 987 OTP 654321 PIN 4321 password: mySecret"
        val sanitized = SensitiveDataSanitizer.sanitizeForLocalAi(mixedMessage)
        assertTrue(sanitized is SanitizationResult.Sanitized)
        val redactedText = (sanitized as SanitizationResult.Sanitized).redactedText
        assertFalse(redactedText.contains("4111-2222-3333-4444"))
        assertFalse(redactedText.contains("987"))
        assertFalse(redactedText.contains("654321"))
        assertFalse(redactedText.contains("4321"))
        assertFalse(redactedText.contains("mySecret"))

        val parsed = orchestrator.parseAmbiguousEventResult(
            redactedSummary = mixedMessage,
            sourceType = SourceType.GMAIL,
            receivedAtEpochMillis = 1_700_000_000_000L,
        )
        assertTrue(parsed is LocalAiResult.Success)
        val promptSent = runtime.receivedPrompts.single()
        assertFalse(promptSent.contains("4111-2222-3333-4444"))
        assertFalse(promptSent.contains("654321"))
        assertFalse(promptSent.contains("mySecret"))
    }

    @Test
    fun `strict JSON schema validation and financial sanity checks reject hallucinated outputs`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val now = 1_700_000_000_000L
        val manager = createReadyManager(tempDir.resolve("models"), { now }, dispatcher)
        val runtime = FakeLiteRtLmRuntime()
        val engine = ManagedLiteRtLmEngine(
            runtime = runtime,
            artifactManager = manager,
            memoryMonitor = MemoryMonitor { 2L * 1024 * 1024 * 1024 },
            clockProvider = { now },
            backgroundDispatcher = dispatcher,
        )
        val orchestrator = LocalAiOrchestrator(engine)
        val categories = listOf(
            Category(id = "food", name = "Food & Dining"),
            Category(id = "groceries", name = "Groceries"),
        )

        // 1. Hallucinated categoryId rejected
        runtime.nextResponse = { """{"categoryId":"nonexistent","confidence":0.95,"rationale":"Guessed"}""" }
        val badCat = orchestrator.suggestCategoryResult("Swiggy", 45000L, "INR", TransactionDirection.DEBIT, categories)
        assertEquals(FallbackReason.INVALID_MODEL_OUTPUT, (badCat as LocalAiResult.Fallback).reason)

        // 2. Malformed JSON / extra unknown keys rejected
        runtime.nextResponse = { """{"categoryId":"food","confidence":0.95,"rationale":"Lunch","extra":"hack"}""" }
        val unknownKeyCat = orchestrator.suggestCategoryResult("Swiggy", 45000L, "INR", TransactionDirection.DEBIT, categories)
        assertEquals(FallbackReason.INVALID_MODEL_OUTPUT, (unknownKeyCat as LocalAiResult.Fallback).reason)

        // 3. Valid category suggestion accepted
        runtime.nextResponse = { """{"categoryId":"food","confidence":0.88,"rationale":"Food delivery merchant"}""" }
        val goodCat = orchestrator.suggestCategory("Swiggy", 45000L, "INR", TransactionDirection.DEBIT, categories)
        assertNotNull(goodCat)
        assertEquals("food", goodCat!!.categoryId)

        // 4. Negative amount and full card PAN in maskedAccountSuffix rejected
        runtime.nextResponse = {
            """{"amountMinor":-100,"currency":"INR","direction":"DEBIT","merchant":"Shop","confidence":0.9}"""
        }
        val negAmt = orchestrator.parseAmbiguousEventResult("Debited at Shop", SourceType.GMAIL, now)
        assertEquals(FallbackReason.INVALID_MODEL_OUTPUT, (negAmt as LocalAiResult.Fallback).reason)

        runtime.nextResponse = {
            """{"amountMinor":1000,"currency":"INR","direction":"DEBIT","merchant":"Shop","maskedAccountSuffix":"4111222233334444","confidence":0.9}"""
        }
        val badSuffix = orchestrator.parseAmbiguousEventResult("Debited at Shop", SourceType.GMAIL, now)
        assertEquals(FallbackReason.INVALID_MODEL_OUTPUT, (badSuffix as LocalAiResult.Fallback).reason)

        // 5. FD notice sanity checks: absurd interest rate (95%) and maturity < principal rejected
        runtime.nextResponse = {
            """{"bankName":"HDFC","principalMinor":10000000,"interestRatePercent":95.0,"startEpochMillis":1700000000000,"maturityEpochMillis":1731536000000,"maturityValueMinor":10725000,"currency":"INR"}"""
        }
        assertNull(orchestrator.extractFixedDepositNotice("HDFC FD booked for Rs 100000"))

        runtime.nextResponse = {
            """{"bankName":"HDFC","principalMinor":10000000,"interestRatePercent":7.25,"startEpochMillis":1700000000000,"maturityEpochMillis":1731536000000,"maturityValueMinor":9000000,"currency":"INR"}"""
        }
        assertNull(orchestrator.extractFixedDepositNotice("HDFC FD booked for Rs 100000"))

        // 6. Valid FD notice passes
        runtime.nextResponse = {
            """{"bankName":"HDFC Bank","principalMinor":10000000,"interestRatePercent":7.25,"startEpochMillis":1700000000000,"maturityEpochMillis":1731536000000,"maturityValueMinor":10725000,"currency":"INR"}"""
        }
        val validFd = orchestrator.extractFixedDepositNotice("HDFC Bank Fixed Deposit Rs 1,00,000 at 7.25%")
        assertNotNull(validFd)
        assertEquals("HDFC Bank", validFd!!.bankName)
        assertEquals(10_000_000L, validFd.principalMinor)
    }

    @Test
    fun `fallback-only boundary skips local AI when deterministic parser is unambiguous`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val now = 1_700_000_000_000L
        val manager = createReadyManager(tempDir.resolve("models"), { now }, dispatcher)
        val runtime = FakeLiteRtLmRuntime()
        val engine = ManagedLiteRtLmEngine(
            runtime = runtime,
            artifactManager = manager,
            memoryMonitor = MemoryMonitor { 2L * 1024 * 1024 * 1024 },
            clockProvider = { now },
            backgroundDispatcher = dispatcher,
        )
        val orchestrator = LocalAiOrchestrator(engine)

        val unambiguous = ParsedEventCandidate(
            eventId = "evt-1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "msg-1",
            sourceOrigin = "alerts@hdfcbank.net",
            amountMinor = 25000L,
            direction = TransactionDirection.DEBIT,
            inferredType = TransactionType.EXPENSE,
            merchant = "Zomato",
            occurredAtEpochMillis = now,
            parserName = "hdfc-regex-v1",
            confidence = 1.0,
            isAmbiguous = false,
        )

        val result = orchestrator.parseIfAmbiguous(
            deterministicCandidate = unambiguous,
            redactedSummary = "INR 250 debited at Zomato",
            sourceType = SourceType.GMAIL,
            receivedAtEpochMillis = now,
        )
        assertTrue(result is LocalAiResult.Fallback)
        assertEquals(FallbackReason.NOT_AMBIGUOUS, (result as LocalAiResult.Fallback).reason)
        assertEquals(0, runtime.receivedPrompts.size)
        assertEquals(0, runtime.loadCount)
    }

    @Test
    fun `idle timeout automatically unloads model after configured inactivity window`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var currentTime = 1_700_000_000_000L
        val clock = ClockProvider { currentTime }
        val manager = createReadyManager(tempDir.resolve("models"), clock, dispatcher)
        val runtime = FakeLiteRtLmRuntime(
            nextResponse = { """{"answer":"You spent Rs 12,000 on dining.","citedMetrics":["categoryTotalsMinor.food"],"confidence":0.92}""" },
        )
        val idleTimeoutMs = 60_000L
        val engine = ManagedLiteRtLmEngine(
            runtime = runtime,
            artifactManager = manager,
            memoryMonitor = MemoryMonitor { 2L * 1024 * 1024 * 1024 },
            clockProvider = clock,
            config = LiteRtLmConfig(contextLengthTokens = 2048, idleUnloadTimeoutMillis = idleTimeoutMs),
            backgroundDispatcher = dispatcher,
            lifecycleScope = CoroutineScope(dispatcher),
        )
        val orchestrator = LocalAiOrchestrator(engine)

        val summary = LocalFinancialSummary(
            periodLabel = "2026-11",
            totalIncomeMinor = 15_000_000L,
            totalExpenseMinor = 4_500_000L,
            netSavingsMinor = 10_500_000L,
            categoryTotalsMinor = mapOf("food" to 1_200_000L),
        )

        val qaResult = orchestrator.answerReadOnlyQuestion("How much did I spend on food?", summary)
        assertTrue(qaResult is LocalAiResult.Success)
        assertTrue(engine.isModelLoaded)
        assertEquals(1, runtime.loadCount)

        // Advance half the idle timeout -> still loaded
        currentTime += 30_000L
        advanceTimeBy(30_000L)
        runCurrent()
        assertTrue(engine.isModelLoaded)

        // Advance past idle timeout -> automatically unloaded
        currentTime += 35_000L
        advanceTimeBy(35_000L)
        runCurrent()
        assertFalse(engine.isModelLoaded)
        assertEquals(1, runtime.unloadCount)
    }

    @Test
    fun `low-memory condition and OOM unload model and fall back cleanly`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val now = 1_700_000_000_000L
        val manager = createReadyManager(tempDir.resolve("models"), { now }, dispatcher)
        var availableMemBytes = 2L * 1024 * 1024 * 1024
        val runtime = FakeLiteRtLmRuntime(
            nextResponse = { """{"categoryId":"food","confidence":0.9,"rationale":"Cafe"}""" },
        )
        val engine = ManagedLiteRtLmEngine(
            runtime = runtime,
            artifactManager = manager,
            memoryMonitor = MemoryMonitor { availableMemBytes },
            clockProvider = { now },
            config = LiteRtLmConfig(minAvailableMemoryBytes = 512L * 1024 * 1024),
            backgroundDispatcher = dispatcher,
        )
        val orchestrator = LocalAiOrchestrator(engine)
        val categories = listOf(Category(id = "food", name = "Food & Dining"))

        // Initially healthy memory -> loads and succeeds
        assertTrue(orchestrator.isAvailable())
        assertNotNull(orchestrator.suggestCategory("Cafe", 25000L, "INR", TransactionDirection.DEBIT, categories))
        assertTrue(engine.isModelLoaded)

        // Drop available RAM below threshold -> unloads model and falls back cleanly
        availableMemBytes = 128L * 1024 * 1024
        assertFalse(orchestrator.isAvailable())
        val lowMemResult = orchestrator.suggestCategoryResult("Cafe", 25000L, "INR", TransactionDirection.DEBIT, categories)
        assertTrue(lowMemResult is LocalAiResult.Fallback)
        assertEquals(FallbackReason.LOW_MEMORY, (lowMemResult as LocalAiResult.Fallback).reason)
        assertFalse(engine.isModelLoaded)

        // Restore RAM, trigger OOM inside runtime -> unloads cleanly and returns LOW_MEMORY fallback
        availableMemBytes = 2L * 1024 * 1024 * 1024
        runtime.throwOomOnGenerate = true
        val oomResult = orchestrator.suggestCategoryResult("Cafe", 25000L, "INR", TransactionDirection.DEBIT, categories)
        assertTrue(oomResult is LocalAiResult.Fallback)
        assertEquals(FallbackReason.LOW_MEMORY, (oomResult as LocalAiResult.Fallback).reason)
        assertFalse(engine.isModelLoaded)
    }

    @Test
    fun `inference runs exclusively on dedicated background dispatcher and respects context config bounds`() = runTest {
        assertThrows<IllegalArgumentException> { LiteRtLmConfig(contextLengthTokens = 1024) }
        assertThrows<IllegalArgumentException> { LiteRtLmConfig(contextLengthTokens = 8192) }

        val bgExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "moneflect-local-ai-bg")
        }
        val bgDispatcher = bgExecutor.asCoroutineDispatcher()
        try {
            val callerThread = Thread.currentThread().name
            val manager = createReadyManager(tempDir.resolve("models"), { 1_700_000_000_000L }, bgDispatcher)
            val runtime = FakeLiteRtLmRuntime(
                nextResponse = { """{"categoryId":"food","confidence":0.9,"rationale":"Cafe"}""" },
            )
            val engine = ManagedLiteRtLmEngine(
                runtime = runtime,
                artifactManager = manager,
                memoryMonitor = MemoryMonitor { 2L * 1024 * 1024 * 1024 },
                clockProvider = { 1_700_000_000_000L },
                config = LiteRtLmConfig(contextLengthTokens = 4096),
                backgroundDispatcher = bgDispatcher,
            )
            val orchestrator = LocalAiOrchestrator(engine)
            val suggestion = orchestrator.suggestCategory(
                merchant = "Blue Tokai",
                amountMinor = 32000L,
                currency = "INR",
                direction = TransactionDirection.DEBIT,
                availableCategories = listOf(Category("food", "Food & Dining")),
            )
            assertNotNull(suggestion)
            assertTrue(runtime.executionThreadNames.isNotEmpty())
            for (threadName in runtime.executionThreadNames) {
                assertEquals("moneflect-local-ai-bg", threadName)
                assertNotEquals(callerThread, threadName)
            }

            // Deleting the model unloads the runtime and causes clean MODEL_NOT_INSTALLED fallback
            engine.deleteModelAndUnload()
            assertFalse(engine.isModelLoaded)
            assertFalse(orchestrator.isAvailable())
            val afterDelete = orchestrator.suggestCategoryResult(
                merchant = "Blue Tokai",
                amountMinor = 32000L,
                currency = "INR",
                direction = TransactionDirection.DEBIT,
                availableCategories = listOf(Category("food", "Food & Dining")),
            )
            assertEquals(FallbackReason.MODEL_NOT_INSTALLED, (afterDelete as LocalAiResult.Fallback).reason)
        } finally {
            bgDispatcher.close()
            bgExecutor.shutdownNow()
        }
    }
}
