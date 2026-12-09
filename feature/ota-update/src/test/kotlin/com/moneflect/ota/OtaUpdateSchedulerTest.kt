package com.moneflect.ota

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaUpdateSchedulerTest {

    private val scheduler = OtaUpdateScheduler(
        workManagerProvider = { throw UnsupportedOperationException("Not needed for constraint/request tests") },
    )

    @Test
    fun `default OtaScheduleConfig enforces Wi-Fi only UNMETERED constraint`() {
        val config = OtaScheduleConfig()
        assertTrue(config.enabled)
        assertTrue(config.wifiOnly)
        assertEquals(24L, config.intervalHours)

        val constraints = scheduler.buildConstraints(config)
        assertEquals(NetworkType.UNMETERED, constraints.requiredNetworkType)

        val periodic = scheduler.buildPeriodicWorkRequest(config)
        assertEquals(NetworkType.UNMETERED, periodic.workSpec.constraints.requiredNetworkType)
        assertTrue(periodic.tags.contains(OtaUpdateScheduler.TAG_PERIODIC_OTA_CHECK))
    }

    @Test
    fun `custom OtaScheduleConfig allows metered network when wifiOnly is false`() {
        val config = OtaScheduleConfig(enabled = true, wifiOnly = false, intervalHours = 12L)
        val constraints = scheduler.buildConstraints(config)
        assertEquals(NetworkType.CONNECTED, constraints.requiredNetworkType)

        val oneTime = scheduler.buildOneTimeCheckRequest(config)
        assertEquals(NetworkType.CONNECTED, oneTime.workSpec.constraints.requiredNetworkType)
        assertTrue(oneTime.tags.contains(OtaUpdateScheduler.TAG_IMMEDIATE_OTA_CHECK))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `intervalHours below 1 is rejected`() {
        OtaScheduleConfig(intervalHours = 0L)
    }

    @Test
    fun `background notification defaults are non-sensitive and contain no financial terms`() {
        val title = OtaCheckWorker.DEFAULT_NOTIFICATION_TITLE
        val body = OtaCheckWorker.DEFAULT_NOTIFICATION_BODY
        assertEquals("App update available", title)
        assertFalse(title.contains("balance", ignoreCase = true))
        assertFalse(body.contains("balance", ignoreCase = true))
        assertFalse(body.contains("account", ignoreCase = true))
    }
}
