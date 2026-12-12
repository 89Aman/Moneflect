package com.moneflect.app.ai

import com.moneflect.app.data.FakeCategoryDao
import com.moneflect.app.data.FakeCreditCardDao
import com.moneflect.app.data.FakeMerchantRuleDao
import com.moneflect.app.data.FakeTransactionDao
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.integration.part2.MerchantWebLookupTool
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantToolAgentTest {

    private val fixedNow = 1_750_000_000_000L

    @Test
    fun learnsSelfTransferRuleFromMotherAccountPromptAndUpdatesTransactions() = runTest {
        val txDao = FakeTransactionDao()
        val cardDao = FakeCreditCardDao()
        val catDao = FakeCategoryDao()
        val ruleDao = FakeMerchantRuleDao()

        txDao.upsert(
            TransactionEntity(
                id = "tx-mother-1",
                accountId = "acc-1",
                transactionType = TransactionTypes.INCOME,
                direction = "CREDIT",
                amountMinor = 500_000L,
                merchantOrDescription = "Transfer from Mother Account",
                transactionDate = fixedNow,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )

        val agent = AssistantToolAgent(
            transactionDao = txDao,
            creditCardDao = cardDao,
            categoryDao = catDao,
            merchantRuleDao = ruleDao,
            clockMs = { fixedNow },
        )

        val reply = agent.handlePrompt("I do self transfer from my mother account -> Self Transfer")
        assertTrue(reply.text.contains("Self Transfer"))
        assertEquals(TransactionTypes.INTERNAL_TRANSFER, txDao.getById("tx-mother-1")?.transactionType)
        assertTrue(ruleDao.getAll().any { it.merchantPattern.contains("mother") })
    }

    @Test
    fun looksUpBrandOnlineAndCategorizesMatchingTransactions() = runTest {
        val txDao = FakeTransactionDao()
        val cardDao = FakeCreditCardDao()
        val catDao = FakeCategoryDao()
        val ruleDao = FakeMerchantRuleDao()

        txDao.upsert(
            TransactionEntity(
                id = "tx-rebel-1",
                accountId = "acc-1",
                transactionType = TransactionTypes.EXPENSE,
                direction = "DEBIT",
                amountMinor = 45_000L,
                merchantOrDescription = "Rebel Foods Pvt Ltd",
                transactionDate = fixedNow,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )

        val lookupTool = MerchantWebLookupTool { url ->
            if (url.contains("duckduckgo.com")) {
                """{"Heading":"Rebel Foods","AbstractText":"Rebel Foods is an Indian online restaurant company operating cloud kitchens including Behrouz Biryani and Faasos food delivery brands."}"""
            } else {
                null
            }
        }

        val agent = AssistantToolAgent(
            transactionDao = txDao,
            creditCardDao = cardDao,
            categoryDao = catDao,
            merchantRuleDao = ruleDao,
            webLookupTool = lookupTool,
            clockMs = { fixedNow },
        )

        val reply = agent.handlePrompt("What is Rebel Foods?")
        assertTrue(reply.text.contains("Food & Dining"))
        assertEquals("cat_food", txDao.getById("tx-rebel-1")?.categoryId)
        assertTrue(ruleDao.getAll().any { it.merchantPattern == "rebel foods" && it.categoryId == "cat_food" })
    }

    @Test
    fun summarizesUpcomingCreditCardBills() = runTest {
        val txDao = FakeTransactionDao()
        val cardDao = FakeCreditCardDao()
        val catDao = FakeCategoryDao()
        val ruleDao = FakeMerchantRuleDao()

        cardDao.upsertCard(
            CreditCardEntity(
                id = "cc-1",
                issuer = "HDFC",
                nickname = "HDFC Millennia ••4321",
                maskedIdentifier = "4321",
                creditLimitMinor = 10_000_000L,
                currentOutstandingMinor = 150_000L,
                lastUpdatedAt = fixedNow,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )
        cardDao.upsertStatement(
            CardStatementEntity(
                id = "stmt-1",
                creditCardId = "cc-1",
                statementDate = fixedNow,
                statementBalanceMinor = 150_000L,
                minimumDueMinor = 7_500L,
                dueDate = fixedNow + 86_400_000L * 5,
                status = "UNPAID",
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )

        val agent = AssistantToolAgent(
            transactionDao = txDao,
            creditCardDao = cardDao,
            categoryDao = catDao,
            merchantRuleDao = ruleDao,
            clockMs = { fixedNow },
        )

        val reply = agent.handlePrompt("Show my credit card bills")
        assertTrue(reply.text.contains("HDFC Millennia"))
        assertTrue(reply.text.contains("1500"))
    }

    @Test
    fun executesAdkActionsAgainstLocalRoomDaosInRealTime() = runTest {
        val txDao = FakeTransactionDao()
        val cardDao = FakeCreditCardDao()
        val catDao = FakeCategoryDao()
        val ruleDao = FakeMerchantRuleDao()
        val accountDao = com.moneflect.app.data.FakeAccountDao()
        val budgetDao = com.moneflect.app.data.FakeBudgetDao()

        accountDao.upsert(
            com.moneflect.app.data.local.entity.AccountEntity(
                id = "acc-1",
                nickname = "Bank ••1234",
                bankOrProvider = "Auto-discovered",
                accountType = com.moneflect.app.data.local.entity.AccountTypes.BANK_SAVINGS,
                openingBalanceEffectiveAt = fixedNow,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )
        txDao.upsert(
            TransactionEntity(
                id = "tx-del-1",
                accountId = "acc-1",
                transactionType = TransactionTypes.EXPENSE,
                direction = "DEBIT",
                amountMinor = 5_000L,
                merchantOrDescription = "Duplicate Entry",
                transactionDate = fixedNow,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            ),
        )

        val adkClient = RemoteAdkAgentClient { _, _, _ ->
            RemoteAdkAgentClient.AdkHttpOutcome(
                statusCode = 200,
                body = """
                {
                  "reply": "Renamed your account, deleted the duplicate transaction, and set your Food budget.",
                  "actions": [
                    { "type": "RENAME_ACCOUNT", "accountId": "acc-1", "nickname": "HDFC Salary", "bankOrProvider": "HDFC" },
                    { "type": "DELETE_TRANSACTION", "transactionId": "tx-del-1" },
                    { "type": "UPSERT_BUDGET", "categoryId": "cat_food", "monthlyLimitMinor": 800000, "effectiveMonth": "2026-12" }
                  ]
                }
                """.trimIndent(),
            )
        }

        val agent = AssistantToolAgent(
            transactionDao = txDao,
            creditCardDao = cardDao,
            categoryDao = catDao,
            merchantRuleDao = ruleDao,
            accountDao = accountDao,
            budgetDao = budgetDao,
            remoteAdkClient = adkClient,
            adkEndpointProvider = { "https://moneflect-adk-jyojckuuea-el.a.run.app" },
            adkBearerTokenProvider = { "fake-google-id-token" },
            clockMs = { fixedNow },
        )

        val reply = agent.handlePrompt("Clean up duplicate and rename my HDFC account")
        assertTrue(reply.actionSummary?.contains("3") == true)
        assertEquals("HDFC Salary", accountDao.getById("acc-1")?.nickname)
        assertEquals(true, txDao.getById("tx-del-1")?.isDeleted)
        assertEquals(800_000L, budgetDao.getAll().firstOrNull()?.monthlyLimitMinor)
    }

    @Test
    fun createsFixedDepositFromNaturalLanguagePrompt() = runTest {
        val txDao = FakeTransactionDao()
        val cardDao = FakeCreditCardDao()
        val catDao = FakeCategoryDao()
        val ruleDao = FakeMerchantRuleDao()
        val fdDao = com.moneflect.app.data.FakeFixedDepositDao()

        val agent = AssistantToolAgent(
            transactionDao = txDao,
            creditCardDao = cardDao,
            categoryDao = catDao,
            merchantRuleDao = ruleDao,
            fixedDepositDao = fdDao,
            clockMs = { fixedNow },
        )

        val reply = agent.handlePrompt("add a fd of 10k")
        assertTrue(reply.text.contains("10000"))
        assertEquals(1_000_000L, fdDao.getAllDeposits().firstOrNull()?.principalMinor)
    }
}
