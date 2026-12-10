package com.moneflect.backup.cloud

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Callback executed by [ScheduledBackupWorker] to perform a single encrypted cloud backup.
 */
fun interface ScheduledBackupExecutor {
    suspend fun executeScheduledBackup(retentionCount: Int): Result<CloudBackupResult>
}

/**
 * WorkManager [CoroutineWorker] that runs automatic encrypted backups under configured
 * network (Wi-Fi default) and charging (charging-only default) constraints.
 */
class ScheduledBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val executor = executorProvider?.invoke()
            ?: return Result.failure()

        val retentionCount = inputData
            .getInt(KEY_RETENTION_COUNT, BackupScheduleConfig.DEFAULT_RETENTION_COUNT)
            .coerceIn(BackupScheduleConfig.MIN_RETENTION_COUNT, BackupScheduleConfig.MAX_RETENTION_COUNT)

        val outcome = executor.executeScheduledBackup(retentionCount)
        return outcome.fold(
            onSuccess = { Result.success() },
            onFailure = { error ->
                if (error is IOException) Result.retry() else Result.failure()
            },
        )
    }

    companion object {
        const val KEY_RETENTION_COUNT = "retention_count"

        @Volatile
        var executorProvider: (() -> ScheduledBackupExecutor)? = null
    }
}

/**
 * Schedules and cancels WorkManager encrypted backup jobs using [BackupScheduleConfig].
 * Defaults: [NetworkType.UNMETERED] (Wi-Fi only) and `requiresCharging = true`.
 */
class BackupWorkScheduler(
    private val workManagerProvider: () -> WorkManager,
) {
    constructor(context: Context) : this({ WorkManager.getInstance(context.applicationContext) })

    fun buildConstraints(config: BackupScheduleConfig): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(
                if (config.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .setRequiresCharging(config.chargingOnly)
            .build()
    }

    fun buildPeriodicWorkRequest(config: BackupScheduleConfig): PeriodicWorkRequest {
        val inputData = Data.Builder()
            .putInt(ScheduledBackupWorker.KEY_RETENTION_COUNT, config.retentionCount)
            .build()

        return PeriodicWorkRequestBuilder<ScheduledBackupWorker>(
            config.intervalHours,
            TimeUnit.HOURS,
        )
            .setConstraints(buildConstraints(config))
            .setInputData(inputData)
            .addTag(TAG_SCHEDULED_BACKUP)
            .build()
    }

    fun buildOneTimeBackupRequest(config: BackupScheduleConfig): OneTimeWorkRequest {
        val inputData = Data.Builder()
            .putInt(ScheduledBackupWorker.KEY_RETENTION_COUNT, config.retentionCount)
            .build()

        return OneTimeWorkRequestBuilder<ScheduledBackupWorker>()
            .setConstraints(buildConstraints(config))
            .setInputData(inputData)
            .addTag(TAG_IMMEDIATE_BACKUP)
            .build()
    }

    fun schedulePeriodic(config: BackupScheduleConfig) {
        applySchedule(config.copy(enabled = true))
    }

    fun cancelPeriodic() {
        workManagerProvider().cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
    }

    fun applySchedule(config: BackupScheduleConfig) {
        val workManager = workManagerProvider()
        if (!config.enabled) {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
            return
        }
        val request = buildPeriodicWorkRequest(config)
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun enqueueImmediateBackup(config: BackupScheduleConfig) {
        val request = buildOneTimeBackupRequest(config)
        workManagerProvider().enqueueUniqueWork(
            UNIQUE_IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancelAllBackups() {
        val workManager = workManagerProvider()
        workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
        workManager.cancelUniqueWork(UNIQUE_IMMEDIATE_WORK_NAME)
    }

    companion object {
        const val UNIQUE_PERIODIC_WORK_NAME = "moneflect_periodic_encrypted_backup"
        const val UNIQUE_IMMEDIATE_WORK_NAME = "moneflect_immediate_encrypted_backup"
        const val TAG_SCHEDULED_BACKUP = "moneflect_scheduled_backup"
        const val TAG_IMMEDIATE_BACKUP = "moneflect_immediate_backup"
    }
}
