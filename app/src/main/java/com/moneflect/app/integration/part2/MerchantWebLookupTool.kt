package com.moneflect.app.integration.part2

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

data class MerchantLookupResult(
    val queryBrand: String,
    val title: String,
    val summary: String,
    val suggestedCategoryId: String,
    val suggestedCategoryName: String,
    val sourceLabel: String,
)

/**
 * Privacy-safe online brand lookup tool.
 *
 * Strips UPI handles, card digits, and reference IDs before querying public DuckDuckGo / Wikipedia
 * endpoints so amounts, accounts, and personal data never leave the device.
 */
class MerchantWebLookupTool(
    private val httpGet: (String) -> String? = ::defaultHttpGet,
) {
    private val cache = ConcurrentHashMap<String, MerchantLookupResult>()

    suspend fun lookupBrand(rawMerchant: String): MerchantLookupResult? = withContext(Dispatchers.IO) {
        val brand = sanitizeBrandName(rawMerchant)
        if (brand.length < 2) return@withContext null

        cache[brand.lowercase()]?.let { return@withContext it }

        val result = queryDuckDuckGo(brand) ?: queryWikipedia(brand) ?: return@withContext null
        cache[brand.lowercase()] = result
        result
    }

    private fun queryDuckDuckGo(brand: String): MerchantLookupResult? {
        val encoded = URLEncoder.encode(brand, StandardCharsets.UTF_8.name())
        val body = runCatching {
            httpGet("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
        }.getOrNull() ?: return null

        val json = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val heading = json["Heading"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { brand }
        val abstractText = json["AbstractText"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val relatedText = json["RelatedTopics"]?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("Text")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.trim()
            .orEmpty()
        val summary = abstractText.ifBlank { relatedText }
        if (summary.isBlank()) return null

        val (catId, catName) = inferCategoryFromText("$heading $summary $brand")
        return MerchantLookupResult(
            queryBrand = brand,
            title = heading,
            summary = summary,
            suggestedCategoryId = catId,
            suggestedCategoryName = catName,
            sourceLabel = "DuckDuckGo",
        )
    }

    private fun queryWikipedia(brand: String): MerchantLookupResult? {
        val slug = URLEncoder.encode(brand.replace(" ", "_"), StandardCharsets.UTF_8.name())
        val body = runCatching {
            httpGet("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
        }.getOrNull() ?: return null

        val json = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val title = json["title"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { brand }
        val extract = json["extract"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        if (extract.isBlank()) return null

        val (catId, catName) = inferCategoryFromText("$title $extract $brand")
        return MerchantLookupResult(
            queryBrand = brand,
            title = title,
            summary = extract,
            suggestedCategoryId = catId,
            suggestedCategoryName = catName,
            sourceLabel = "Wikipedia",
        )
    }

    companion object {
        private val upiOrRefRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+|\b\d{4,}\b|[*#/_-]+""")
        private val whitespaceRegex = Regex("""\s+""")

        fun sanitizeBrandName(raw: String): String =
            raw.replace(upiOrRefRegex, " ")
                .replace(whitespaceRegex, " ")
                .trim()
                .take(48)

        fun inferCategoryFromText(text: String): Pair<String, String> {
            val lower = text.lowercase()
            return when {
                containsAny(lower, "food", "restaurant", "biryani", "kitchen", "bakery", "cafe", "coffee", "pizza", "burger", "dining", "zomato", "swiggy", "rebel foods") ->
                    "cat_food" to "Food & Dining"
                containsAny(lower, "grocery", "supermarket", "mart", "blinkit", "zepto", "instamart", "bigbasket", "dairy") ->
                    "cat_groceries" to "Groceries"
                containsAny(lower, "airline", "flight", "railway", "irctc", "uber", "ola", "cab", "taxi", "metro", "fuel", "petrol", "hotel", "travel") ->
                    "cat_travel" to "Travel & Transport"
                containsAny(lower, "pharmacy", "medicine", "hospital", "clinic", "diagnostic", "health", "medical", "apollo", "pharmeasy") ->
                    "cat_health" to "Health"
                containsAny(lower, "streaming", "cinema", "movie", "music", "spotify", "netflix", "hotstar", "prime video", "gaming") ->
                    "cat_entertainment" to "Entertainment"
                containsAny(lower, "electricity", "water", "gas", "broadband", "telecom", "recharge", "mobile", "utility", "bill") ->
                    "cat_bills" to "Bills & Utilities"
                containsAny(lower, "e-commerce", "ecommerce", "retail", "apparel", "fashion", "electronics", "marketplace", "amazon", "flipkart", "myntra") ->
                    "cat_shopping" to "Shopping"
                else -> "cat_uncategorized" to "Uncategorized"
            }
        }

        private fun containsAny(haystack: String, vararg needles: String): Boolean =
            needles.any { haystack.contains(it) }

        private fun defaultHttpGet(url: String): String? {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Moneflect/0.2.2 (Android)")
            }
            return try {
                if (conn.responseCode !in 200..299) null
                else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
