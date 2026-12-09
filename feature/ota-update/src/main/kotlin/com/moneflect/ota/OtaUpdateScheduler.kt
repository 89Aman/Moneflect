package com.moneflect.ota

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Configuration for background OTA update checks.
 * Defaults to [wifiOnly] = true ([NetworkType.UNMETERED]) and daily 24-hour interval.
 */
data class OtaScheduleConfig(
    val enabled: Boolean = true,
    val wifiOnly: Boolean = true,
    val intervalHours: Long = DEFAULT_INTERVAL_HOURS,
) {
    init {
        require(intervalHours >= MIN_INTERVAL_HOURS) {
            "intervalHours must be at least $MIN_INTERVAL_HOURS"
        }
    }

    companion object {
        const val MIN_INTERVAL_HOURS = 1L
        const val DEFAULT_INTERVAL_HOURS = 24L
    }
}

/**
 * Schedules and cancels WorkManager background OTA update checks.
 * Default network constraint: [NetworkType.UNMETERED] (Wi-Fi only).
 */
class OtaUpdateScheduler(
    private val workManagerProvider: () -> WorkManager,
) {
    constructor(context: Context) : this({ WorkManager.getInstance(context.applicationContext) })

    fun buildConstraints(config: OtaScheduleConfig = OtaScheduleConfig()): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(
                if (config.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .build()
    }

    fun buildPeriodicWorkRequest(config: OtaScheduleConfig = OtaScheduleConfig()): PeriodicWorkRequest {
        return PeriodicWorkRequestBuilder<OtaCheckWorker>(
            config.intervalHours,
            TimeUnit.HOURS,
        )
            .setConstraints(buildConstraints(config))
            .addTag(TAG_PERIODIC_OTA_CHECK)
            .build()
    }

    fun buildOneTimeCheckRequest(config: OtaScheduleConfig = OtaScheduleConfig()): OneTimeWorkRequest {
        return OneTimeWorkRequestBuilder<OtaCheckWorker>()
            .setConstraints(buildConstraints(config))
            .addTag(TAG_IMMEDIATE_OTA_CHECK)
            .build()
    }

    fun applySchedule(config: OtaScheduleConfig = OtaScheduleConfig()) {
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

    fun enqueueImmediateCheck(config: OtaScheduleConfig = OtaScheduleConfig()) {
        val request = buildOneTimeCheckRequest(config)
        workManagerProvider().enqueueUniqueWork(
            UNIQUE_IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancelScheduledChecks() {
        val workManager = workManagerProvider()
        workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
        workManager.cancelUniqueWork(UNIQUE_IMMEDIATE_WORK_NAME)
    }

    companion object {
        const val UNIQUE_PERIODIC_WORK_NAME = "moneflect_periodic_ota_check"
        const val UNIQUE_IMMEDIATE_WORK_NAME = "moneflect_immediate_ota_check"
        const val TAG_PERIODIC_OTA_CHECK = "moneflect_periodic_ota_check"
        const val TAG_IMMEDIATE_OTA_CHECK = "moneflect_immediate_ota_check"
    }
}
