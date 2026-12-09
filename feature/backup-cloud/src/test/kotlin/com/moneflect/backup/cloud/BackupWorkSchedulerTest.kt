package com.moneflect.backup.cloud

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupWorkSchedulerTest {

    private val scheduler = BackupWorkScheduler(
        workManagerProvider = { throw UnsupportedOperationException("Not needed for constraint/request tests") },
    )

    @Test
    fun `default BackupScheduleConfig requires Wi-Fi and charging`() {
        val config = BackupScheduleConfig()
        assertTrue(config.wifiOnly)
        assertTrue(config.chargingOnly)
        assertEquals(3, config.retentionCount)

        val constraints = scheduler.buildConstraints(config)
        assertEquals(NetworkType.UNMETERED, constraints.requiredNetworkType)
        assertTrue(constraints.requiresCharging())
    }

    @Test
    fun `custom BackupScheduleConfig maps network and charging constraints accurately`() {
        val config = BackupScheduleConfig(
            enabled = true,
            wifiOnly = false,
            chargingOnly = false,
            retentionCount = 5,
            intervalHours = 12L,
        )

        val constraints = scheduler.buildConstraints(config)
        assertEquals(NetworkType.CONNECTED, constraints.requiredNetworkType)
        assertFalse(constraints.requiresCharging())

        val request = scheduler.buildPeriodicWorkRequest(config)
        assertEquals(5, request.workSpec.input.getInt(ScheduledBackupWorker.KEY_RETENTION_COUNT, -1))
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertFalse(request.workSpec.constraints.requiresCharging())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `retentionCount below 3 is rejected`() {
        BackupScheduleConfig(retentionCount = 2)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `retentionCount above 5 is rejected`() {
        BackupScheduleConfig(retentionCount = 6)
    }
}
