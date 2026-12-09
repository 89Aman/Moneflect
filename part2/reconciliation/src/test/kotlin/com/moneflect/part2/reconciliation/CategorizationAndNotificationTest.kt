package com.moneflect.part2.reconciliation

import com.moneflect.part2.contracts.model.AccountDescriptor
import com.moneflect.part2.contracts.model.CategorizationState
import com.moneflect.part2.contracts.model.MerchantRule
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.service.AiCategorySuggestion
import com.moneflect.part2.contracts.service.ClockProvider
import com.moneflect.part2.contracts.service.ProcessingOutcome
import com.moneflect.part2.reconciliation.categorization.CategorizationEngine
import com.moneflect.part2.reconciliation.categorization.CategorizationNotificationBuilder
import com.moneflect.part2.reconciliation.categorization.CategorizationNotificationPayload
import com.moneflect.part2.reconciliation.dedup.DeduplicationEngine
import com.moneflect.part2.reconciliation.filter.LocalFinancialEventFilter
import com.moneflect.part2.reconciliation.parser.DeterministicParserRegistry
import com.moneflect.part2.reconciliation.pipeline.ReconciliationPipeline
import com.moneflect.part2.reconciliation.transfer.TransferAndCardMatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CategorizationAndNotificationTest {

    private val accounts = listOf(
        AccountDescriptor(id = "acct_hdfc", name = "HDFC Savings", maskedSuffix = "1234", isCreditCard = false),
    )

    @Test
    fun `exit gate - saved user merchant_rules always outrank AI and never invoke AI`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val ruleRepo = InMemoryMerchantRuleRepository()
        val catRepo = InMemoryCategoryRepository()
        val auditRepo = InMemoryAuditEventRepository()
        val fakeAi = FakeLocalAiFallbackService(
            available = true,
            categorySuggestion = AiCategorySuggestion(
                categoryId = "cat_shopping",
                confidence = 0.95,
                rationale = "AI guessed shopping",
            ),
        )
        val clock = ClockProvider { 1_773_310_000_000L }

        ruleRepo.upsert(
            MerchantRule(
                id = "rule_swiggy",
                merchantPattern = "swiggy",
                categoryId = "cat_food_dining",
                isUserApproved = true,
                priority = 1000,
                createdAtEpochMillis = 1_773_000_000_000L,
                updatedAtEpochMillis = 1_773_000_000_000L,
            ),
        )

        val pipeline = ReconciliationPipeline(
            eventFilter = LocalFinancialEventFilter(),
            parserRegistry = DeterministicParserRegistry(),
            transferAndCardMatcher = TransferAndCardMatcher({ accounts }, txRepo),
            deduplicationEngine = DeduplicationEngine(txRepo, srcRepo),
            categorizationEngine = CategorizationEngine(txRepo, ruleRepo, catRepo, auditRepo, fakeAi, clock),
            transactionRepository = txRepo,
            transactionSourceRepository = srcRepo,
            categoryRepository = catRepo,
            localAiFallbackService = fakeAi,
            clock = clock,
        )

        val event = RawFinancialEvent(
            eventId = "evt_rule_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_rule_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.650.00 debited from HDFC Bank A/c **1234 on 12-03-2026 to VPA swiggy@axisbank (UPI Ref No 607111222333).",
            receivedAtEpochMillis = 1_773_310_000_000L,
        )

        val outcome = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(event))
        val tx = txRepo.findById(outcome.transactionId)!!

        assertEquals("cat_food_dining", tx.effectiveCategoryId)
        assertEquals(CategorizationState.RULE_MATCHED, tx.categorizationState)
        assertEquals(0, fakeAi.suggestCategoryCalls, "AI must not be called when a saved merchant rule matches")
    }

    @Test
    fun `exit gate - user category correction persists separately, writes audit log, and AI never overwrites it`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val ruleRepo = InMemoryMerchantRuleRepository()
        val catRepo = InMemoryCategoryRepository()
        val auditRepo = InMemoryAuditEventRepository()
        val fakeAi = FakeLocalAiFallbackService(
            available = true,
            categorySuggestion = AiCategorySuggestion(
                categoryId = "cat_shopping",
                confidence = 0.88,
                rationale = "AI guessed shopping",
            ),
        )
        val clock = ClockProvider { 1_773_310_000_000L }
        val categorizationEngine = CategorizationEngine(txRepo, ruleRepo, catRepo, auditRepo, fakeAi, clock)

        val pipeline = ReconciliationPipeline(
            eventFilter = LocalFinancialEventFilter(),
            parserRegistry = DeterministicParserRegistry(),
            transferAndCardMatcher = TransferAndCardMatcher({ accounts }, txRepo),
            deduplicationEngine = DeduplicationEngine(txRepo, srcRepo),
            categorizationEngine = categorizationEngine,
            transactionRepository = txRepo,
            transactionSourceRepository = srcRepo,
            categoryRepository = catRepo,
            localAiFallbackService = fakeAi,
            clock = clock,
        )

        val event1 = RawFinancialEvent(
            eventId = "evt_ai_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_ai_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.899.00 debited from HDFC Bank A/c **1234 on 12-03-2026 to VPA bigbasket@icici (UPI Ref No 607444555666).",
            receivedAtEpochMillis = 1_773_310_000_000L,
        )

        val outcome1 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(event1))
        val initialTx = txRepo.findById(outcome1.transactionId)!!
        assertEquals("cat_shopping", initialTx.effectiveCategoryId)
        assertEquals(CategorizationState.AI_SUGGESTED, initialTx.categorizationState)

        // User corrects category to Groceries and checks "Remember this merchant's category".
        categorizationEngine.applyUserCorrection(
            transactionId = initialTx.id,
            newCategoryId = "cat_groceries",
            rememberMerchantRule = true,
        )

        val correctedTx = txRepo.findById(initialTx.id)!!
        assertEquals("cat_groceries", correctedTx.userConfirmedCategoryId)
        assertEquals("cat_groceries", correctedTx.effectiveCategoryId)
        assertEquals(CategorizationState.USER_CONFIRMED, correctedTx.categorizationState)

        // Attempt a subsequent AI suggestion on the same transaction -> must NOT overwrite user correction.
        categorizationEngine.applyAiSuggestionIfAllowed(initialTx.id, "cat_other")
        val afterAiAttempt = txRepo.findById(initialTx.id)!!
        assertEquals("cat_groceries", afterAiAttempt.effectiveCategoryId)
        assertEquals("cat_groceries", afterAiAttempt.userConfirmedCategoryId)
        assertEquals(CategorizationState.USER_CONFIRMED, afterAiAttempt.categorizationState)

        // Audit events recorded for both user override and remembered merchant rule.
        assertEquals(1, auditRepo.findByEntity("transaction", initialTx.id).size)
        assertTrue(auditRepo.findAll().any { it.action == "MERCHANT_RULE_SAVED" })

        // Future payment to same merchant uses saved user rule without calling AI again.
        val callsBefore = fakeAi.suggestCategoryCalls
        val event2 = RawFinancialEvent(
            eventId = "evt_ai_2",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_ai_2",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.1,120.00 debited from HDFC Bank A/c **1234 on 13-03-2026 to VPA bigbasket@icici (UPI Ref No 607444555999).",
            receivedAtEpochMillis = 1_773_396_400_000L,
        )
        val outcome2 = assertInstanceOf(ProcessingOutcome.Accepted::class.java, pipeline.process(event2))
        val tx2 = txRepo.findById(outcome2.transactionId)!!
        assertEquals("cat_groceries", tx2.effectiveCategoryId)
        assertEquals(CategorizationState.RULE_MATCHED, tx2.categorizationState)
        assertEquals(callsBefore, fakeAi.suggestCategoryCalls)
    }

    @Test
    fun `emits privacy-safe local notification for unknown category and in Ask me after every expense mode`() = runTest {
        val txRepo = InMemoryTransactionRepository()
        val srcRepo = InMemoryTransactionSourceRepository()
        val ruleRepo = InMemoryMerchantRuleRepository()
        val catRepo = InMemoryCategoryRepository()
        val auditRepo = InMemoryAuditEventRepository()
        val clock = ClockProvider { 1_773_310_000_000L }

        val emittedPayloads = mutableListOf<CategorizationNotificationPayload>()
        var askAfterEveryExpense = false

        val pipeline = ReconciliationPipeline(
            eventFilter = LocalFinancialEventFilter(),
            parserRegistry = DeterministicParserRegistry(),
            transferAndCardMatcher = TransferAndCardMatcher({ accounts }, txRepo),
            deduplicationEngine = DeduplicationEngine(txRepo, srcRepo),
            categorizationEngine = CategorizationEngine(txRepo, ruleRepo, catRepo, auditRepo, null, clock),
            transactionRepository = txRepo,
            transactionSourceRepository = srcRepo,
            categoryRepository = catRepo,
            askAfterEveryExpenseProvider = { askAfterEveryExpense },
            onNotificationPayload = { emittedPayloads.add(it) },
            clock = clock,
        )

        // 1. Unknown category expense -> must emit privacy-safe notification.
        val unknownExpense = RawFinancialEvent(
            eventId = "evt_notif_cat_1",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_cat_1",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.420.50 debited from HDFC Bank A/c **1234 on 12-03-2026 to VPA thirdwave@okicici (UPI Ref No 607888111222).",
            receivedAtEpochMillis = 1_773_310_000_000L,
        )
        pipeline.process(unknownExpense)

        assertEquals(1, emittedPayloads.size)
        val payload = emittedPayloads.single()
        assertTrue(payload.isPrivacySafeOnLockScreen)
        // Lock-screen text must NOT reveal merchant, amount, or account suffix.
        assertFalse(payload.lockScreenBody.contains("Thirdwave", ignoreCase = true))
        assertFalse(payload.lockScreenBody.contains("420.50"))
        assertFalse(payload.lockScreenBody.contains("1234"))
        // Unlocked summary shows minimal details only.
        assertTrue(payload.unlockedSummary.contains("Thirdwave"))
        assertTrue(payload.unlockedSummary.contains("₹420.50"))
        assertTrue(payload.unlockedSummary.contains("XX1234"))
        assertEquals(CategorizationNotificationBuilder.REMEMBER_MERCHANT_LABEL, payload.rememberMerchantActionLabel)
        assertTrue(payload.quickCategoryActions.isNotEmpty())
        assertTrue(payload.deepLinkUri.startsWith("moneflect://transaction/"))

        // 2. Known rule-matched expense with askAfterEveryExpense=false -> should NOT emit notification.
        ruleRepo.upsert(
            MerchantRule(
                id = "rule_thirdwave",
                merchantPattern = "thirdwave",
                categoryId = "cat_food_dining",
                isUserApproved = true,
                createdAtEpochMillis = 1_773_310_000_000L,
                updatedAtEpochMillis = 1_773_310_000_000L,
            ),
        )
        val knownExpenseSilent = RawFinancialEvent(
            eventId = "evt_notif_cat_2",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_cat_2",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.310.00 debited from HDFC Bank A/c **1234 on 13-03-2026 to VPA thirdwave@okicici (UPI Ref No 607888111333).",
            receivedAtEpochMillis = 1_773_396_400_000L,
        )
        pipeline.process(knownExpenseSilent)
        assertEquals(1, emittedPayloads.size)

        // 3. Same known rule-matched expense with askAfterEveryExpense=true -> MUST emit notification.
        askAfterEveryExpense = true
        val knownExpensePrompted = RawFinancialEvent(
            eventId = "evt_notif_cat_3",
            sourceType = SourceType.GMAIL,
            sourceMessageId = "gmail_cat_3",
            sourceOrigin = "alerts@hdfcbank.net",
            rawText = "Rs.290.00 debited from HDFC Bank A/c **1234 on 14-03-2026 to VPA thirdwave@okicici (UPI Ref No 607888111444).",
            receivedAtEpochMillis = 1_773_482_800_000L,
        )
        pipeline.process(knownExpensePrompted)
        assertEquals(2, emittedPayloads.size)
        assertNotNull(emittedPayloads.last().unlockedSummary.takeIf { it.contains("₹290.00") })
    }
}
