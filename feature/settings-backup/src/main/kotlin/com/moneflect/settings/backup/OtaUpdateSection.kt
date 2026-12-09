package com.moneflect.settings.backup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneflect.ota.OtaUpgradeState
import kotlin.math.roundToInt

/**
 * Self-hosted OTA update section for [AboutScreen].
 *
 * Displays update check status, release notes, download progress, SHA-256 / Ed25519
 * verification status, verified APK install button, and unknown-sources permission prompt.
 * Respects dark/light contrast, large system font scaling (no fixed-height text containers),
 * and [LocalReducedMotion] (0ms transitions and text progress fallback).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OtaUpdateSection(
    uiState: OtaUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val animDuration = reducedMotionDurationMillis(defaultMillis = 180, reducedMotion = reducedMotion)

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "App Updates (Self-Hosted OTA)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )

            Text(
                text = "Personal builds verify HTTPS release manifests, exact file size, SHA-256 checksum, and Ed25519 signature before installation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when (val state = uiState.upgradeState) {
                OtaUpgradeState.Idle -> {
                    Text(
                        text = "Check for a newer signed release.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                OtaUpgradeState.Checking -> {
                    if (reducedMotion) {
                        Text(
                            text = "Checking for updates...",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Text(
                            text = "Checking for updates...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                OtaUpgradeState.UpToDate -> {
                    Text(
                        text = "You are on the latest version.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                is OtaUpgradeState.UpdateAvailable -> {
                    val manifest = state.manifest
                    Text(
                        text = buildString {
                            append("Update available: v${manifest.versionName} (Build ${manifest.versionCode})")
                            if (manifest.mandatory) append(" • Required")
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Size: ${formatStorageSize(manifest.sizeBytes)} • Min Android SDK ${manifest.minAndroidSdk}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (manifest.releaseNotes.isNotBlank()) {
                        Text(
                            text = manifest.releaseNotes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                is OtaUpgradeState.Downloading -> {
                    val fraction = uiState.downloadProgressFraction
                    val progressSummary = if (fraction != null) {
                        val percent = (fraction * 100f).roundToInt()
                        "Downloading update: $percent% (${formatStorageSize(state.bytesDownloaded)} / ${formatStorageSize(state.totalBytes)})"
                    } else {
                        "Downloading update: ${formatStorageSize(state.bytesDownloaded)}"
                    }
                    Text(
                        text = progressSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!reducedMotion) {
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                OtaUpgradeState.Verifying -> {
                    Text(
                        text = uiState.verificationStatusText ?: "Verifying update integrity...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (!reducedMotion) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                is OtaUpgradeState.ReadyToInstall -> {
                    val manifest = state.manifest
                    Text(
                        text = "Ready to install: v${manifest.versionName} (Build ${manifest.versionCode})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    uiState.verificationStatusText?.let { verifiedText ->
                        Text(
                            text = verifiedText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (manifest.releaseNotes.isNotBlank()) {
                        Text(
                            text = manifest.releaseNotes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                is OtaUpgradeState.Error -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                    ) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = uiState.isUnknownSourcesPermissionRequired,
                enter = fadeIn(tween(animDuration)),
                exit = fadeOut(tween(animDuration)),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Install permission required",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = "Allow Moneflect to install unknown apps in Android settings, then return and tap Install update.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Button(onClick = onOpenUnknownSourcesSettings) {
                            Text("Open install settings")
                        }
                    }
                }
            }

            uiState.installStatusMessage?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            uiState.installErrorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onCheckForUpdates,
                    enabled = !uiState.isBusy,
                ) {
                    Text("Check for updates")
                }

                if (uiState.upgradeState is OtaUpgradeState.UpdateAvailable) {
                    Button(
                        onClick = onDownloadUpdate,
                        enabled = !uiState.isBusy,
                    ) {
                        Text("Download & verify")
                    }
                }

                if (uiState.upgradeState is OtaUpgradeState.ReadyToInstall) {
                    Button(
                        onClick = onInstallUpdate,
                        enabled = !uiState.isBusy,
                    ) {
                        Text("Install update")
                    }
                }
            }
        }
    }
}
