package com.moneflect.ota

import com.moneflect.backup.crypto.CryptoUtils
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * UI-observable state machine for self-hosted OTA update checks, downloads, and verification.
 */
sealed interface OtaUpgradeState {
    data object Idle : OtaUpgradeState
    data object Checking : OtaUpgradeState
    data object UpToDate : OtaUpgradeState
    data class UpdateAvailable(val manifest: OtaReleaseManifest) : OtaUpgradeState
    data class Downloading(val bytesDownloaded: Long, val totalBytes: Long) : OtaUpgradeState
    data object Verifying : OtaUpgradeState
    data class ReadyToInstall(val apkFile: File, val manifest: OtaReleaseManifest) : OtaUpgradeState
    data class Error(val message: String) : OtaUpgradeState
}

/**
 * Streams an APK from an HTTPS URL to [destinationFile], enforcing a maximum byte cap.
 */
interface OtaDownloader {
    /**
     * Downloads [httpsUrl] into [destinationFile] and returns the number of bytes written.
     * Must enforce HTTPS-only URLs and never write more than [maxBytes].
     */
    suspend fun download(
        httpsUrl: String,
        destinationFile: File,
        maxBytes: Long,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): Long
}

/**
 * HTTPS-only [HttpURLConnection] streaming downloader with redirect validation and size-cap guard.
 */
class HttpUrlConnectionOtaDownloader(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val maxRedirects: Int = DEFAULT_MAX_REDIRECTS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OtaDownloader {

    override suspend fun download(
        httpsUrl: String,
        destinationFile: File,
        maxBytes: Long,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): Long {
        if (!OtaVersionPolicy.isValidHttpsUrl(httpsUrl)) {
            throw OtaValidationException("APK download URL must be a valid HTTPS URL")
        }
        require(maxBytes > 0L) { "maxBytes must be positive" }

        return withContext(ioDispatcher) {
            destinationFile.parentFile?.mkdirs()
            var currentUrl = httpsUrl
            var redirects = 0

            while (true) {
                coroutineContext.ensureActive()
                val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                }

                try {
                    val code = connection.responseCode
                    if (code in REDIRECT_CODES) {
                        val location = connection.getHeaderField("Location")
                            ?: throw OtaDownloadException("Redirect response $code missing Location header")
                        if (++redirects > maxRedirects) {
                            throw OtaDownloadException("Too many HTTP redirects while downloading APK")
                        }
                        val resolved = URI(currentUrl).resolve(location).toString()
                        if (!OtaVersionPolicy.isValidHttpsUrl(resolved)) {
                            throw OtaValidationException("Redirect to non-HTTPS URL rejected")
                        }
                        currentUrl = resolved
                        continue
                    }

                    if (code != HttpURLConnection.HTTP_OK) {
                        throw OtaDownloadException("APK download failed with HTTP $code")
                    }

                    val reportedLength = connection.contentLengthLong
                    if (reportedLength > maxBytes) {
                        throw OtaDownloadException(
                            "APK Content-Length ($reportedLength bytes) exceeds allowed cap ($maxBytes bytes)",
                        )
                    }

                    val totalExpected = if (reportedLength > 0L) reportedLength else maxBytes
                    var totalWritten = 0L

                    connection.inputStream.buffered().use { input ->
                        destinationFile.outputStream().buffered().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                totalWritten += read
                                if (totalWritten > maxBytes) {
                                    throw OtaDownloadException(
                                        "Downloaded APK exceeded maximum allowed size ($maxBytes bytes)",
                                    )
                                }
                                output.write(buffer, 0, read)
                                onProgress(totalWritten, totalExpected)
                            }
                            output.flush()
                        }
                    }

                    return@withContext totalWritten
                } catch (t: Throwable) {
                    destinationFile.delete()
                    if (t is OtaException || t is CancellationException) throw t
                    throw OtaDownloadException("Network error while downloading APK", t)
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
        const val DEFAULT_READ_TIMEOUT_MS = 30_000
        const val DEFAULT_MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

/**
 * Orchestrates self-hosted OTA update checks, HTTPS downloads, cryptographic verification
 * (exact byte size + constant-time SHA-256 + optional/required Ed25519 signature),
 * atomic promotion to a verified `.apk`, and guaranteed cleanup on any failure.
 */
class OtaUpgradeManager(
    private val manifestSource: OtaManifestSource,
    private val downloader: OtaDownloader = HttpUrlConnectionOtaDownloader(),
    private val otaCacheDir: File,
    private val currentVersionCode: Int,
    private val currentSdkInt: Int,
    private val versionPolicy: OtaVersionPolicy = OtaVersionPolicy(),
    private val signatureVerifier: OtaSignatureVerifier? = null,
    private val requireSignature: Boolean = signatureVerifier != null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<OtaUpgradeState>(OtaUpgradeState.Idle)
    val state: StateFlow<OtaUpgradeState> = _state.asStateFlow()

    /**
     * Fetches the latest manifest and evaluates it against [versionPolicy].
     */
    suspend fun checkForUpdate(): OtaUpgradeState {
        _state.value = OtaUpgradeState.Checking
        return try {
            val manifest = manifestSource.fetchLatestManifest()
            val nextState = when (val result = versionPolicy.evaluate(manifest, currentVersionCode, currentSdkInt)) {
                is OtaPolicyResult.UpdateAvailable -> OtaUpgradeState.UpdateAvailable(result.manifest)
                is OtaPolicyResult.Rejected -> {
                    if (result.reason == RejectionReason.SAME_VERSION) {
                        OtaUpgradeState.UpToDate
                    } else {
                        OtaUpgradeState.Error(result.message)
                    }
                }
            }
            _state.value = nextState
            nextState
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val error = OtaUpgradeState.Error(e.message ?: "Failed to check for updates")
            _state.value = error
            error
        }
    }

    /**
     * Downloads [manifest] into a temporary `.part` file inside [otaCacheDir], verifies exact
     * byte size, constant-time SHA-256 checksum, and Ed25519 signature (when configured/required),
     * and atomically promotes it to a verified `.apk`.
     *
     * Temp and corrupt files are ALWAYS deleted on any verification, network, or cancellation failure.
     */
    suspend fun downloadAndVerify(manifest: OtaReleaseManifest): OtaUpgradeState {
        val policyResult = versionPolicy.evaluate(manifest, currentVersionCode, currentSdkInt)
        if (policyResult is OtaPolicyResult.Rejected) {
            val error = OtaUpgradeState.Error(policyResult.message)
            _state.value = error
            return error
        }

        if (requireSignature && signatureVerifier == null) {
            val error = OtaUpgradeState.Error("Signature verification is required but no verifier is configured")
            _state.value = error
            return error
        }

        if (requireSignature && manifest.signatureBase64.isNullOrBlank()) {
            val error = OtaUpgradeState.Error("Manifest is missing required Ed25519 signature")
            _state.value = error
            return error
        }

        return withContext(ioDispatcher) {
            if (!otaCacheDir.exists() && !otaCacheDir.mkdirs()) {
                val error = OtaUpgradeState.Error("Failed to prepare OTA cache directory")
                _state.value = error
                return@withContext error
            }

            val tempFile = File(otaCacheDir, "update-${manifest.versionCode}-${System.nanoTime()}.apk.part")
            val finalApkFile = File(otaCacheDir, "update-${manifest.versionCode}.apk")
            var promoted = false

            try {
                _state.value = OtaUpgradeState.Downloading(0L, manifest.sizeBytes)
                downloader.download(
                    httpsUrl = manifest.downloadUrl,
                    destinationFile = tempFile,
                    maxBytes = manifest.sizeBytes,
                    onProgress = { downloaded, total ->
                        _state.value = OtaUpgradeState.Downloading(downloaded, total)
                    },
                )

                _state.value = OtaUpgradeState.Verifying

                if (!tempFile.exists() || !tempFile.isFile) {
                    throw OtaVerificationException("Downloaded APK temp file is missing")
                }

                val actualSize = tempFile.length()
                if (actualSize != manifest.sizeBytes) {
                    throw OtaVerificationException(
                        "APK size mismatch: expected ${manifest.sizeBytes} bytes, got $actualSize bytes",
                    )
                }

                val actualSha256 = CryptoUtils.sha256Hex(tempFile)
                if (!CryptoUtils.constantTimeEqualsHex(actualSha256, manifest.sha256Checksum)) {
                    throw OtaVerificationException("APK SHA-256 checksum verification failed")
                }

                if (signatureVerifier != null && (requireSignature || !manifest.signatureBase64.isNullOrBlank())) {
                    val signatureValid = signatureVerifier.verify(actualSha256, manifest.signatureBase64)
                    if (!signatureValid) {
                        throw OtaVerificationException("APK Ed25519 signature verification failed")
                    }
                }

                promoteAtomically(tempFile, finalApkFile)
                promoted = true

                val ready = OtaUpgradeState.ReadyToInstall(finalApkFile, manifest)
                _state.value = ready
                ready
            } catch (ce: CancellationException) {
                safeDelete(tempFile)
                if (!promoted) safeDelete(finalApkFile)
                throw ce
            } catch (e: Exception) {
                safeDelete(tempFile)
                if (!promoted) safeDelete(finalApkFile)
                val error = OtaUpgradeState.Error(e.message ?: "OTA download or verification failed")
                _state.value = error
                error
            }
        }
    }

    /**
     * Removes any cached `.part` or `.apk` files from [otaCacheDir].
     */
    fun clearCachedUpdates() {
        otaCacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".part") || file.name.endsWith(".apk"))) {
                safeDelete(file)
            }
        }
    }

    fun resetState() {
        _state.value = OtaUpgradeState.Idle
    }

    private fun promoteAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: IOException) {
            throw OtaVerificationException("Failed to promote verified APK", e)
        }
    }

    private fun safeDelete(file: File) {
        try {
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }
}
