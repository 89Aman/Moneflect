package com.moneflect.ota

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.coroutineContext

/**
 * Source of the latest [OtaReleaseManifest] for self-hosted/personal builds.
 */
interface OtaManifestSource {
    suspend fun fetchLatestManifest(): OtaReleaseManifest
}

/**
 * Low-level HTTPS text fetcher abstraction for manifest endpoints (injectable for testing).
 */
fun interface HttpsTextFetcher {
    suspend fun fetchText(httpsUrl: String, headers: Map<String, String>): String
}

/**
 * HTTPS-only [HttpURLConnection] text fetcher with redirect validation and response size cap.
 */
class HttpUrlConnectionTextFetcher(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val maxRedirects: Int = DEFAULT_MAX_REDIRECTS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : HttpsTextFetcher {

    override suspend fun fetchText(httpsUrl: String, headers: Map<String, String>): String {
        if (!OtaVersionPolicy.isValidHttpsUrl(httpsUrl)) {
            throw OtaValidationException("Manifest URL must be a valid HTTPS URL")
        }

        return withContext(ioDispatcher) {
            var currentUrl = httpsUrl
            var redirects = 0

            while (true) {
                coroutineContext.ensureActive()
                val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    setRequestProperty("Accept", "application/json")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }

                try {
                    val code = connection.responseCode
                    if (code in REDIRECT_CODES) {
                        val location = connection.getHeaderField("Location")
                            ?: throw OtaDownloadException("Redirect response $code missing Location header")
                        if (++redirects > maxRedirects) {
                            throw OtaDownloadException("Too many HTTP redirects while fetching manifest")
                        }
                        val resolved = URI(currentUrl).resolve(location).toString()
                        if (!OtaVersionPolicy.isValidHttpsUrl(resolved)) {
                            throw OtaValidationException("Redirect to non-HTTPS URL rejected")
                        }
                        currentUrl = resolved
                        continue
                    }

                    if (code != HttpURLConnection.HTTP_OK) {
                        throw OtaDownloadException("Manifest request failed with HTTP $code")
                    }

                    val contentLength = connection.contentLengthLong
                    if (contentLength > maxResponseBytes) {
                        throw OtaDownloadException("Manifest response exceeds $maxResponseBytes byte limit")
                    }

                    val output = ByteArrayOutputStream()
                    connection.inputStream.buffered().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > maxResponseBytes) {
                                throw OtaDownloadException("Manifest response exceeded $maxResponseBytes byte limit")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                    return@withContext output.toString(Charsets.UTF_8.name())
                } catch (e: IOException) {
                    throw OtaDownloadException("Network error while fetching OTA manifest", e)
                } finally {
                    connection.disconnect()
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 15_000
        const val DEFAULT_READ_TIMEOUT_MS = 20_000
        const val DEFAULT_MAX_RESPONSE_BYTES = 1024 * 1024 // 1 MiB
        const val DEFAULT_MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

internal val DefaultOtaJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

/**
 * Fetches a self-hosted JSON [OtaReleaseManifest] over HTTPS.
 */
class HttpsJsonManifestSource(
    private val manifestUrl: String,
    private val headers: Map<String, String> = emptyMap(),
    private val fetcher: HttpsTextFetcher = HttpUrlConnectionTextFetcher(),
    private val json: Json = DefaultOtaJson,
) : OtaManifestSource {

    init {
        require(OtaVersionPolicy.isValidHttpsUrl(manifestUrl)) {
            "manifestUrl must be a valid HTTPS URL"
        }
    }

    override suspend fun fetchLatestManifest(): OtaReleaseManifest {
        val rawJson = fetcher.fetchText(manifestUrl, headers)
        return try {
            json.decodeFromString(OtaReleaseManifest.serializer(), rawJson)
        } catch (e: Exception) {
            throw OtaValidationException("Failed to parse OTA release manifest JSON", e)
        }
    }
}

/**
 * Fetches and parses a GitHub Release JSON (e.g. from `/repos/{owner}/{repo}/releases/latest`)
 * containing an `.apk` asset and checksum/version metadata for personal/private builds.
 *
 * Supported metadata extraction:
 * - APK URL & size: first asset ending with [assetNameSuffix] (default `.apk`)
 * - SHA-256: asset `digest` (`sha256:<hex>`) OR `sha256:` / `sha256Checksum:` line in release body
 * - versionCode: `versionCode:` line in release body OR `+NNN` suffix in `tag_name` (e.g. `v1.4.0+14`)
 * - minAndroidSdk: `minAndroidSdk:` line in release body (default 26)
 * - mandatory: `mandatory:` line in release body (default false)
 * - signatureBase64: `signatureBase64:` or `signature:` line in release body (optional)
 */
class GitHubReleasesManifestSource(
    owner: String,
    repo: String,
    private val authToken: String? = null,
    private val assetNameSuffix: String = ".apk",
    private val fetcher: HttpsTextFetcher = HttpUrlConnectionTextFetcher(),
    private val json: Json = DefaultOtaJson,
    private val releaseApiUrl: String = "https://api.github.com/repos/$owner/$repo/releases/latest",
) : OtaManifestSource {

    init {
        require(owner.isNotBlank()) { "GitHub owner must not be blank" }
        require(repo.isNotBlank()) { "GitHub repo must not be blank" }
        require(OtaVersionPolicy.isValidHttpsUrl(releaseApiUrl)) {
            "releaseApiUrl must be a valid HTTPS URL"
        }
    }

    override suspend fun fetchLatestManifest(): OtaReleaseManifest {
        val headers = buildMap {
            put("Accept", "application/vnd.github+json")
            put("X-GitHub-Api-Version", "2022-11-28")
            if (!authToken.isNullOrBlank()) {
                put("Authorization", "Bearer $authToken")
            }
        }
        val rawJson = fetcher.fetchText(releaseApiUrl, headers)
        return parseReleaseJson(rawJson)
    }

    /**
     * Parses a GitHub Release JSON payload into an [OtaReleaseManifest].
     */
    fun parseReleaseJson(releaseJson: String): OtaReleaseManifest {
        val release = try {
            json.decodeFromString(GitHubReleaseDto.serializer(), releaseJson)
        } catch (e: Exception) {
            throw OtaValidationException("Failed to parse GitHub Release JSON", e)
        }

        val apkAsset = release.assets.firstOrNull { asset ->
            asset.name.endsWith(assetNameSuffix, ignoreCase = true)
        } ?: throw OtaValidationException("GitHub release '${release.tagName}' does not contain an '$assetNameSuffix' asset")

        val body = release.body.orEmpty()
        val metadata = parseBodyMetadata(body)

        val versionName = release.tagName
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+")
            .ifBlank { release.tagName }

        val versionCode = metadata["versioncode"]?.toIntOrNull()
            ?: parseVersionCodeFromTag(release.tagName)
            ?: throw OtaValidationException("GitHub release '${release.tagName}' is missing versionCode metadata")

        val sha256FromDigest = apkAsset.digest
            ?.trim()
            ?.removePrefix("sha256:")
            ?.removePrefix("SHA256:")
            ?.takeIf { it.isNotBlank() }

        val sha256Checksum = sha256FromDigest
            ?: metadata["sha256"]
            ?: metadata["sha256checksum"]
            ?: throw OtaValidationException("GitHub release '${release.tagName}' is missing SHA-256 checksum metadata")

        val minAndroidSdk = metadata["minandroidsdk"]?.toIntOrNull() ?: DEFAULT_MIN_ANDROID_SDK
        val mandatory = metadata["mandatory"]?.equals("true", ignoreCase = true) ?: false
        val signatureBase64 = metadata["signaturebase64"] ?: metadata["signature"]

        val publishedAtEpochMs = release.publishedAt?.let { timestamp ->
            try {
                Instant.parse(timestamp).toEpochMilli()
            } catch (_: Exception) {
                0L
            }
        } ?: 0L

        val notes = body.trim().ifBlank { release.name.orEmpty().trim() }

        return OtaReleaseManifest(
            versionCode = versionCode,
            versionName = versionName,
            downloadUrl = apkAsset.browserDownloadUrl,
            sha256Checksum = sha256Checksum,
            sizeBytes = apkAsset.size,
            minAndroidSdk = minAndroidSdk,
            releaseNotes = notes,
            publishedAtEpochMs = publishedAtEpochMs,
            mandatory = mandatory,
            signatureBase64 = signatureBase64,
        )
    }

    private fun parseVersionCodeFromTag(tag: String): Int? {
        val plusIndex = tag.indexOf('+')
        if (plusIndex == -1 || plusIndex == tag.lastIndex) return null
        return tag.substring(plusIndex + 1).trim().toIntOrNull()
    }

    private fun parseBodyMetadata(body: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        body.lineSequence().forEach { rawLine ->
            val cleaned = rawLine.trim().removePrefix("-").removePrefix("*").trim()
            val colonIndex = cleaned.indexOf(':')
            if (colonIndex > 0 && colonIndex < cleaned.lastIndex) {
                val key = cleaned.substring(0, colonIndex).trim().lowercase()
                val value = cleaned.substring(colonIndex + 1).trim().trim('`')
                if (key in KNOWN_METADATA_KEYS && value.isNotBlank()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    @Serializable
    private data class GitHubReleaseDto(
        @SerialName("tag_name") val tagName: String,
        val name: String? = null,
        val body: String? = null,
        @SerialName("published_at") val publishedAt: String? = null,
        val assets: List<GitHubReleaseAssetDto> = emptyList(),
    )

    @Serializable
    private data class GitHubReleaseAssetDto(
        val name: String,
        @SerialName("browser_download_url") val browserDownloadUrl: String,
        val size: Long,
        val digest: String? = null,
    )

    companion object {
        private const val DEFAULT_MIN_ANDROID_SDK = 26
        private val KNOWN_METADATA_KEYS = setOf(
            "versioncode",
            "sha256",
            "sha256checksum",
            "minandroidsdk",
            "mandatory",
            "signaturebase64",
            "signature",
        )
    }
}
