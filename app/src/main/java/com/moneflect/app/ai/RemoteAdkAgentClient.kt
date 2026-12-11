package com.moneflect.app.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

data class AdkProposedAction(
    val type: String,
    val pattern: String? = null,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val transactionType: String? = null,
    val applyToExisting: Boolean = true,
    val transactionId: String? = null,
    val merchant: String? = null,
    val notes: String? = null,
    val accountId: String? = null,
    val nickname: String? = null,
    val bankOrProvider: String? = null,
    val statementId: String? = null,
    val paidAmountMinor: Long? = null,
    val monthlyLimitMinor: Long? = null,
    val effectiveMonth: String? = null,
    val brand: String? = null,
)

data class AdkAgentResponse(
    val reply: String,
    val actions: List<AdkProposedAction>,
)

/**
 * Stateless HTTP client for the Moneflect Google ADK service (`adk_service/README.md`).
 */
class RemoteAdkAgentClient(
    private val httpPost: (url: String, body: String, bearerToken: String?) -> String? = ::defaultHttpPost,
) {
    suspend fun query(
        endpointUrl: String,
        prompt: String,
        contextJson: JsonObject,
        bearerToken: String?,
    ): AdkAgentResponse? = withContext(Dispatchers.IO) {
        val cleanUrl = endpointUrl.trim().trimEnd('/')
        if (cleanUrl.isBlank()) return@withContext null

        val payload = buildJsonObject {
            put("prompt", prompt)
            put("context", contextJson)
        }.toString()

        val raw = runCatching { httpPost("$cleanUrl/", payload, bearerToken) }.getOrNull()
            ?: return@withContext null
        parseResponse(raw)
    }

    companion object {
        const val DEFAULT_CLOUD_RUN_URL = "https://moneflect-adk-jyojckuuea-el.a.run.app"

        fun parseResponse(rawJson: String): AdkAgentResponse? {
            val root = runCatching { Json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
                ?: return null
            val reply = root["reply"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val actionsArray = root["actions"]?.jsonArray ?: JsonArray(emptyList())
            val actions = actionsArray.mapNotNull { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                val type = obj["type"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase()
                    ?: return@mapNotNull null
                AdkProposedAction(
                    type = type,
                    pattern = obj.str("pattern"),
                    categoryId = obj.str("categoryId"),
                    categoryName = obj.str("categoryName"),
                    transactionType = obj.str("transactionType"),
                    applyToExisting = obj["applyToExisting"]?.jsonPrimitive?.booleanOrNull ?: true,
                    transactionId = obj.str("transactionId"),
                    merchant = obj.str("merchant"),
                    notes = obj.str("notes"),
                    accountId = obj.str("accountId"),
                    nickname = obj.str("nickname"),
                    bankOrProvider = obj.str("bankOrProvider"),
                    statementId = obj.str("statementId"),
                    paidAmountMinor = obj["paidAmountMinor"]?.jsonPrimitive?.longOrNull,
                    monthlyLimitMinor = obj["monthlyLimitMinor"]?.jsonPrimitive?.longOrNull,
                    effectiveMonth = obj.str("effectiveMonth"),
                    brand = obj.str("brand"),
                )
            }
            if (reply.isBlank() && actions.isEmpty()) return null
            return AdkAgentResponse(reply = reply, actions = actions)
        }

        private fun JsonObject.str(key: String): String? =
            this[key]?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim()?.takeIf { it.isNotEmpty() }

        private fun defaultHttpPost(url: String, body: String, bearerToken: String?): String? {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (!bearerToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
                }
            }
            return try {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) null
                else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
