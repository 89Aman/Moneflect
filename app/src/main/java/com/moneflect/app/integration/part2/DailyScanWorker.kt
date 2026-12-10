package com.moneflect.app.integration.part2

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.moneflect.app.MoneflectApp
import com.moneflect.part2.contracts.model.SourceType
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Daily background worker scheduled for 12:00 PM local time to import any newly placed
 * local AI model, sync Gmail transactions when enabled, and refresh source snapshots.
 */
class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val coordinator = (applicationContext as MoneflectApp).container.part2Coordinator
        coordinator.detectAndImportPersistentModelIfNeeded()
        coordinator.refreshSources()
        val isGmailEnabled = coordinator.sourceSnapshots.value.any { snapshot ->
            snapshot.sourceType == SourceType.GMAIL && snapshot.isEnabled
        }
        if (isGmailEnabled) {
            coordinator.syncNow(SourceType.GMAIL)
        }
        coordinator.refreshSources()
        return Result.success()
    }
}

object DailyScanScheduler {
    const val WORK_NAME: String = "moneflect_daily_noon_scan"

    fun computeInitialDelayToNoonMillis(now: ZonedDateTime = ZonedDateTime.now()): Long {
        val todayNoon = now.toLocalDate().atTime(12, 0).atZone(now.zone)
        val nextNoon = if (now.isBefore(todayNoon)) {
            todayNoon
        } else {
            todayNoon.plusDays(1)
        }
        return Duration.between(now, nextNoon).toMillis().coerceAtLeast(0L)
    }

    fun scheduleDailyAtNoon(context: Context) {
        val request = PeriodicWorkRequestBuilder<DailyScanWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(computeInitialDelayToNoonMillis(), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
