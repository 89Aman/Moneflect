package com.moneflect.app.ai

import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.CategorizationStates
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.TransactionTypes
import com.moneflect.app.integration.part2.MerchantWebLookupTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * Tool-calling assistant that edits transactions, learns persistent merchant rules,
 * queries credit card bills, and looks up unknown brands online.
 */
class AssistantToolAgent(
    private val transactionDao: TransactionDao,
    private val creditCardDao: CreditCardDao,
    private val categoryDao: CategoryDao,
    private val merchantRuleDao: MerchantRuleDao,
    private val webLookupTool: MerchantWebLookupTool = MerchantWebLookupTool(),
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun handlePrompt(prompt: String): AssistantChatMessage = withContext(Dispatchers.IO) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) {
            return@withContext AssistantChatMessage(
                isUser = false,
                text = "Ask me to recategorize a transaction, learn a rule, look up a brand online, or check your credit card bills.",
            )
        }

        val lower = trimmed.lowercase()

        // 1. Credit card bills & due dates
        if (lower.contains("bill") || lower.contains("due") || lower.contains("statement") ||
            (lower.contains("credit card") && !lower.contains("category") && !lower.contains("mark"))
        ) {
            return@withContext buildCreditCardBillsReply()
        }

        // 2. Online brand lookup
        if (lower.startsWith("what is ") || lower.startsWith("search ") || lower.startsWith("look up ") ||
            lower.startsWith("lookup ") || lower.contains("search online") || lower.contains("who is ")
        ) {
            val brandQuery = trimmed
                .replace(Regex("(?i)^(what is|search online for|search|look up|lookup|who is)\\s+"), "")
                .trim(' ', '?', '.')
            return@withContext handleBrandLookup(brandQuery)
        }

        // 3. Self-transfer or category rule learning / transaction update
        if (lower.contains("self transfer") || lower.contains("mother") || lower.contains("father") ||
            lower.contains("mark ") || lower.contains("recategorize") || lower.contains("category") ||
            lower.contains("->") || lower.contains("=") || lower.contains("change ")
        ) {
            return@withContext handleRuleAndRecategorize(trimmed)
        }

        // 4. Fallback: search transactions or look up brand
        val active = transactionDao.getAllActive()
        val matches = active.filter {
            it.merchantOrDescription.contains(trimmed, ignoreCase = true) ||
                (it.notes?.contains(trimmed, ignoreCase = true) == true)
        }
        if (matches.isNotEmpty()) {
            val totalMinor = matches.sumOf { it.amountMinor }
            return@withContext AssistantChatMessage(
                isUser = false,
                text = "Found ${matches.size} transactions matching \"$trimmed\" totaling ₹${formatMinor(totalMinor)}. You can tell me a category to recategorize and learn a rule.",
            )
        }

        AssistantChatMessage(
            isUser = false,
            text = "Try:\n• \"Self transfer from my mother account -> Self Transfer\"\n• \"What is Rebel Foods?\"\n• \"Show my credit card bills\"",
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
            val allCats = categoryDao.getAll()
            allCats.firstOrNull { it.name.equals(targetCatName, ignoreCase = true) || it.name.contains(targetCatName, ignoreCase = true) }
                ?: ensureCategory(
                    id = "cat_${targetCatName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')}",
                    name = targetCatName.replaceFirstChar { it.uppercase() },
                )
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

    private fun formatMinor(minor: Long): String {
        val major = minor / 100
        val frac = kotlin.math.abs(minor % 100)
        return if (frac == 0L) major.toString() else "$major.${frac.toString().padStart(2, '0')}"
    }
}
