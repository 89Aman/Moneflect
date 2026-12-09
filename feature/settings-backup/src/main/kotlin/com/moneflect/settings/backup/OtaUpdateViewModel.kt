package com.moneflect.settings.backup

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneflect.ota.ApkInstallLaunchResult
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeManager
import com.moneflect.ota.OtaUpgradeState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class OtaUpdateUiState(
    val upgradeState: OtaUpgradeState = OtaUpgradeState.Idle,
    val signatureVerificationEnabled: Boolean = false,
    val isUnknownSourcesPermissionRequired: Boolean = false,
    val unknownSourcesSettingsIntent: Intent? = null,
    val installStatusMessage: String? = null,
    val installErrorMessage: String? = null,
) {
    val isBusy: Boolean
        get() = upgradeState is OtaUpgradeState.Checking ||
            upgradeState is OtaUpgradeState.Downloading ||
            upgradeState is OtaUpgradeState.Verifying

    val availableManifest: OtaReleaseManifest?
        get() = when (val state = upgradeState) {
            is OtaUpgradeState.UpdateAvailable -> state.manifest
            is OtaUpgradeState.ReadyToInstall -> state.manifest
            else -> null
        }

    val downloadProgressFraction: Float?
        get() {
            val downloading = upgradeState as? OtaUpgradeState.Downloading ?: return null
            if (downloading.totalBytes <= 0L) return null
            return (downloading.bytesDownloaded.toFloat() / downloading.totalBytes.toFloat())
                .coerceIn(0f, 1f)
        }

    val verificationStatusText: String?
        get() = when (val state = upgradeState) {
            is OtaUpgradeState.Verifying -> {
                if (signatureVerificationEnabled) {
                    "Verifying file size, SHA-256 checksum, and Ed25519 signature..."
                } else {
                    "Verifying file size and SHA-256 checksum..."
                }
            }

            is OtaUpgradeState.ReadyToInstall -> {
                val hasSignature = signatureVerificationEnabled || !state.manifest.signatureBase64.isNullOrBlank()
                if (hasSignature) {
                    "SHA-256 checksum and Ed25519 signature verified."
                } else {
                    "SHA-256 checksum verified."
                }
            }

            else -> null
        }
}

/**
 * Coordinates self-hosted OTA update checks, verified APK downloads, and safe
 * FileProvider installation prompts for [OtaUpdateSection] / [AboutScreen].
 */
class OtaUpdateViewModel(
    private val upgradeManager: OtaUpgradeManager,
    private val installApk: (File) -> ApkInstallLaunchResult,
    signatureVerificationEnabled: Boolean = false,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        OtaUpdateUiState(
            upgradeState = upgradeManager.state.value,
            signatureVerificationEnabled = signatureVerificationEnabled,
        ),
    )
    val uiState: StateFlow<OtaUpdateUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            upgradeManager.state.collectLatest { state ->
                _uiState.update { current ->
                    current.copy(upgradeState = state)
                }
            }
        }
    }

    fun checkForUpdates() {
        if (_uiState.value.isBusy) return
        _uiState.update {
            it.copy(
                isUnknownSourcesPermissionRequired = false,
                unknownSourcesSettingsIntent = null,
                installStatusMessage = null,
                installErrorMessage = null,
            )
        }
        viewModelScope.launch(ioDispatcher) {
            upgradeManager.checkForUpdate()
        }
    }

    fun downloadAndVerifyUpdate() {
        val current = _uiState.value
        if (current.isBusy) return
        val manifest = (current.upgradeState as? OtaUpgradeState.UpdateAvailable)?.manifest ?: return

        _uiState.update {
            it.copy(
                isUnknownSourcesPermissionRequired = false,
                unknownSourcesSettingsIntent = null,
                installStatusMessage = null,
                installErrorMessage = null,
            )
        }
        viewModelScope.launch(ioDispatcher) {
            upgradeManager.downloadAndVerify(manifest)
        }
    }

    fun installVerifiedUpdate() {
        val ready = _uiState.value.upgradeState as? OtaUpgradeState.ReadyToInstall ?: return
        when (val result = installApk(ready.apkFile)) {
            ApkInstallLaunchResult.Launched -> {
                _uiState.update {
                    it.copy(
                        isUnknownSourcesPermissionRequired = false,
                        unknownSourcesSettingsIntent = null,
                        installStatusMessage = "Installer launched. Confirm the Android prompt to complete the update.",
                        installErrorMessage = null,
                    )
                }
            }

            is ApkInstallLaunchResult.UnknownSourcesPermissionRequired -> {
                _uiState.update {
                    it.copy(
                        isUnknownSourcesPermissionRequired = true,
                        unknownSourcesSettingsIntent = result.settingsIntent,
                        installStatusMessage = null,
                        installErrorMessage = null,
                    )
                }
            }

            is ApkInstallLaunchResult.Failed -> {
                _uiState.update {
                    it.copy(
                        isUnknownSourcesPermissionRequired = false,
                        unknownSourcesSettingsIntent = null,
                        installStatusMessage = null,
                        installErrorMessage = result.message,
                    )
                }
            }
        }
    }

    fun dismissUnknownSourcesPrompt() {
        _uiState.update {
            it.copy(
                isUnknownSourcesPermissionRequired = false,
                unknownSourcesSettingsIntent = null,
            )
        }
    }

    fun reset() {
        upgradeManager.resetState()
        _uiState.update {
            it.copy(
                isUnknownSourcesPermissionRequired = false,
                unknownSourcesSettingsIntent = null,
                installStatusMessage = null,
                installErrorMessage = null,
            )
        }
    }
}
