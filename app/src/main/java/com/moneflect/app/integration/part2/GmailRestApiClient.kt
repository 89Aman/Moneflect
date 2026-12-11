package com.moneflect.app.integration.part2

import com.moneflect.part2.connectors.gmail.GmailApiClient
import com.moneflect.part2.connectors.gmail.GmailMessage
import com.moneflect.part2.connectors.gmail.GmailPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Gmail REST API v1 client backed by [HttpURLConnection].
 *
 * Uses the `gmail.readonly` OAuth access token supplied after user sign-in in Settings.
 */
class GmailRestApiClient(
    private val maxResultsPerPage: Int = DEFAULT_MAX_RESULTS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : GmailApiClient {

    @Volatile
    var accessToken: String? = null

    override suspend fun fetchMessages(
        query: String,
        syncCursor: String?,
        oauthScope: String,
    ): GmailPage = withContext(Dispatchers.IO) {
        val token = accessToken?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Connect Gmail in Settings to sync bank emails.")

        val pageToken = syncCursor
            ?.takeIf { it.startsWith(PAGE_CURSOR_PREFIX) }
            ?.removePrefix(PAGE_CURSOR_PREFIX)
            ?.takeIf { it.isNotBlank() }

        val listUrl = buildString {
            append(GMAIL_MESSAGES_ENDPOINT)
            append("?maxResults=")
            append(maxResultsPerPage)
            if (query.isNotBlank()) {
                append("&q=")
                append(URLEncoder.encode(query, StandardCharsets.UTF_8.name()))
            }
            if (pageToken != null) {
                append("&pageToken=")
                append(URLEncoder.encode(pageToken, StandardCharsets.UTF_8.name()))
            }
        }

        val listJson = JSONObject(getJson(listUrl, token))
        val messageRefs = listJson.optJSONArray("messages")
        val nextPageToken = listJson.optString("nextPageToken", "").takeIf { it.isNotBlank() }

        if (messageRefs == null || messageRefs.length() == 0) {
            return@withContext GmailPage(
                messages = emptyList(),
                nextSyncCursor = nextPageToken?.let { "$PAGE_CURSOR_PREFIX$it" },
            )
        }

        val messages = ArrayList<GmailMessage>(messageRefs.length())
        for (i in 0 until messageRefs.length()) {
            val ref = messageRefs.optJSONObject(i) ?: continue
            val id = ref.optString("id", "").takeIf { it.isNotBlank() } ?: continue
            val detailUrl = "$GMAIL_MESSAGES_ENDPOINT/${URLEncoder.encode(id, StandardCharsets.UTF_8.name())}?format=full"
            val detailJson = JSONObject(getJson(detailUrl, token))
            parseMessage(detailJson)?.let { messages.add(it) }
        }

        GmailPage(
            messages = messages,
            nextSyncCursor = nextPageToken?.let { "$PAGE_CURSOR_PREFIX$it" },
        )
    }

    private fun getJson(url: String, token: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code == 401 || code == 403) {
                throw IllegalStateException("Gmail authorization expired. Reconnect Gmail in Settings.")
            }
            if (code >= 400) {
                throw IOException("Gmail API request failed (HTTP $code)")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseMessage(json: JSONObject): GmailMessage? {
        val messageId = json.optString("id", "").takeIf { it.isNotBlank() } ?: return null
        val threadId = json.optString("threadId", "").takeIf { it.isNotBlank() }
        val historyId = json.optString("historyId", "").takeIf { it.isNotBlank() }
        val internalDate = json.optString("internalDate", "").toLongOrNull() ?: clockMs()
        val snippet = json.optString("snippet", "")

        val payload = json.optJSONObject("payload")
        val headers = extractHeaders(payload)
        val fromAddress = headers["from"]?.takeIf { it.isNotBlank() } ?: "unknown@gmail.com"
        val subject = headers["subject"].orEmpty()
        val bodyText = extractBodyText(payload)?.takeIf { it.isNotBlank() } ?: snippet

        return GmailMessage(
            messageId = messageId,
            threadId = threadId,
            fromAddress = fromAddress,
            subject = subject,
            bodyText = bodyText,
            internalDateEpochMillis = internalDate,
            historyId = historyId,
        )
    }

    private fun extractHeaders(payload: JSONObject?): Map<String, String> {
        val headersArray = payload?.optJSONArray("headers") ?: return emptyMap()
        val result = HashMap<String, String>(headersArray.length())
        for (i in 0 until headersArray.length()) {
            val header = headersArray.optJSONObject(i) ?: continue
            val name = header.optString("name", "").trim().lowercase()
            val value = header.optString("value", "").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) {
                result[name] = value
            }
        }
        return result
    }

    private fun extractBodyText(payload: JSONObject?): String? {
        if (payload == null) return null
        val plain = findMimePartText(payload, "text/plain")
        if (!plain.isNullOrBlank()) return plain

        val html = findMimePartText(payload, "text/html")
        if (!html.isNullOrBlank()) {
            return html.replace(HTML_TAG_REGEX, " ").replace(WHITESPACE_REGEX, " ").trim()
        }

        val directData = payload.optJSONObject("body")?.optString("data", "")
        if (!directData.isNullOrBlank()) {
            return decodeBase64Url(directData)
        }
        return null
    }

    private fun findMimePartText(part: JSONObject, targetMimeType: String): String? {
        val mimeType = part.optString("mimeType", "").lowercase()
        if (mimeType == targetMimeType) {
            val data = part.optJSONObject("body")?.optString("data", "")
            if (!data.isNullOrBlank()) {
                return decodeBase64Url(data)
            }
        }
        val parts = part.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            val child = parts.optJSONObject(i) ?: continue
            val found = findMimePartText(child, targetMimeType)
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    private fun decodeBase64Url(encoded: String): String? = runCatching {
        val bytes = Base64.getUrlDecoder().decode(encoded.trim())
        String(bytes, Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val GMAIL_MESSAGES_ENDPOINT =
            "https://gmail.googleapis.com/gmail/v1/users/me/messages"
        private const val PAGE_CURSOR_PREFIX = "page:"
        private const val DEFAULT_MAX_RESULTS = 50
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
