package com.moneflect.app.data

import com.moneflect.app.security.BiometricLockManager
import com.moneflect.app.security.LockStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class BiometricLockManagerTest {

    @Test
    fun lockStaysUnlockedWhenFeatureDisabled() {
        var now = 1_000L
        val manager = BiometricLockManager(initialLockEnabled = false, clockMs = { now })

        assertEquals(LockStatus.UNLOCKED, manager.state.value.status)
        manager.onAppBackgrounded()
        now += 600_000L
        manager.onAppForegrounded()
        assertEquals(LockStatus.UNLOCKED, manager.state.value.status)
    }

    @Test
    fun locksAfterInactivityTimeoutAndRemainsUnlockedWithinGracePeriod() {
        var now = 10_000L
        val manager = BiometricLockManager(
            initialLockEnabled = true,
            initialInactivityTimeoutMs = 30_000L,
            clockMs = { now }
        )

        // Starts locked when lock is enabled
        assertEquals(LockStatus.LOCKED, manager.state.value.status)

        manager.onAuthenticationSucceeded()
        assertEquals(LockStatus.UNLOCKED, manager.state.value.status)

        // Background for 10s (< 30s timeout) -> stays unlocked
        manager.onAppBackgrounded()
        now += 10_000L
        manager.onAppForegrounded()
        assertEquals(LockStatus.UNLOCKED, manager.state.value.status)

        // Background for 35s (>= 30s timeout) -> locks
        manager.onAppBackgrounded()
        now += 35_000L
        manager.onAppForegrounded()
        assertEquals(LockStatus.LOCKED, manager.state.value.status)
    }
}
