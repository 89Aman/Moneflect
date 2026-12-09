package com.moneflect.settings.backup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupSyncSettingsScreen(
    uiState: BackupSyncUiState,
    onToggleAutoBackup: (Boolean) -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleChargingOnly: (Boolean) -> Unit,
    onSelectRetentionWindow: (Int) -> Unit,
    onToggleAppSwitcherMasking: (Boolean) -> Unit,
    onBackupNow: () -> Unit,
    onDownloadBackup: (String) -> Unit,
    onRestoreBackup: (String, CharArray?) -> Unit,
    onOpenRecoverySecretSetup: () -> Unit,
    onDismissRecoverySecretSetup: () -> Unit,
    onSetRecoverySecretWarningAcknowledged: (Boolean) -> Unit,
    onSaveRecoverySecret: (CharArray, CharArray) -> Unit,
    onDisconnectAccount: () -> Unit,
    onRequestDeleteAllData: () -> Unit,
    onAdvanceDeleteAllConfirmation: () -> Unit,
    onConfirmDeleteAllData: () -> Unit,
    onCancelDeleteAllData: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val animDuration = reducedMotionDurationMillis(defaultMillis = 180, reducedMotion = reducedMotion)
    var restoreTargetId by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Backup & Sync",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = if (uiState.isSignedIn) {
                            uiState.accountEmail ?: "Signed in with Google"
                        } else {
                            "Not connected to cloud backup"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onNavigateBack != null) {
                    TextButton(onClick = onNavigateBack) {
                        Text("Back")
                    }
                }
            }

            AnimatedVisibility(
                visible = uiState.isBusy,
                enter = fadeIn(tween(animDuration)),
                exit = fadeOut(tween(animDuration)),
            ) {
                if (reducedMotion) {
                    Text(
                        text = "Working: ${uiState.activeOperation.name.lowercase().replace('_', ' ')}...",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            if (uiState.isOffline || uiState.isBackupQueuedOffline) {
                StatusBanner(
                    title = if (uiState.isBackupQueuedOffline) "Backup queued offline" else "Offline mode",
                    body = if (uiState.isBackupQueuedOffline) {
                        "Local tracking continues normally. Your encrypted backup will upload automatically when connectivity returns."
                    } else {
                        "You are offline. Local ledger tracking continues; cloud backup will queue until Wi-Fi returns."
                    },
                    isError = false,
                )
            }

            uiState.errorMessage?.let { error ->
                StatusBanner(title = "Action needed", body = error, isError = true)
            }

            uiState.statusMessage?.let { status ->
                StatusBanner(title = "Status", body = status, isError = false)
            }

            // Automatic Backup & Constraints
            SettingsSectionCard(title = "Automatic Backup") {
                SettingToggleRow(
                    title = "Automatic encrypted backup",
                    subtitle = "Client-side AES-256-GCM encrypted snapshots uploaded to your Firebase Storage.",
                    checked = uiState.autoBackupEnabled,
                    enabled = !uiState.isBusy,
                    onCheckedChange = onToggleAutoBackup,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = "Wi-Fi only",
                    subtitle = "Default on. Prevents mobile data usage and helps keep cloud costs low.",
                    checked = uiState.wifiOnly,
                    enabled = !uiState.isBusy,
                    onCheckedChange = onToggleWifiOnly,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = "Charging only",
                    subtitle = "Default on. Runs scheduled backups while connected to power.",
                    checked = uiState.chargingOnly,
                    enabled = !uiState.isBusy,
                    onCheckedChange = onToggleChargingOnly,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Rolling retention window",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Keep 3–5 verified restore points. The last verified backup is never deleted before a new one succeeds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (MIN_RETENTION_WINDOW..MAX_RETENTION_WINDOW).forEach { count ->
                            FilterChip(
                                selected = uiState.retentionWindow == count,
                                onClick = { onSelectRetentionWindow(count) },
                                enabled = !uiState.isBusy,
                                label = { Text("$count backups") },
                            )
                        }
                    }
                }
            }

            // Recovery Secret & Privacy
            SettingsSectionCard(title = "Recovery Secret & Privacy") {
                Text(
                    text = if (uiState.isRecoverySecretConfigured) {
                        "Recovery secret is configured. You can change it at any time."
                    } else {
                        "Set up a high-entropy recovery secret so you can restore backups after a reinstall or on a new phone."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = UNRECOVERABILITY_WARNING_TEXT,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(
                    onClick = onOpenRecoverySecretSetup,
                    enabled = !uiState.isBusy,
                ) {
                    Text(if (uiState.isRecoverySecretConfigured) "Change recovery secret" else "Set up recovery secret")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = "Mask app-switcher preview",
                    subtitle = "Applies FLAG_SECURE to hide balances and transactions in recent apps.",
                    checked = uiState.appSwitcherMaskingEnabled,
                    enabled = !uiState.isBusy,
                    onCheckedChange = onToggleAppSwitcherMasking,
                )
            }

            // Manual Backup & Storage Usage
            SettingsSectionCard(title = "Manual Backup & Storage") {
                Text(
                    text = "Storage used: ${formatStorageSize(uiState.storageUsageBytes)} across ${uiState.backupHistory.size} backup(s)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Button(
                    onClick = onBackupNow,
                    enabled = !uiState.isBusy,
                ) {
                    Text(if (uiState.isOffline) "Queue backup for Wi-Fi" else "Backup now")
                }
            }

            // Backup History
            SettingsSectionCard(title = "Backup History") {
                if (uiState.backupHistory.isEmpty()) {
                    Text(
                        text = "No verified backups yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    uiState.backupHistory.forEachIndexed { index, item ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        BackupHistoryRow(
                            item = item,
                            enabled = !uiState.isBusy,
                            onDownload = { onDownloadBackup(item.backupId) },
                            onRestore = { restoreTargetId = item.backupId },
                        )
                    }
                }
            }

            // Account & Danger Zone
            SettingsSectionCard(title = "Account & Data Controls") {
                if (uiState.isSignedIn) {
                    OutlinedButton(
                        onClick = onDisconnectAccount,
                        enabled = !uiState.isBusy,
                    ) {
                        Text("Disconnect Google account")
                    }
                    Text(
                        text = "Disconnecting stops future cloud backups but keeps your local ledger intact.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Button(
                    onClick = onRequestDeleteAllData,
                    enabled = !uiState.isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Delete all local & cloud data")
                }
                Text(
                    text = "Permanently deletes all encrypted cloud backups, manifests, local backups, and keys. Requires two-step confirmation.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (uiState.showRecoverySecretDialog) {
        RecoverySecretSetupDialog(
            warningAcknowledged = uiState.recoverySecretWarningAcknowledged,
            errorMessage = uiState.errorMessage,
            onWarningAcknowledgedChange = onSetRecoverySecretWarningAcknowledged,
            onDismiss = onDismissRecoverySecretSetup,
            onConfirm = onSaveRecoverySecret,
        )
    }

    restoreTargetId?.let { targetId ->
        RestoreBackupDialog(
            backupId = targetId,
            onDismiss = { restoreTargetId = null },
            onRestore = { secret ->
                restoreTargetId = null
                onRestoreBackup(targetId, secret)
            },
        )
    }

    when (uiState.deleteAllConfirmationStep) {
        DeleteAllConfirmationStep.NONE -> Unit
        DeleteAllConfirmationStep.FIRST_CONFIRMATION -> {
            AlertDialog(
                onDismissRequest = onCancelDeleteAllData,
                title = { Text("Delete all local and cloud data?") },
                text = {
                    Text(
                        "Step 1 of 2: This will erase all encrypted cloud backups in Firebase Storage, " +
                            "Firestore manifests, local backup files, and encryption keys. This action cannot be undone.",
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onAdvanceDeleteAllConfirmation,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Text("Continue to final confirmation")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onCancelDeleteAllData) {
                        Text("Cancel")
                    }
                },
            )
        }

        DeleteAllConfirmationStep.SECOND_CONFIRMATION -> {
            AlertDialog(
                onDismissRequest = onCancelDeleteAllData,
                title = { Text("Final confirmation required") },
                text = {
                    Text(
                        "Step 2 of 2: Confirm permanent deletion of all local and cloud data. " +
                            "No backups will remain recoverable after this completes.",
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmDeleteAllData,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Text("Delete permanently")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onCancelDeleteAllData) {
                        Text("Cancel")
                    }
                },
            )
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupHistoryRow(
    item: BackupHistoryItem,
    enabled: Boolean,
    onDownload: () -> Unit,
    onRestore: () -> Unit,
) {
    val formattedDate = remember(item.createdAtEpochMs) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(item.createdAtEpochMs))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = formattedDate,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "${formatStorageSize(item.sizeBytes)} • Schema v${item.schemaVersion} • " +
                if (item.verified) "Verified" else "Unverified",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onDownload, enabled = enabled) {
                Text("Download")
            }
            Button(onClick = onRestore, enabled = enabled) {
                Text("Restore")
            }
        }
    }
}

@Composable
private fun StatusBanner(
    title: String,
    body: String,
    isError: Boolean,
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun RecoverySecretSetupDialog(
    warningAcknowledged: Boolean,
    errorMessage: String?,
    onWarningAcknowledgedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (CharArray, CharArray) -> Unit,
) {
    var secretInput by remember { mutableStateOf("") }
    var confirmInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure recovery secret") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatusBanner(
                    title = "Unrecoverability warning",
                    body = UNRECOVERABILITY_WARNING_TEXT,
                    isError = true,
                )
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it },
                    label = { Text("Recovery secret (min $MIN_RECOVERY_SECRET_LENGTH chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmInput,
                    onValueChange = { confirmInput = it },
                    label = { Text("Confirm recovery secret") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = warningAcknowledged,
                        onCheckedChange = onWarningAcknowledgedChange,
                    )
                    Text(
                        text = "I understand that losing both my device key and recovery secret makes encrypted backups permanently unrecoverable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val s = secretInput.toCharArray()
                    val c = confirmInput.toCharArray()
                    secretInput = ""
                    confirmInput = ""
                    onConfirm(s, c)
                },
                enabled = warningAcknowledged && secretInput.length >= MIN_RECOVERY_SECRET_LENGTH,
            ) {
                Text("Save secret")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun RestoreBackupDialog(
    backupId: String,
    onDismiss: () -> Unit,
    onRestore: (CharArray?) -> Unit,
) {
    var secretInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore encrypted backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Backup $backupId will be verified before touching your active database. " +
                        "Leave recovery secret blank to use this device's keystore key, or enter your recovery secret for reinstall / new-device recovery.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it },
                    label = { Text("Recovery secret (optional on same device)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chars = secretInput.takeIf { it.isNotEmpty() }?.toCharArray()
                    secretInput = ""
                    onRestore(chars)
                },
            ) {
                Text("Verify & restore")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
