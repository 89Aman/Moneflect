package com.moneflect.app.security

import android.content.Context
import android.view.Window
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LockStatus {
    UNLOCKED,
    LOCKED
}

data class LockState(
    val isLockEnabled: Boolean = false,
    val inactivityTimeoutMs: Long = BiometricLockManager.DEFAULT_INACTIVITY_TIMEOUT_MS,
    val status: LockStatus = LockStatus.UNLOCKED,
    val lastBackgroundTimestampMs: Long? = null,
    val privacyScreenEnabled: Boolean = true
)

/**
 * Coordinates BiometricPrompt / device-credential app lock, inactivity timeout state,
 * and FLAG_SECURE privacy protection for app-switcher previews.
 */
class BiometricLockManager(
    initialLockEnabled: Boolean = false,
    initialInactivityTimeoutMs: Long = DEFAULT_INACTIVITY_TIMEOUT_MS,
    initialPrivacyScreenEnabled: Boolean = true,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    private val _state = MutableStateFlow(
        LockState(
            isLockEnabled = initialLockEnabled,
            inactivityTimeoutMs = initialInactivityTimeoutMs.coerceAtLeast(0L),
            status = if (initialLockEnabled) LockStatus.LOCKED else LockStatus.UNLOCKED,
            privacyScreenEnabled = initialPrivacyScreenEnabled
        )
    )
    val state: StateFlow<LockState> = _state.asStateFlow()

    private var hasAuthenticatedThisSession = false

    fun setLockEnabled(enabled: Boolean) {
        _state.update { current ->
            val nextStatus = when {
                !enabled -> LockStatus.UNLOCKED
                !current.isLockEnabled && !hasAuthenticatedThisSession -> LockStatus.LOCKED
                else -> current.status
            }
            current.copy(
                isLockEnabled = enabled,
                status = nextStatus,
                lastBackgroundTimestampMs = if (!enabled) null else current.lastBackgroundTimestampMs
            )
        }
    }

    fun setInactivityTimeoutMs(timeoutMs: Long) {
        val clamped = timeoutMs.coerceAtLeast(0L)
        _state.update { it.copy(inactivityTimeoutMs = clamped) }
    }

    fun setPrivacyScreenEnabled(enabled: Boolean) {
        _state.update { it.copy(privacyScreenEnabled = enabled) }
    }

    fun onAppBackgrounded() {
        val now = clockMs()
        _state.update { current ->
            if (!current.isLockEnabled) {
                current
            } else {
                current.copy(lastBackgroundTimestampMs = now)
            }
        }
    }

    fun onAppForegrounded() {
        val now = clockMs()
        _state.update { current ->
            if (!current.isLockEnabled) {
                return@update current.copy(status = LockStatus.UNLOCKED, lastBackgroundTimestampMs = null)
            }
            val backgroundedAt = current.lastBackgroundTimestampMs
            val shouldLock = if (backgroundedAt == null) {
                current.status == LockStatus.LOCKED
            } else {
                (now - backgroundedAt) >= current.inactivityTimeoutMs
            }
            current.copy(
                status = if (shouldLock) LockStatus.LOCKED else current.status,
                lastBackgroundTimestampMs = null
            )
        }
    }

    fun lockNow() {
        _state.update { current ->
            if (current.isLockEnabled) {
                current.copy(status = LockStatus.LOCKED)
            } else {
                current
            }
        }
    }

    fun onAuthenticationSucceeded() {
        hasAuthenticatedThisSession = true
        _state.update { it.copy(status = LockStatus.UNLOCKED, lastBackgroundTimestampMs = null) }
    }

    fun canAuthenticate(context: Context): Boolean {
        val biometricManager = BiometricManager.from(context)
        val result = biometricManager.canAuthenticate(ALLOWED_AUTHENTICATORS)
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Unlock Moneflect",
        subtitle: String = "Verify your identity to access your local ledger",
        onSuccess: () -> Unit = {},
        onError: (errorCode: Int, errString: CharSequence) -> Unit = { _, _ -> },
        onFailed: () -> Unit = {}
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    this@BiometricLockManager.onAuthenticationSucceeded()
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errorCode, errString)
                }

                override fun onAuthenticationFailed() {
                    onFailed()
                }
            }
        )
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .build()
        prompt.authenticate(promptInfo)
    }

    companion object {
        const val DEFAULT_INACTIVITY_TIMEOUT_MS: Long = 60_000L
        const val ALLOWED_AUTHENTICATORS: Int =
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL

        /**
         * Enables or disables FLAG_SECURE on the activity window so sensitive balances
         * are masked in Android's app-switcher previews and blocked from screenshots.
         */
        fun applyPrivacyFlagSecure(window: Window, enabled: Boolean) {
            if (enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}
