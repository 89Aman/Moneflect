package com.moneflect.ota

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.IOException

/**
 * Callback executed by [OtaCheckWorker] to check for a newer self-hosted OTA release.
 */
fun interface OtaCheckExecutor {
    suspend fun checkForUpdate(): OtaUpgradeState
}

/**
 * Non-sensitive notification callback invoked when [OtaCheckWorker] detects an update.
 * Never includes financial data, balances, or account information.
 */
fun interface OtaUpdateNotifier {
    fun onUpdateAvailable(
        manifest: OtaReleaseManifest,
        notificationTitle: String,
        notificationBody: String,
    )
}

/**
 * WorkManager [CoroutineWorker] that checks for self-hosted OTA updates in the background
 * under configured network constraints (Wi-Fi / unmetered by default) and triggers a
 * privacy-safe notification callback when an update is available.
 */
class OtaCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val executor = executorProvider?.invoke()
            ?: return Result.failure()

        return try {
            when (val outcome = executor.checkForUpdate()) {
                is OtaUpgradeState.UpdateAvailable -> {
                    notifierProvider?.invoke()?.onUpdateAvailable(
                        manifest = outcome.manifest,
                        notificationTitle = DEFAULT_NOTIFICATION_TITLE,
                        notificationBody = DEFAULT_NOTIFICATION_BODY,
                    )
                    Result.success()
                }
                is OtaUpgradeState.UpToDate,
                is OtaUpgradeState.Idle,
                is OtaUpgradeState.ReadyToInstall -> Result.success()
                is OtaUpgradeState.Checking,
                is OtaUpgradeState.Downloading,
                is OtaUpgradeState.Verifying -> Result.retry()
                is OtaUpgradeState.Error -> Result.failure()
            }
        } catch (_: IOException) {
            Result.retry()
        } catch (_: OtaDownloadException) {
            Result.retry()
        } catch (_: Exception) {
            Result.failure()
        }
    }

    companion object {
        const val DEFAULT_NOTIFICATION_TITLE = "App update available"
        const val DEFAULT_NOTIFICATION_BODY = "A new version is ready to download."

        @Volatile
        var executorProvider: (() -> OtaCheckExecutor)? = null

        @Volatile
        var notifierProvider: (() -> OtaUpdateNotifier)? = null
    }
}
