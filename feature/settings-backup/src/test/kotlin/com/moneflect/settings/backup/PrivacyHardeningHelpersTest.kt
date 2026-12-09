package com.moneflect.settings.backup

import android.view.WindowManager
import androidx.core.app.NotificationCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyHardeningHelpersTest {

    @Test
    fun publicReplacementUsesPrivateVisibilityAndContainsZeroAmountsOrMerchants() {
        MaskedNotificationCategory.entries.forEach { category ->
            val masked = PrivacyHardeningHelpers.publicReplacementFor(category)
            assertEquals(NotificationCompat.VISIBILITY_PRIVATE, masked.visibility)
            assertEquals(PrivacyHardeningHelpers.PUBLIC_TITLE, masked.publicTitle)
            assertFalse("Public text must not contain currency symbols", masked.publicText.contains("₹"))
            assertFalse("Public text must not contain dollar symbols", masked.publicText.contains("$"))
            assertFalse("Public text must not contain digits", masked.publicText.any { it.isDigit() })
        }
    }

    @Test
    fun sanitizePublicNotificationTextStripsSensitiveAmountsMerchantsAndAccounts() {
        val sensitiveSamples = listOf(
            "Spent ₹1,450.00 at Swiggy using HDFC card xx4321",
            "INR 25000 debited from A/c **8899 to Zomato",
            "Paid $49.99 to Amazon via UPI",
            "Credited Rs. 50000 salary from Acme Corp",
            "OTP 482910 for card transaction",
        )

        sensitiveSamples.forEach { raw ->
            val sanitized = PrivacyHardeningHelpers.sanitizePublicNotificationText(
                candidateText = raw,
                category = MaskedNotificationCategory.TRANSACTION,
            )
            assertEquals(PrivacyHardeningHelpers.PUBLIC_TRANSACTION_TEXT, sanitized)
            assertFalse(sanitized.contains("Swiggy", ignoreCase = true))
            assertFalse(sanitized.contains("Zomato", ignoreCase = true))
            assertFalse(sanitized.contains("Amazon", ignoreCase = true))
            assertFalse(sanitized.contains("HDFC", ignoreCase = true))
            assertFalse(sanitized.contains("4321"))
            assertFalse(sanitized.contains("1,450"))
            assertFalse(sanitized.contains("₹"))
            assertFalse(sanitized.contains("$"))
        }
    }

    @Test
    fun appSwitcherMaskingTogglesFlagSecure() {
        val controller = FakeWindowFlagController()

        assertFalse(PrivacyHardeningHelpers.isAppSwitcherMasked(controller))

        PrivacyHardeningHelpers.setAppSwitcherMasking(controller, enabled = true)
        assertTrue(PrivacyHardeningHelpers.isAppSwitcherMasked(controller))
        assertTrue(controller.hasFlag(WindowManager.LayoutParams.FLAG_SECURE))

        PrivacyHardeningHelpers.setAppSwitcherMasking(controller, enabled = false)
        assertFalse(PrivacyHardeningHelpers.isAppSwitcherMasked(controller))
        assertFalse(controller.hasFlag(WindowManager.LayoutParams.FLAG_SECURE))
    }

    @Test
    fun reducedMotionDurationReturnsZeroWhenEnabled() {
        assertEquals(0, reducedMotionDurationMillis(defaultMillis = 250, reducedMotion = true))
        assertEquals(250, reducedMotionDurationMillis(defaultMillis = 250, reducedMotion = false))
    }

    @Test
    fun aboutInfoStatesClientSideAesGcmWithoutOverclaimingE2eeAndIncludesGemmaNotice() {
        val info = AboutInfo()
        assertTrue(info.privacyPolicySummary.contains("AES-256-GCM"))
        assertTrue(info.privacyPolicySummary.contains("client-side", ignoreCase = true))
        assertTrue(info.privacyPolicySummary.contains("rather than end-to-end encrypted", ignoreCase = true))
        assertTrue(info.gemmaLicenseNotice.contains("Gemma 3 1B IT"))
        assertTrue(info.gemmaLicenseNotice.contains("Gemma Terms of Use"))
        assertTrue(info.openSourceNotices.isNotEmpty())
    }

    @Test
    fun scheduleConfigMapperPreservesDefaultsAndRetentionBounds() {
        val prefs = BackupSettingsPreferences(
            autoBackupEnabled = true,
            wifiOnly = true,
            chargingOnly = true,
            retentionWindow = 4,
        )
        val config = prefs.toBackupScheduleConfig()
        assertTrue(config.enabled)
        assertTrue(config.wifiOnly)
        assertTrue(config.chargingOnly)
        assertEquals(4, config.retentionCount)

        val roundTrip = config.toBackupSettingsPreferences(appSwitcherMaskingEnabled = false)
        assertEquals(prefs.copy(appSwitcherMaskingEnabled = false), roundTrip)
    }

    private class FakeWindowFlagController : WindowFlagController {
        private var flags: Int = 0

        override fun addFlags(flags: Int) {
            this.flags = this.flags or flags
        }

        override fun clearFlags(flags: Int) {
            this.flags = this.flags and flags.inv()
        }

        override fun hasFlag(flag: Int): Boolean = (this.flags and flag) != 0
    }
}
