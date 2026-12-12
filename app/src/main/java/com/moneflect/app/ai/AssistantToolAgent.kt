package com.moneflect.app.ai

import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.BudgetDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AccountTypes
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.data.local.entity.BudgetEntity
import com.moneflect.app.data.local.entity.CardStatementStatuses
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.TransactionDirections
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceTypes
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.integration.part2.MerchantWebLookupTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class AssistantChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val actionSummary: String? = null,
)

/**
 * Full-ledger tool-calling assistant.
 *
 * Uses the configured Google ADK Cloud Run service when authenticated and reachable,
 * and falls back seamlessly to deterministic on-device tools. All mutations execute
 * locally against encrypted Room DAOs in real time.
 */
class AssistantToolAgent(
    private val transactionDao: TransactionDao,
    private val creditCardDao: CreditCardDao,
    private val categoryDao: CategoryDao,
    private val merchantRuleDao: MerchantRuleDao,
    private val accountDao: AccountDao? = null,
    private val budgetDao: BudgetDao? = null,
    private val fixedDepositDao: FixedDepositDao? = null,
    private val onRunFullScan: (suspend () -> String)? = null,
    private val webLookupTool: MerchantWebLookupTool = MerchantWebLookupTool(),
    private val remoteAdkClient: RemoteAdkAgentClient? = null,
    private val adkEndpointProvider: suspend () -> String = { RemoteAdkAgentClient.DEFAULT_CLOUD_RUN_URL },
    private val adkBearerTokenProvider: suspend () -> String? = { null },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun handlePrompt(prompt: String): AssistantChatMessage = withContext(Dispatchers.IO) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) {
            return@withContext AssistantChatMessage(
                isUser = false,
                text = "Ask me to edit transactions, learn a rule, set a budget, look up a brand online, or check credit card bills.",
            )
        }

        // Try remote ADK agent first when client + endpoint + Google ID token are available
        val endpoint = runCatching { adkEndpointProvider() }.getOrDefault("")
        val bearer = runCatching { adkBearerTokenProvider() }.getOrNull()
        var fallbackNote: String? = null
        if (remoteAdkClient != null && endpoint.isNotBlank()) {
            if (bearer.isNullOrBlank()) {
                fallbackNote = "Local mode (Sign in with Google to connect ADK)"
            } else {
                val snapshot = buildSanitizedContextSnapshot()
                when (
                    val adkResult = remoteAdkClient.query(
                        endpointUrl = endpoint,
                        prompt = trimmed,
                        contextJson = snapshot,
                        bearerToken = bearer,
                    )
                ) {
                    is AdkQueryResult.Success -> {
                        val appliedCount = executeAdkActions(adkResult.response.actions)
                        val summary = if (appliedCount > 0) {
                            "ADK Cloud Run • Applied $appliedCount local update${if (appliedCount == 1) "" else "s"}"
                        } else {
                            "ADK Cloud Run"
                        }
                        return@withContext AssistantChatMessage(
                            isUser = false,
                            text = adkResult.response.reply.ifBlank { "Done." },
                            actionSummary = summary,
                        )
                    }
                    is AdkQueryResult.Failure -> {
                        fallbackNote = "Local mode (${adkResult.reason})"
                    }
                }
            }
        }

        val localReply = handleLocally(trimmed)
        if (fallbackNote != null && localReply.actionSummary.isNullOrBlank()) {
            return@withContext localReply.copy(actionSummary = fallbackNote)
        }
        localReply
    }

    suspend fun hasAdkToken(): Boolean =
        !runCatching { adkBearerTokenProvider() }.getOrNull().isNullOrBlank()

    private suspend fun handleLocally(trimmed: String): AssistantChatMessage {

        val lower = trimmed.lowercase()

        // 1. Credit card bills & due dates
        if (lower.contains("bill") || lower.contains("due") || lower.contains("statement") ||
            (lower.contains("credit card") && !lower.contains("category") && !lower.contains("mark"))
        ) {
            return buildCreditCardBillsReply()
        }

        // 2. Fixed Deposit creation (e.g. "add a FD of 10k")
        if ((lower.contains("fd") || lower.contains("fixed deposit")) &&
            (lower.contains("add") || lower.contains("create") || lower.contains("new") || lower.contains("make")) &&
            fixedDepositDao != null
        ) {
            handleCreateFdPrompt(trimmed)?.let { return it }
        }

        // 3. Budget creation / update
        if (lower.contains("budget") && budgetDao != null) {
            handleBudgetPrompt(trimmed)?.let { return it }
        }

        // 3. Online brand lookup
        if (lower.startsWith("what is ") || lower.startsWith("search ") || lower.startsWith("look up ") ||
            lower.startsWith("lookup ") || lower.contains("search online") || lower.contains("who is ")
        ) {
            val brandQuery = trimmed
                .replace(Regex("(?i)^(what is|search online for|search|look up|lookup|who is)\\s+"), "")
                .trim(' ', '?', '.')
            return handleBrandLookup(brandQuery)
        }

        // 4. Self-transfer or category rule learning / transaction update
        if (lower.contains("self transfer") || lower.contains("mother") || lower.contains("father") ||
            lower.contains("mark ") || lower.contains("recategorize") || lower.contains("category") ||
            lower.contains("->") || lower.contains("=") || lower.contains("change ")
        ) {
            return handleRuleAndRecategorize(trimmed)
        }

        // 5. Correct transaction amount in natural language
        if ((lower.contains("amount") || lower.contains("value") || lower.contains("rupees") || lower.contains("rs") || lower.contains("₹") || lower.contains("fix") || lower.contains("correct")) &&
            Regex("""\d+(?:\.\d{1,2})?""").containsMatchIn(trimmed)
        ) {
            handleAmountCorrectionPrompt(trimmed)?.let { return it }
        }

        // 6. Fallback: search transactions
        val active = transactionDao.getAllActive()
        val matches = active.filter {
            it.merchantOrDescription.contains(trimmed, ignoreCase = true) ||
                (it.notes?.contains(trimmed, ignoreCase = true) == true)
        }
        if (matches.isNotEmpty()) {
            val totalMinor = matches.sumOf { it.amountMinor }
            return AssistantChatMessage(
                isUser = false,
                text = "I found ${matches.size} transactions matching \"$trimmed\" totaling ₹${formatMinor(totalMinor)}. Let me know if you'd like to recategorize them or fix an amount.",
            )
        }

        return AssistantChatMessage(
            isUser = false,
            text = "I'm not sure what you'd like to change yet—tell me which transaction, category, or card bill you want me to update.",
        )
    }

    private suspend fun buildSanitizedContextSnapshot(): JsonObject {
        val accounts = accountDao?.getAllAccounts()?.filter { !it.isArchived }.orEmpty()
        val cards = creditCardDao.getAllCards().filter { !it.isArchived }
        val bills = creditCardDao.getAllStatements()
        val fds = fixedDepositDao?.getAllDeposits().orEmpty()
        val categories = categoryDao.getAll()
        val rules = merchantRuleDao.getAll()
        val recentTxs = transactionDao.getAllActive().take(30)

        return buildJsonObject {
            put("currency", "INR")
            put("accounts", buildJsonArray {
                accounts.forEach { acc ->
                    add(buildJsonObject {
                        put("id", acc.id)
                        put("nickname", acc.nickname)
                        put("bank", acc.bankOrProvider)
                        put("balanceMinor", acc.confirmedBalanceMinor ?: acc.calculatedBalanceMinor)
                    })
                }
            })
            put("creditCards", buildJsonArray {
                cards.forEach { card ->
                    add(buildJsonObject {
                        put("id", card.id)
                        put("nickname", card.nickname)
                        put("issuer", card.issuer)
                        put("outstandingMinor", card.currentOutstandingMinor)
                    })
                }
            })
            put("upcomingBills", buildJsonArray {
                bills.take(10).forEach { stmt ->
                    add(buildJsonObject {
                        put("statementId", stmt.id)
                        put("cardId", stmt.creditCardId)
                        put("balanceMinor", stmt.statementBalanceMinor)
                        put("minDueMinor", stmt.minimumDueMinor)
                        put("paidMinor", stmt.paidAmountMinor)
                        put("dueDateEpochMs", stmt.dueDate)
                        put("status", stmt.status)
                    })
                }
            })
            put("fixedDeposits", buildJsonArray {
                fds.take(15).forEach { fd ->
                    add(buildJsonObject {
                        put("id", fd.id)
                        put("bankOrProvider", fd.bankOrProvider)
                        fd.nickname?.let { put("nickname", it) }
                        put("principalMinor", fd.principalMinor)
                        put("annualInterestRateBps", fd.annualInterestRateBps)
                        put("tenureDays", fd.tenureDays)
                    })
                }
            })
            put("categories", buildJsonArray {
                categories.forEach { cat ->
                    add(buildJsonObject {
                        put("id", cat.id)
                        put("name", cat.name)
                    })
                }
            })
            put("rules", buildJsonArray {
                rules.take(40).forEach { r ->
                    add(buildJsonObject {
                        put("pattern", r.merchantPattern)
                        put("categoryId", r.categoryId)
                        r.defaultTransactionType?.let { put("defaultTransactionType", it) }
                    })
                }
            })
            put("recentTransactions", buildJsonArray {
                recentTxs.forEach { tx ->
                    add(buildJsonObject {
                        put("id", tx.id)
                        put("merchant", tx.merchantOrDescription)
                        put("amountMinor", tx.amountMinor)
                        put("direction", tx.direction)
                        put("type", tx.transactionType)
                        tx.categoryId?.let { put("categoryId", it) }
                        put("dateEpochMs", tx.transactionDate)
                    })
                }
            })
        }
    }

    private suspend fun executeAdkActions(actions: List<AdkProposedAction>): Int {
        var applied = 0
        val now = clockMs()
        for (action in actions) {
            when (action.type) {
                "UPSERT_RULE" -> {
                    val pattern = action.pattern?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: continue
                    val cat = resolveOrCreateCategory(action.categoryId, action.categoryName)
                    val markTransfer = action.transactionType == TransactionTypes.INTERNAL_TRANSFER
                    if (action.applyToExisting) {
                        applyPatternRuleAndUpdateTransactions(pattern, cat.id, markTransfer, now)
                    } else {
                        merchantRuleDao.upsert(
                            MerchantRuleEntity(
                                id = "rule_${pattern.hashCode().toUInt()}",
                                merchantPattern = pattern,
                                categoryId = cat.id,
                                defaultTransactionType = action.transactionType,
                                isUserApproved = true,
                                priority = 10,
                                createdAt = now,
                                updatedAt = now,
                            ),
                        )
                    }
                    applied++
                }
                "UPDATE_TRANSACTION" -> {
                    val txId = action.transactionId ?: continue
                    val existing = transactionDao.getById(txId) ?: continue
                    val resolvedCatId = if (action.categoryId != null || action.categoryName != null) {
                        resolveOrCreateCategory(action.categoryId, action.categoryName).id
                    } else {
                        existing.categoryId
                    }
                    val safeAmount = action.amountMinor?.takeIf { it > 0L } ?: existing.amountMinor
                    val safeDirection = action.direction?.takeIf { it == "DEBIT" || it == "CREDIT" } ?: existing.direction
                    transactionDao.upsert(
                        existing.copy(
                            amountMinor = safeAmount,
                            direction = safeDirection,
                            categoryId = resolvedCatId,
                            transactionType = action.transactionType ?: existing.transactionType,
                            merchantOrDescription = action.merchant ?: existing.merchantOrDescription,
                            notes = action.notes ?: existing.notes,
                            categorizationState = CategorizationStates.USER_CONFIRMED,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "DELETE_TRANSACTION" -> {
                    val txId = action.transactionId ?: continue
                    transactionDao.softDelete(txId, now)
                    applied++
                }
                "RENAME_ACCOUNT" -> {
                    val accId = action.accountId ?: continue
                    val existing = accountDao?.getById(accId) ?: continue
                    accountDao.upsert(
                        existing.copy(
                            nickname = action.nickname ?: existing.nickname,
                            bankOrProvider = action.bankOrProvider ?: existing.bankOrProvider,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "MARK_BILL_PAID" -> {
                    val stmtId = action.statementId ?: continue
                    val stmt = creditCardDao.getStatementById(stmtId) ?: continue
                    val paid = action.paidAmountMinor ?: stmt.statementBalanceMinor
                    val status = if (paid >= stmt.statementBalanceMinor) CardStatementStatuses.PAID else CardStatementStatuses.PARTIALLY_PAID
                    creditCardDao.updateStatementPaymentProgress(stmtId, paid, status, now)
                    applied++
                }
                "UPSERT_BUDGET" -> {
                    val dao = budgetDao ?: continue
                    val limitMinor = action.monthlyLimitMinor ?: continue
                    val cat = resolveOrCreateCategory(action.categoryId, action.categoryName)
                    val month = action.effectiveMonth ?: currentMonthString(now)
                    val existing = dao.getAll().firstOrNull { it.categoryId == cat.id && it.effectiveMonth == month }
                    dao.upsert(
                        BudgetEntity(
                            id = existing?.id ?: "budget_${cat.id}_$month",
                            categoryId = cat.id,
                            monthlyLimitMinor = limitMinor,
                            effectiveMonth = month,
                            createdAt = existing?.createdAt ?: now,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "LOOKUP_BRAND" -> {
                    val brand = action.brand ?: continue
                    val lookup = webLookupTool.lookupBrand(brand) ?: continue
                    val cat = resolveOrCreateCategory(lookup.suggestedCategoryId, lookup.suggestedCategoryName)
                    applyPatternRuleAndUpdateTransactions(lookup.queryBrand, cat.id, false, now)
                    applied++
                }
                "CREATE_FD" -> {
                    val dao = fixedDepositDao ?: continue
                    val principal = action.principalMinor?.takeIf { it > 0L } ?: continue
                    val tenure = (action.tenureDays ?: 365).coerceAtLeast(1)
                    val rateBps = (action.annualInterestRateBps ?: 650).coerceAtLeast(0)
                    val bank = action.bankOrProvider?.takeIf { it.isNotBlank() } ?: "Fixed Deposit"
                    val maturity = now + tenure * 86_400_000L
                    val expectedMaturity = principal + (principal * rateBps * tenure) / (10_000L * 365L)
                    dao.upsert(
                        FixedDepositEntity(
                            id = "fd_${UUID.randomUUID().toString().take(8)}",
                            bankOrProvider = bank,
                            nickname = action.nickname ?: "$bank FD",
                            principalMinor = principal,
                            annualInterestRateBps = rateBps,
                            tenureDays = tenure,
                            startDate = now,
                            maturityDate = maturity,
                            expectedMaturityValueMinor = expectedMaturity,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "DELETE_FD" -> {
                    val fdId = action.fdId ?: continue
                    fixedDepositDao?.deleteById(fdId)
                    applied++
                }
                "CREATE_ACCOUNT" -> {
                    val dao = accountDao ?: continue
                    val nick = action.nickname?.takeIf { it.isNotBlank() } ?: continue
                    val bal = action.balanceMinor ?: 0L
                    dao.upsert(
                        AccountEntity(
                            id = "acc_${UUID.randomUUID().toString().take(8)}",
                            nickname = nick,
                            bankOrProvider = action.bankOrProvider ?: nick,
                            accountType = action.accountType ?: AccountTypes.BANK_SAVINGS,
                            openingBalanceEffectiveAt = now,
                            calculatedBalanceMinor = bal,
                            confirmedBalanceMinor = if (bal != 0L) bal else null,
                            balanceConfidence = if (bal != 0L) BalanceConfidenceLevel.CONFIRMED else BalanceConfidenceLevel.ESTIMATED,
                            balanceSource = "AI_ASSISTANT",
                            lastSyncedAt = now,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "ARCHIVE_ACCOUNT" -> {
                    val accId = action.accountId ?: continue
                    accountDao?.setArchived(accId, true, now)
                    applied++
                }
                "CREATE_CREDIT_CARD" -> {
                    val nick = action.nickname?.takeIf { it.isNotBlank() } ?: action.issuer ?: continue
                    val issuer = action.issuer ?: nick
                    creditCardDao.upsertCard(
                        CreditCardEntity(
                            id = "cc_${UUID.randomUUID().toString().take(8)}",
                            issuer = issuer,
                            nickname = nick,
                            creditLimitMinor = action.creditLimitMinor ?: 0L,
                            currentOutstandingMinor = action.outstandingMinor ?: 0L,
                            balanceConfidence = BalanceConfidenceLevel.ESTIMATED,
                            lastUpdatedAt = now,
                            isArchived = false,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "CREATE_TRANSACTION" -> {
                    val merchant = action.merchant?.takeIf { it.isNotBlank() } ?: continue
                    val amount = action.amountMinor?.takeIf { it > 0L } ?: continue
                    val accountId = action.accountId ?: accountDao?.getAllAccounts()?.firstOrNull { !it.isArchived }?.id ?: run {
                        val fallbackId = "acc_auto_primary"
                        accountDao?.upsert(
                            AccountEntity(
                                id = fallbackId,
                                nickname = "Primary Bank",
                                bankOrProvider = "Auto-discovered",
                                accountType = AccountTypes.BANK_SAVINGS,
                                openingBalanceEffectiveAt = now,
                                createdAt = now,
                                updatedAt = now,
                            ),
                        )
                        fallbackId
                    }
                    val cat = if (action.categoryId != null || action.categoryName != null) {
                        resolveOrCreateCategory(action.categoryId, action.categoryName)
                    } else null
                    val direction = action.direction?.takeIf { it == TransactionDirections.DEBIT || it == TransactionDirections.CREDIT }
                        ?: TransactionDirections.DEBIT
                    val txType = action.transactionType ?: if (direction == TransactionDirections.CREDIT) TransactionTypes.INCOME else TransactionTypes.EXPENSE
                    transactionDao.upsert(
                        TransactionEntity(
                            id = "tx_${UUID.randomUUID().toString().take(8)}",
                            amountMinor = amount,
                            direction = direction,
                            transactionType = txType,
                            merchantOrDescription = merchant,
                            categoryId = cat?.id,
                            accountId = accountId,
                            transactionDate = now,
                            sourceType = TransactionSourceTypes.MANUAL,
                            categorizationState = CategorizationStates.USER_CONFIRMED,
                            notes = action.notes,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    applied++
                }
                "RUN_FULL_SCAN" -> {
                    onRunFullScan?.invoke()
                    applied++
                }
            }
        }
        return applied
    }

    private suspend fun handleCreateFdPrompt(prompt: String): AssistantChatMessage? {
        val dao = fixedDepositDao ?: return null
        val match = Regex("""(\d+(?:\.\d+)?)\s*(k|lakh|lac|m)?\b""", RegexOption.IGNORE_CASE).find(prompt) ?: return null
        val base = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].lowercase()) {
            "k" -> 1_000.0
            "lakh", "lac" -> 100_000.0
            "m" -> 1_000_000.0
            else -> 1.0
        }
        val principalMinor = (base * multiplier * 100.0).toLong()
        if (principalMinor <= 0L) return null

        val now = clockMs()
        val expectedMaturity = principalMinor + (principalMinor * 650L * 365L) / (10_000L * 365L)
        dao.upsert(
            FixedDepositEntity(
                id = "fd_${UUID.randomUUID().toString().take(8)}",
                bankOrProvider = "Fixed Deposit",
                nickname = "FD ₹${formatMinor(principalMinor)}",
                principalMinor = principalMinor,
                annualInterestRateBps = 650,
                tenureDays = 365,
                startDate = now,
                maturityDate = now + 365L * 86_400_000L,
                expectedMaturityValueMinor = expectedMaturity,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return AssistantChatMessage(
            isUser = false,
            text = "Done! Added a Fixed Deposit of ₹${formatMinor(principalMinor)} (6.5% p.a., 1 year).",
            actionSummary = "Created FD: ₹${formatMinor(principalMinor)}",
        )
    }

    private suspend fun handleAmountCorrectionPrompt(prompt: String): AssistantChatMessage? {
        val amountMatch = Regex("""(\d+(?:\.\d{1,2})?)""").findAll(prompt).lastOrNull() ?: return null
        val major = amountMatch.groupValues[1].toDoubleOrNull() ?: return null
        val newAmountMinor = (major * 100).toLong()
        if (newAmountMinor <= 0L) return null

        val active = transactionDao.getAllActive()
        if (active.isEmpty()) return null
        val target = active.firstOrNull { tx ->
            val token = tx.merchantOrDescription.trim().split(" ").firstOrNull().orEmpty()
            token.length >= 3 && prompt.contains(token, ignoreCase = true)
        } ?: active.first()

        val now = clockMs()
        transactionDao.upsert(
            target.copy(
                amountMinor = newAmountMinor,
                categorizationState = CategorizationStates.USER_CONFIRMED,
                updatedAt = now,
            ),
        )
        return AssistantChatMessage(
            isUser = false,
            text = "Done! Updated ${target.merchantOrDescription} to ₹${formatMinor(newAmountMinor)}.",
            actionSummary = "Updated ${target.merchantOrDescription} -> ₹${formatMinor(newAmountMinor)}",
        )
    }

    private suspend fun handleBudgetPrompt(prompt: String): AssistantChatMessage? {
        val dao = budgetDao ?: return null
        val amountMatch = Regex("""(\d+(?:\.\d{1,2})?)""").find(prompt) ?: return null
        val major = amountMatch.groupValues[1].toDoubleOrNull() ?: return null
        val limitMinor = (major * 100).toLong()
        if (limitMinor <= 0L) return null

        val categories = categoryDao.getAll()
        val matchedCategory = categories.firstOrNull { prompt.contains(it.name, ignoreCase = true) }
            ?: categories.firstOrNull {
                val firstWord = it.name.substringBefore(" ").lowercase()
                firstWord.length >= 3 && prompt.contains(firstWord, ignoreCase = true)
            }
            ?: ensureCategory("cat_food", "Food & Dining")

        val now = clockMs()
        val month = currentMonthString(now)
        val existing = dao.getAll().firstOrNull { it.categoryId == matchedCategory.id && it.effectiveMonth == month }
        dao.upsert(
            BudgetEntity(
                id = existing?.id ?: "budget_${matchedCategory.id}_$month",
                categoryId = matchedCategory.id,
                monthlyLimitMinor = limitMinor,
                effectiveMonth = month,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
        return AssistantChatMessage(
            isUser = false,
            text = "Set ${matchedCategory.name} budget for $month to ₹${formatMinor(limitMinor)}.",
            actionSummary = "Saved budget: ${matchedCategory.name} = ₹${formatMinor(limitMinor)}",
        )
    }

    private suspend fun buildCreditCardBillsReply(): AssistantChatMessage {
        val cards = creditCardDao.getAllCards().filter { !it.isArchived }
        val statements = creditCardDao.getAllStatements()
        if (cards.isEmpty() && statements.isEmpty()) {
            return AssistantChatMessage(
                isUser = false,
                text = "No credit cards or bills are tracked yet. Run a phone/email scan or import a card statement.",
            )
        }

        val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.US)
        val lines = mutableListOf<String>()
        val unpaid = statements.filter { it.status != "PAID" }
        if (unpaid.isNotEmpty()) {
            lines.add("Upcoming Credit Card Bills:")
            for (stmt in unpaid.take(6)) {
                val cardName = cards.firstOrNull { it.id == stmt.creditCardId }?.nickname ?: "Card"
                val remaining = (stmt.statementBalanceMinor - stmt.paidAmountMinor).coerceAtLeast(0L)
                lines.add("• $cardName: ₹${formatMinor(remaining)} due by ${dateFormat.format(Date(stmt.dueDate))} (min ₹${formatMinor(stmt.minimumDueMinor)})")
            }
        } else {
            lines.add("Current Credit Card Balances:")
            for (card in cards) {
                lines.add("• ${card.nickname}: ₹${formatMinor(card.currentOutstandingMinor)} outstanding")
            }
        }

        return AssistantChatMessage(
            isUser = false,
            text = lines.joinToString("\n"),
            actionSummary = "Checked ${cards.size} cards & ${statements.size} statements",
        )
    }

    private suspend fun handleBrandLookup(brandQuery: String): AssistantChatMessage {
        if (brandQuery.isBlank()) {
            return AssistantChatMessage(
                isUser = false,
                text = "Please include the merchant or brand name to look up.",
            )
        }
        val lookup = webLookupTool.lookupBrand(brandQuery)
            ?: return AssistantChatMessage(
                isUser = false,
                text = "Could not find online details for \"$brandQuery\". You can still tell me which category to assign.",
            )

        val category = ensureCategory(lookup.suggestedCategoryId, lookup.suggestedCategoryName)
        val updatedCount = applyPatternRuleAndUpdateTransactions(
            pattern = lookup.queryBrand,
            categoryId = category.id,
            markAsSelfTransfer = false,
        )

        return AssistantChatMessage(
            isUser = false,
            text = "${lookup.title} (${lookup.sourceLabel}): ${lookup.summary.take(180)}\n\nCategorized as ${category.name} and saved a learned rule.",
            actionSummary = "Learned \"${lookup.queryBrand}\" -> ${category.name} ($updatedCount updated)",
        )
    }

    private suspend fun handleRuleAndRecategorize(prompt: String): AssistantChatMessage {
        val now = clockMs()
        val lower = prompt.lowercase()
        val isSelfTransfer = lower.contains("self transfer") || lower.contains("self-transfer")

        val pattern = extractPattern(prompt)
        if (pattern.isBlank()) {
            return AssistantChatMessage(
                isUser = false,
                text = "Tell me which merchant or account keyword to match, for example: \"Mark mother account as Self Transfer\".",
            )
        }

        val category = if (isSelfTransfer) {
            ensureCategory("cat_self_transfer", "Self Transfer")
        } else {
            val targetCatName = extractTargetCategory(prompt)
            resolveOrCreateCategory(null, targetCatName)
        }

        val updatedCount = applyPatternRuleAndUpdateTransactions(
            pattern = pattern,
            categoryId = category.id,
            markAsSelfTransfer = isSelfTransfer,
            now = now,
        )

        return AssistantChatMessage(
            isUser = false,
            text = "Got it. I saved a rule for \"$pattern\" -> ${category.name} and updated $updatedCount matching transactions. Future alerts matching \"$pattern\" will apply this automatically.",
            actionSummary = "Saved rule \"$pattern\" -> ${category.name} ($updatedCount updated)",
        )
    }

    private suspend fun applyPatternRuleAndUpdateTransactions(
        pattern: String,
        categoryId: String,
        markAsSelfTransfer: Boolean,
        now: Long = clockMs(),
    ): Int {
        val normalized = pattern.trim().lowercase()
        merchantRuleDao.upsert(
            MerchantRuleEntity(
                id = "rule_${normalized.hashCode().toUInt()}",
                merchantPattern = normalized,
                categoryId = categoryId,
                defaultTransactionType = if (markAsSelfTransfer) TransactionTypes.INTERNAL_TRANSFER else null,
                isUserApproved = true,
                priority = 10,
                createdAt = now,
                updatedAt = now,
            ),
        )

        var updated = 0
        for (tx in transactionDao.getAllActive()) {
            val haystack = "${tx.merchantOrDescription} ${tx.notes.orEmpty()}"
            if (haystack.contains(normalized, ignoreCase = true)) {
                val nextType = if (markAsSelfTransfer) TransactionTypes.INTERNAL_TRANSFER else tx.transactionType
                transactionDao.upsert(
                    tx.copy(
                        categoryId = categoryId,
                        transactionType = nextType,
                        categorizationState = CategorizationStates.USER_CONFIRMED,
                        updatedAt = now,
                    ),
                )
                updated++
            }
        }
        return updated
    }

    private suspend fun resolveOrCreateCategory(id: String?, name: String?): CategoryEntity {
        val all = categoryDao.getAll()
        if (!id.isNullOrBlank()) {
            all.firstOrNull { it.id == id }?.let { return it }
        }
        val cleanName = name?.trim()?.takeIf { it.isNotBlank() } ?: "Other"
        all.firstOrNull {
            it.name.equals(cleanName, ignoreCase = true) || it.name.contains(cleanName, ignoreCase = true)
        }?.let { return it }

        val targetId = id?.takeIf { it.isNotBlank() }
            ?: "cat_${cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')}"
        return ensureCategory(targetId, cleanName.replaceFirstChar { it.uppercase() })
    }

    private suspend fun ensureCategory(id: String, name: String): CategoryEntity {
        val existing = categoryDao.getAll().firstOrNull {
            it.id == id || it.name.equals(name, ignoreCase = true)
        }
        if (existing != null) return existing

        val now = clockMs()
        val created = CategoryEntity(
            id = id,
            name = name,
            iconKey = "swap_horiz",
            colorHex = "#607D8B",
            isSystem = false,
            sortOrder = 99,
            createdAt = now,
        )
        categoryDao.upsert(created)
        return created
    }

    private fun extractPattern(prompt: String): String {
        val arrowMatch = Regex("""(?i)(?:from\s+|for\s+|mark\s+|change\s+)?([a-z0-9\s.'-]+?)\s*(?:->|=|as\s+|to\s+)""").find(prompt)
        if (arrowMatch != null) {
            val raw = arrowMatch.groupValues[1]
                .replace(Regex("""(?i)\b(i do|self transfer|from|my|account|category|mark|as)\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (raw.isNotBlank()) return raw
        }
        if (prompt.contains("mother", ignoreCase = true)) return "mother"
        if (prompt.contains("father", ignoreCase = true)) return "father"
        return prompt.split(" ").lastOrNull { it.length >= 3 }.orEmpty()
    }

    private fun extractTargetCategory(prompt: String): String {
        val afterArrow = prompt.substringAfter("->", "")
            .ifBlank { prompt.substringAfter("=", "") }
            .ifBlank { prompt.substringAfter(" as ", "") }
            .ifBlank { prompt.substringAfter(" to ", "") }
            .trim()
        return afterArrow.ifBlank { "Other" }
    }

    private fun currentMonthString(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM", Locale.US).format(Date(epochMs))

    private fun formatMinor(minor: Long): String {
        val major = minor / 100
        val frac = kotlin.math.abs(minor % 100)
        return if (frac == 0L) major.toString() else "$major.${frac.toString().padStart(2, '0')}"
    }
}
