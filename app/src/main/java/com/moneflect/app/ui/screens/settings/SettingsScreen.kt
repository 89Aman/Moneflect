package com.moneflect.app.ui.screens.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StackedBarChart
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.OAuthCredential
import com.google.firebase.auth.OAuthProvider
import com.moneflect.app.security.BiometricLockManager
import com.moneflect.app.ui.components.SectionCard
import com.moneflect.app.ui.theme.LightBackground
import com.moneflect.app.ui.theme.LightPrimary
import com.moneflect.app.ui.theme.LightSecondary
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import com.moneflect.app.ui.theme.ThemeMode
import com.moneflect.backup.cloud.BackupScheduleConfig
import com.moneflect.backup.cloud.BackupWorkScheduler
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeState
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.localai.model.ModelDownloadState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    selectedIconKey: String,
    onSelectIcon: (String) -> Unit,
    onRestoreDefaultIcon: () -> Unit,
    onClearLocalData: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val normalizedIconKey = remember(selectedIconKey) {
        SettingsUiState.normalizeIconKey(selectedIconKey)
    }
    var pendingSafSourceType by remember { mutableStateOf(SourceType.STATEMENT_CSV) }
    var exportSaveMessage by remember { mutableStateOf<String?>(null) }
    var exportSaveError by remember { mutableStateOf<String?>(null) }
    var localCloudError by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = NotificationManagerCompat
            .getEnabledListenerPackages(context)
            .contains(context.packageName)
        viewModel.syncNotificationPermission(granted)
    }

    val writeExportToUri: (Uri) -> Unit = { uri ->
        val content = uiState.lastExport?.content
        if (content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("Unable to open destination file.")
            }.onSuccess {
                exportSaveMessage = "Saved to device."
                exportSaveError = null
            }.onFailure { err ->
                exportSaveMessage = null
                exportSaveError = err.message ?: "Failed to save file."
            }
        }
    }

    val createJsonDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) writeExportToUri(uri)
    }

    val createCsvDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? ->
        if (uri != null) writeExportToUri(uri)
    }

    val safDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "statement.csv"
            val mimeType = context.contentResolver.getType(uri)
            viewModel.importSafStatement(
                uri = uri.toString(),
                displayName = fileName,
                mimeType = mimeType,
                sourceType = pendingSafSourceType,
            )
        }
    }

    val aiModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = uri.lastPathSegment?.substringAfterLast('/')
            viewModel.importAiModel(uri = uri.toString(), displayName = fileName)
        }
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        viewModel.runFullScanNow()
    }

    val launchGmailOAuth: () -> Unit = {
        val activity = context.findActivity()
        if (activity == null) {
            viewModel.setSyncStatusMessage("Unable to launch Google sign-in from this screen.")
        } else {
            val provider = OAuthProvider.newBuilder("google.com")
                .setScopes(listOf("https://www.googleapis.com/auth/gmail.readonly"))
                .build()
            FirebaseAuth.getInstance()
                .startActivityForSignInWithProvider(activity, provider)
                .addOnSuccessListener { authResult ->
                    val oauth = authResult.credential as? OAuthCredential
                    oauth?.idToken?.takeIf { it.isNotBlank() }?.let { idToken ->
                        viewModel.signInWithGoogleIdToken(idToken)
                    }
                    val accessToken = oauth?.accessToken
                    if (!accessToken.isNullOrBlank()) {
                        viewModel.connectGmailWithToken(accessToken)
                    } else {
                        viewModel.setSyncStatusMessage(
                            "Google sign-in succeeded, but no Gmail access token was returned.",
                        )
                    }
                }
                .addOnFailureListener { err ->
                    viewModel.setSyncStatusMessage(
                        formatGoogleAuthError(err, "Unable to connect Gmail right now."),
                    )
                }
        }
    }

    SettingsContent(
        uiState = uiState,
        themeMode = themeMode,
        onSelectThemeMode = onSelectThemeMode,
        selectedIconKey = normalizedIconKey,
        onSelectIcon = onSelectIcon,
        onRestoreDefaultIcon = onRestoreDefaultIcon,
        onToggleBiometricLock = { enabled ->
            if (enabled && !BiometricLockManager().canAuthenticate(context)) {
                viewModel.reportBiometricUnavailable()
            } else {
                viewModel.clearBiometricError()
                viewModel.setBiometricLockEnabled(enabled)
            }
        },
        onClearBiometricError = viewModel::clearBiometricError,
        onSelectInactivityTimeout = viewModel::setInactivityTimeoutMs,
        onTogglePrivacyScreen = viewModel::setPrivacyScreenEnabled,
        onExportJson = {
            exportSaveMessage = null
            exportSaveError = null
            viewModel.exportJson()
        },
        onExportCsv = {
            exportSaveMessage = null
            exportSaveError = null
            viewModel.exportTransactionsCsv()
        },
        onSaveExportToDevice = { confirmation ->
            val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(Date(confirmation.exportedAtMs))
            val suggestedName = "moneflect-export-$timestamp.${confirmation.format.fileExtension}"
            when (confirmation.format) {
                ExportFormat.JSON -> createJsonDocumentLauncher.launch(suggestedName)
                ExportFormat.CSV -> createCsvDocumentLauncher.launch(suggestedName)
            }
        },
        onShareExport = { confirmation ->
            runCatching {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Moneflect ${confirmation.format.label}")
                    putExtra(Intent.EXTRA_TEXT, confirmation.content)
                }
                context.startActivity(
                    Intent.createChooser(shareIntent, "Share ${confirmation.format.label}"),
                )
            }.onFailure { err ->
                exportSaveError = err.message ?: "Unable to share export."
            }
        },
        exportSaveMessage = exportSaveMessage,
        exportSaveError = exportSaveError,
        onClearExportStatus = {
            exportSaveMessage = null
            exportSaveError = null
            viewModel.clearExportStatus()
        },
        onToggleDataSource = { sourceType, enabled ->
            if (sourceType == SourceType.GMAIL && enabled && !viewModel.hasGmailAccessToken()) {
                launchGmailOAuth()
            } else if (sourceType == SourceType.NOTIFICATION && enabled) {
                val granted = NotificationManagerCompat
                    .getEnabledListenerPackages(context)
                    .contains(context.packageName)
                viewModel.toggleDataSource(
                    sourceType = sourceType,
                    enabled = true,
                    permissionStatus = if (granted) PermissionStatus.GRANTED else PermissionStatus.DENIED,
                )
                if (!granted) {
                    viewModel.setSyncStatusMessage(
                        "Enable Notification Access for Moneflect in Android Settings, then return here.",
                    )
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                        )
                    }
                }
            } else {
                viewModel.toggleDataSource(sourceType = sourceType, enabled = enabled)
            }
        },
        onSyncDataSource = { sourceType ->
            when (sourceType) {
                SourceType.GMAIL -> {
                    if (!viewModel.hasGmailAccessToken()) {
                        launchGmailOAuth()
                    } else {
                        viewModel.syncDataSource(SourceType.GMAIL)
                    }
                }
                SourceType.STATEMENT_CSV -> {
                    pendingSafSourceType = SourceType.STATEMENT_CSV
                    safDocumentLauncher.launch(arrayOf("text/csv", "text/comma-separated-values"))
                }
                SourceType.STATEMENT_PDF, SourceType.CIBIL_PDF -> {
                    pendingSafSourceType = sourceType
                    safDocumentLauncher.launch(arrayOf("application/pdf"))
                }
                else -> viewModel.syncDataSource(sourceType)
            }
        },
        onClearSyncStatusMessage = viewModel::clearSyncStatusMessage,
        onRunFullScanNow = {
            val hasSmsPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS,
            ) == PackageManager.PERMISSION_GRANTED
            if (hasSmsPermission) {
                viewModel.runFullScanNow()
            } else {
                smsPermissionLauncher.launch(Manifest.permission.READ_SMS)
            }
        },
        onSetAiEnabled = viewModel::setAiEnabled,
        onSetAiWifiOnly = viewModel::setAiWifiOnly,
        onStartAiModelDownload = viewModel::startAiModelDownload,
        onImportAiModel = { aiModelLauncher.launch(arrayOf("*/*")) },
        onOpenGemmaLicensePage = {
            runCatching {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://huggingface.co/litert-community/Gemma3-1B-IT"),
                    ),
                )
            }
        },
        onCancelAiModelDownload = viewModel::cancelAiModelDownload,
        onDeleteAiModel = viewModel::deleteAiModel,
        onClearAiStatusMessage = viewModel::clearAiStatusMessage,
        onSignInWithGoogle = {
            localCloudError = null
            val activity = context.findActivity()
            if (activity == null) {
                localCloudError = "Unable to launch Google sign-in from this screen."
            } else {
                val provider = OAuthProvider.newBuilder("google.com").build()
                FirebaseAuth.getInstance()
                    .startActivityForSignInWithProvider(activity, provider)
                    .addOnSuccessListener { authResult ->
                        val idToken = (authResult.credential as? OAuthCredential)?.idToken
                        if (!idToken.isNullOrBlank()) {
                            viewModel.signInWithGoogleIdToken(idToken)
                        } else {
                            viewModel.refreshCloudStatus()
                        }
                    }
                    .addOnFailureListener { err ->
                        localCloudError = formatGoogleAuthError(err, "Google sign-in failed.")
                    }
            }
        },
        localCloudError = localCloudError,
        onRunCloudBackup = viewModel::runCloudBackup,
        onRestoreLatestCloudBackup = { backupId, secret ->
            viewModel.restoreLatestCloudBackup(
                recoverySecret = secret,
                backupId = backupId,
            )
        },
        onDeleteAllCloudBackups = viewModel::deleteAllCloudBackups,
        onDisconnectCloudAccount = viewModel::disconnectCloudAccount,
        onClearLocalData = onClearLocalData,
        onSelectBackupSchedule = { freq ->
            viewModel.setBackupSchedule(freq) { applied ->
                val scheduler = BackupWorkScheduler(context)
                val hrs = applied.intervalHours
                if (hrs == null) {
                    scheduler.cancelPeriodic()
                } else {
                    scheduler.schedulePeriodic(BackupScheduleConfig(enabled = true, intervalHours = hrs))
                }
            }
        },
        onCheckForOtaUpdate = viewModel::checkForOtaUpdate,
        onDownloadOtaUpdate = viewModel::downloadOtaUpdate,
        onInstallOtaUpdate = viewModel::installOtaUpdate,
        onClearCloudMessages = {
            localCloudError = null
            viewModel.clearCloudMessages()
        },
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
private fun SettingsContent(
    uiState: SettingsUiState,
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    selectedIconKey: String,
    onSelectIcon: (String) -> Unit,
    onRestoreDefaultIcon: () -> Unit,
    onToggleBiometricLock: (Boolean) -> Unit,
    onClearBiometricError: () -> Unit,
    onSelectInactivityTimeout: (Long) -> Unit,
    onTogglePrivacyScreen: (Boolean) -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onSaveExportToDevice: (ExportConfirmation) -> Unit,
    onShareExport: (ExportConfirmation) -> Unit,
    exportSaveMessage: String?,
    exportSaveError: String?,
    onClearExportStatus: () -> Unit,
    onToggleDataSource: (SourceType, Boolean) -> Unit,
    onSyncDataSource: (SourceType) -> Unit,
    onClearSyncStatusMessage: () -> Unit,
    onRunFullScanNow: () -> Unit,
    onSetAiEnabled: (Boolean) -> Unit,
    onSetAiWifiOnly: (Boolean) -> Unit,
    onStartAiModelDownload: (String?) -> Unit,
    onImportAiModel: () -> Unit,
    onOpenGemmaLicensePage: () -> Unit,
    onCancelAiModelDownload: () -> Unit,
    onDeleteAiModel: () -> Unit,
    onClearAiStatusMessage: () -> Unit,
    onSignInWithGoogle: () -> Unit,
    localCloudError: String?,
    onRunCloudBackup: (String) -> Unit,
    onRestoreLatestCloudBackup: (String?, String?) -> Unit,
    onDeleteAllCloudBackups: () -> Unit,
    onDisconnectCloudAccount: () -> Unit,
    onClearLocalData: () -> Unit,
    onSelectBackupSchedule: (BackupScheduleFrequency) -> Unit,
    onCheckForOtaUpdate: () -> Unit,
    onDownloadOtaUpdate: (OtaReleaseManifest) -> Unit,
    onInstallOtaUpdate: (File) -> Unit,
    onClearCloudMessages: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var appearanceExpanded by rememberSaveable { mutableStateOf(true) }
    var dataSourcesExpanded by rememberSaveable { mutableStateOf(false) }
    var aiExpanded by rememberSaveable { mutableStateOf(false) }
    var cloudExpanded by rememberSaveable { mutableStateOf(false) }
    var privacyExpanded by rememberSaveable { mutableStateOf(false) }
    var exportExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val otaState = uiState.cloudBackupStatus.otaState
        if (otaState is OtaUpgradeState.UpdateAvailable ||
            otaState is OtaUpgradeState.Downloading ||
            otaState is OtaUpgradeState.Verifying ||
            otaState is OtaUpgradeState.ReadyToInstall
        ) {
            item(key = "ota_banner") {
                SectionCard(
                    title = when (otaState) {
                        is OtaUpgradeState.UpdateAvailable -> "Update Available (${otaState.manifest.versionName})"
                        is OtaUpgradeState.ReadyToInstall -> "Update Ready (${otaState.manifest.versionName})"
                        is OtaUpgradeState.Downloading -> "Downloading Update..."
                        is OtaUpgradeState.Verifying -> "Verifying Update..."
                        else -> "App Update"
                    },
                    subtitle = when (otaState) {
                        is OtaUpgradeState.UpdateAvailable -> otaState.manifest.releaseNotes
                        is OtaUpgradeState.ReadyToInstall -> "Tap Install to update your app."
                        else -> "Please keep the app open until verification finishes."
                    },
                    trailing = {
                        when (otaState) {
                            is OtaUpgradeState.UpdateAvailable -> {
                                Button(
                                    onClick = { onDownloadOtaUpdate(otaState.manifest) },
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Download", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            is OtaUpgradeState.ReadyToInstall -> {
                                Button(
                                    onClick = { onInstallOtaUpdate(otaState.apkFile) },
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Install", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            is OtaUpgradeState.Downloading, is OtaUpgradeState.Verifying -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                            else -> Unit
                        }
                    },
                ) {}
            }
        }

        item(key = "appearance") {
            AppearanceSection(
                themeMode = themeMode,
                onSelectThemeMode = onSelectThemeMode,
                selectedIconKey = selectedIconKey,
                onSelectIcon = onSelectIcon,
                onRestoreDefaultIcon = onRestoreDefaultIcon,
                expanded = appearanceExpanded,
                onToggleExpanded = { appearanceExpanded = !appearanceExpanded },
            )
        }

        item(key = "data_sources") {
            DataSourcesSection(
                uiState = uiState,
                onToggleDataSource = onToggleDataSource,
                onSyncDataSource = onSyncDataSource,
                onClearSyncStatusMessage = onClearSyncStatusMessage,
                onRunFullScanNow = onRunFullScanNow,
                expanded = dataSourcesExpanded,
                onToggleExpanded = { dataSourcesExpanded = !dataSourcesExpanded },
            )
        }

        item(key = "on_device_ai") {
            OnDeviceAiSection(
                uiState = uiState,
                onSetAiEnabled = onSetAiEnabled,
                onSetAiWifiOnly = onSetAiWifiOnly,
                onStartAiModelDownload = onStartAiModelDownload,
                onImportAiModel = onImportAiModel,
                onOpenGemmaLicensePage = onOpenGemmaLicensePage,
                onCancelAiModelDownload = onCancelAiModelDownload,
                onDeleteAiModel = onDeleteAiModel,
                onClearAiStatusMessage = onClearAiStatusMessage,
                expanded = aiExpanded,
                onToggleExpanded = { aiExpanded = !aiExpanded },
            )
        }

        item(key = "cloud_backup_updates") {
            CloudBackupAndUpdatesSection(
                uiState = uiState,
                onSignInWithGoogle = onSignInWithGoogle,
                localCloudError = localCloudError,
                onRunCloudBackup = onRunCloudBackup,
                onRestoreLatestCloudBackup = onRestoreLatestCloudBackup,
                onDeleteAllCloudBackups = onDeleteAllCloudBackups,
                onDisconnectCloudAccount = onDisconnectCloudAccount,
                onSelectBackupSchedule = onSelectBackupSchedule,
                onCheckForOtaUpdate = onCheckForOtaUpdate,
                onDownloadOtaUpdate = onDownloadOtaUpdate,
                onInstallOtaUpdate = onInstallOtaUpdate,
                onClearCloudMessages = onClearCloudMessages,
                expanded = cloudExpanded,
                onToggleExpanded = { cloudExpanded = !cloudExpanded },
            )
        }

        item(key = "privacy_security") {
            PrivacyAndSecuritySection(
                uiState = uiState,
                onToggleBiometricLock = onToggleBiometricLock,
                onClearBiometricError = onClearBiometricError,
                onSelectInactivityTimeout = onSelectInactivityTimeout,
                onTogglePrivacyScreen = onTogglePrivacyScreen,
                onClearLocalData = onClearLocalData,
                expanded = privacyExpanded,
                onToggleExpanded = { privacyExpanded = !privacyExpanded },
            )
        }

        item(key = "local_data_export") {
            LocalDataAndExportSection(
                uiState = uiState,
                onExportJson = onExportJson,
                onExportCsv = onExportCsv,
                onSaveExportToDevice = onSaveExportToDevice,
                onShareExport = onShareExport,
                exportSaveMessage = exportSaveMessage,
                exportSaveError = exportSaveError,
                onClearExportStatus = onClearExportStatus,
                expanded = exportExpanded,
                onToggleExpanded = { exportExpanded = !exportExpanded },
            )
        }

        item(key = "footer") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Stored privately on your phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
                TextButton(onClick = onBack) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSection(
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    selectedIconKey: String,
    onSelectIcon: (String) -> Unit,
    onRestoreDefaultIcon: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val activeIcon = remember(selectedIconKey) {
        SettingsUiState.AppIconGallery.firstOrNull { it.key == selectedIconKey }
            ?: SettingsUiState.AppIconGallery.first()
    }
    val isDefaultIcon = selectedIconKey == SettingsUiState.DEFAULT_ICON_KEY

    SectionCard(
        title = "Appearance",
        subtitle = "Theme preference and launcher icon",
        collapsible = true,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
    ) {
        Text(
            text = "Theme",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )

        ThemeModeSelector(
            selectedMode = themeMode,
            onSelectMode = onSelectThemeMode,
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MoneflectThemeTokens.extendedColors.divider,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                LauncherIconBadge(
                    iconKey = activeIcon.key,
                    sizeDp = 44,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "App icon",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (isDefaultIcon) {
                            "${activeIcon.label} (Default)"
                        } else {
                            "Active: ${activeIcon.label}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MoneflectThemeTokens.extendedColors.mutedText,
                    )
                }
            }

            TextButton(
                onClick = onRestoreDefaultIcon,
                enabled = !isDefaultIcon,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Restore,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Restore default",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsUiState.AppIconGallery.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowItems.forEach { item ->
                        AppIconOptionTile(
                            item = item,
                            isSelected = item.key == selectedIconKey,
                            onClick = { onSelectIcon(item.key) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeModeSelector(
    selectedMode: ThemeMode,
    onSelectMode: (ThemeMode) -> Unit,
) {
    val options = remember {
        listOf(
            Triple(ThemeMode.LIGHT, "Light", Icons.Rounded.LightMode),
            Triple(ThemeMode.DARK, "Dark", Icons.Rounded.DarkMode),
            Triple(ThemeMode.SYSTEM, "Follow System", Icons.Rounded.SettingsBrightness),
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MoneflectThemeTokens.extendedColors.divider),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { (mode, label, icon) ->
                val isSelected = mode == selectedMode
                val containerColor = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.Transparent
                }
                val contentColor = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .semantics { selected = isSelected }
                        .clickable(role = Role.RadioButton) { onSelectMode(mode) },
                    shape = RoundedCornerShape(10.dp),
                    color = containerColor,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIconOptionTile(
    item: SettingsAppIconItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MoneflectThemeTokens.extendedColors.divider
    }
    val labelColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .semantics { selected = isSelected }
            .clickable(role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LauncherIconBadge(
                    iconKey = item.key,
                    sizeDp = 42,
                )
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = labelColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LauncherIconBadge(
    iconKey: String,
    sizeDp: Int,
    modifier: Modifier = Modifier,
) {
    val (bgColor, accentColor) = launcherIconPalette(iconKey)
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size((sizeDp * 0.72f).dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = launcherIconVector(iconKey),
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size((sizeDp * 0.5f).dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrivacyAndSecuritySection(
    uiState: SettingsUiState,
    onToggleBiometricLock: (Boolean) -> Unit,
    onClearBiometricError: () -> Unit,
    onSelectInactivityTimeout: (Long) -> Unit,
    onTogglePrivacyScreen: (Boolean) -> Unit,
    onClearLocalData: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    var showClearLocalDataDialog by remember { mutableStateOf(false) }
    SectionCard(
        title = "Privacy & Security",
        subtitle = "Local encryption, biometric lock, and screen privacy",
        collapsible = true,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
    ) {
        // Encrypted SQLCipher DB status badge
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = if (uiState.isDatabaseEncrypted) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            },
            border = BorderStroke(1.dp, MoneflectThemeTokens.extendedColors.divider),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = if (uiState.isDatabaseEncrypted) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Device Encryption",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (uiState.isDatabaseEncrypted) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                        )
                        Text(
                            text = if (uiState.isDatabaseEncrypted) {
                                "Protected with your device's hardware security"
                            } else {
                                "Hardware encryption is currently turned off"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (uiState.isDatabaseEncrypted) {
                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                            },
                        )
                    }
                }

                StatusPillBadge(
                    label = if (uiState.isDatabaseEncrypted) "Active" else "Off",
                    isActive = uiState.isDatabaseEncrypted,
                )
            }
        }

        // Biometric / device credential lock toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Biometric & device lock",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Require fingerprint, face unlock, or phone PIN to open the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
            }
            Switch(
                checked = uiState.biometricLockEnabled,
                onCheckedChange = onToggleBiometricLock,
            )
        }

        SettingsAnimatedBanner(visible = uiState.biometricError != null, reducedMotion = reducedMotion) {
            uiState.biometricError?.let { errorMessage ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearBiometricError,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss biometric error",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        // Inactivity timeout selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Inactivity timeout",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (uiState.biometricLockEnabled) "Active" else "Enable lock to enforce",
                    style = MaterialTheme.typography.labelSmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsUiState.InactivityTimeoutOptions.forEach { option ->
                    val isSelected = uiState.inactivityTimeoutMs == option.durationMs
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .semantics { selected = isSelected }
                            .clickable(role = Role.RadioButton) {
                                onSelectInactivityTimeout(option.durationMs)
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MoneflectThemeTokens.extendedColors.divider
                            },
                        ),
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)

        // FLAG_SECURE privacy-safe app-switcher status & toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Privacy Shield",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "Hide balances in app switcher and block screenshots.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
                StatusPillBadge(
                    label = if (uiState.privacyScreenEnabled) "Active" else "Off",
                    isActive = uiState.privacyScreenEnabled,
                )
            }
            Switch(
                checked = uiState.privacyScreenEnabled,
                onCheckedChange = onTogglePrivacyScreen,
            )
        }

        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { showClearLocalDataDialog = true }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Clear Local Data",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "Erase all local transactions, accounts, and cached data on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
            }
            TextButton(
                onClick = { showClearLocalDataDialog = true },
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text("Clear", style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    if (showClearLocalDataDialog) {
        AlertDialog(
            onDismissRequest = { showClearLocalDataDialog = false },
            title = { Text("Clear Local Data?") },
            text = {
                Text(
                    text = "This permanently erases all local transactions, accounts, and cached records on this device. Cloud backups are not deleted.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearLocalDataDialog = false
                        onClearLocalData()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Clear Data")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLocalDataDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun LocalDataAndExportSection(
    uiState: SettingsUiState,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onSaveExportToDevice: (ExportConfirmation) -> Unit,
    onShareExport: (ExportConfirmation) -> Unit,
    exportSaveMessage: String?,
    exportSaveError: String?,
    onClearExportStatus: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    SectionCard(
        title = "Export Your Data",
        subtitle = "Save a private copy of your financial records",
        collapsible = true,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onExportJson,
                enabled = !uiState.isExporting,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                if (uiState.isExporting && uiState.activeExportFormat == ExportFormat.JSON) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Backup File",
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            OutlinedButton(
                onClick = onExportCsv,
                enabled = !uiState.isExporting,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                if (uiState.isExporting && uiState.activeExportFormat == ExportFormat.CSV) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.TableChart,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Spreadsheet (CSV)",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        SettingsAnimatedBanner(visible = uiState.lastExport != null, reducedMotion = reducedMotion) {
            uiState.lastExport?.let { confirmation ->
                ExportConfirmationBanner(
                    confirmation = confirmation,
                    saveMessage = exportSaveMessage,
                    saveError = exportSaveError,
                    onSaveToDevice = { onSaveExportToDevice(confirmation) },
                    onShare = { onShareExport(confirmation) },
                    onDismiss = onClearExportStatus,
                )
            }
        }

        SettingsAnimatedBanner(visible = uiState.exportError != null, reducedMotion = reducedMotion) {
            uiState.exportError?.let { errorMessage ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearExportStatus,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss export error",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportConfirmationBanner(
    confirmation: ExportConfirmation,
    saveMessage: String?,
    saveError: String?,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val formattedTime = remember(confirmation.exportedAtMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(confirmation.exportedAtMs))
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${confirmation.format.label} ready to save or share",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = "${confirmation.recordHint} · ${formatByteSize(confirmation.byteCount)} · $formattedTime",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss export confirmation",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSaveToDevice,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save to Device", style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (!saveMessage.isNullOrBlank()) {
                Text(
                    text = saveMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            if (!saveError.isNullOrBlank()) {
                Text(
                    text = saveError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun StatusPillBadge(
    label: String,
    isActive: Boolean,
) {
    val bgColor = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (isActive) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

private fun launcherIconVector(iconKey: String): ImageVector = when (iconKey) {
    "growth" -> Icons.AutoMirrored.Rounded.TrendingUp
    "wallet" -> Icons.Rounded.AccountBalanceWallet
    "analytics" -> Icons.Rounded.Insights
    "layers" -> Icons.Rounded.Layers
    "continuity" -> Icons.Rounded.AllInclusive
    "stack" -> Icons.Rounded.StackedBarChart
    else -> Icons.AutoMirrored.Rounded.TrendingUp
}

private fun launcherIconPalette(iconKey: String): Pair<Color, Color> = when (iconKey) {
    "growth" -> LightPrimary to LightBackground
    "wallet", "layers", "stack" -> Color(0xFF1D3C2B) to LightSecondary
    else -> Color(0xFF2E5942) to LightBackground
}

private fun formatByteSize(bytes: Int): String = formatByteSize(bytes.toLong())

private fun formatByteSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}

@Composable
private fun DataSourcesSection(
    uiState: SettingsUiState,
    onToggleDataSource: (SourceType, Boolean) -> Unit,
    onSyncDataSource: (SourceType) -> Unit,
    onClearSyncStatusMessage: () -> Unit,
    onRunFullScanNow: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val sources = remember(uiState.dataSources) {
        if (uiState.dataSources.isNotEmpty()) {
            uiState.dataSources.filter { it.sourceType != SourceType.MANUAL }
        } else {
            listOf(
                DataSourceSummary(
                    sourceType = SourceType.GMAIL,
                    label = "Gmail Alerts",
                    isEnabled = false,
                    permissionStatus = PermissionStatus.NOT_REQUESTED,
                    syncStatus = SyncStatus.DISABLED,
                ),
                DataSourceSummary(
                    sourceType = SourceType.NOTIFICATION,
                    label = "Notification Access",
                    isEnabled = false,
                    permissionStatus = PermissionStatus.NOT_REQUESTED,
                    syncStatus = SyncStatus.DISABLED,
                ),
                DataSourceSummary(
                    sourceType = SourceType.STATEMENT_CSV,
                    label = "Bank Statement (CSV)",
                    isEnabled = true,
                    permissionStatus = PermissionStatus.GRANTED,
                    syncStatus = SyncStatus.IDLE,
                ),
                DataSourceSummary(
                    sourceType = SourceType.STATEMENT_PDF,
                    label = "Bank Statement (PDF)",
                    isEnabled = true,
                    permissionStatus = PermissionStatus.GRANTED,
                    syncStatus = SyncStatus.IDLE,
                ),
                DataSourceSummary(
                    sourceType = SourceType.CIBIL_PDF,
                    label = "Credit Report (PDF)",
                    isEnabled = true,
                    permissionStatus = PermissionStatus.GRANTED,
                    syncStatus = SyncStatus.IDLE,
                ),
            )
        }
    }
    val reducedMotion = MoneflectThemeTokens.isReducedMotion

    SectionCard(
        title = "Data Sources & Sync",
        subtitle = "Bank emails, notifications, and statement imports",
        collapsible = true,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
    ) {
        Button(
            onClick = onRunFullScanNow,
            enabled = !uiState.isSyncingSources,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Sync,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (uiState.isSyncingSources) "Scanning..." else "Full Scan Now",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        sources.forEachIndexed { index, source ->
            if (index > 0) {
                HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = source.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val lastSyncLabel = source.lastSyncAtEpochMillis?.let { ts ->
                        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(ts))
                    } ?: "Never synced"
                    val isSaf = source.sourceType == SourceType.STATEMENT_CSV ||
                        source.sourceType == SourceType.STATEMENT_PDF ||
                        source.sourceType == SourceType.CIBIL_PDF
                    val friendlyStatus = when {
                        isSaf -> "Ready to import"
                        source.syncStatus == SyncStatus.SYNCING -> "Syncing..."
                        source.syncStatus == SyncStatus.FAILED -> "Needs attention"
                        source.isEnabled && source.permissionStatus == PermissionStatus.GRANTED ->
                            "Connected · $lastSyncLabel"
                        source.isEnabled && source.permissionStatus == PermissionStatus.DENIED ->
                            "Permission needed"
                        else -> "Turned off"
                    }
                    Text(
                        text = friendlyStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MoneflectThemeTokens.extendedColors.mutedText,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isSafSource = source.sourceType == SourceType.STATEMENT_CSV ||
                        source.sourceType == SourceType.STATEMENT_PDF ||
                        source.sourceType == SourceType.CIBIL_PDF
                    if (source.sourceType == SourceType.GMAIL || isSafSource) {
                        OutlinedButton(
                            onClick = { onSyncDataSource(source.sourceType) },
                            enabled = !uiState.isSyncingSources && (isSafSource || source.isEnabled),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isSafSource) "Import" else "Sync Now",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    if (!isSafSource) {
                        Switch(
                            checked = source.isEnabled,
                            onCheckedChange = { enabled -> onToggleDataSource(source.sourceType, enabled) },
                        )
                    }
                }
            }
        }

        SettingsAnimatedBanner(visible = uiState.syncStatusMessage != null, reducedMotion = reducedMotion) {
            uiState.syncStatusMessage?.let { message ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearSyncStatusMessage,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss sync status",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnDeviceAiSection(
    uiState: SettingsUiState,
    onSetAiEnabled: (Boolean) -> Unit,
    onSetAiWifiOnly: (Boolean) -> Unit,
    onStartAiModelDownload: (String?) -> Unit,
    onImportAiModel: () -> Unit,
    onOpenGemmaLicensePage: () -> Unit,
    onCancelAiModelDownload: () -> Unit,
    onDeleteAiModel: () -> Unit,
    onClearAiStatusMessage: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    var hfTokenInput by remember { mutableStateOf("") }
    var showTokenField by remember { mutableStateOf(false) }
    val modelState = uiState.aiModelState
    val statusBadge = when (modelState) {
        is ModelDownloadState.Ready -> "Ready"
        is ModelDownloadState.Downloading -> "Downloading"
        is ModelDownloadState.Verifying -> "Verifying"
        is ModelDownloadState.WaitingForWifi -> "Waiting for Wi-Fi"
        is ModelDownloadState.Failed -> "Failed"
        is ModelDownloadState.Cancelled -> "Cancelled"
        is ModelDownloadState.NotInstalled, is ModelDownloadState.DeclinedByUser, null -> "Not installed"
    }

    SectionCard(
        title = "Smart Categorization",
        subtitle = "Helps sort tricky transactions automatically on your phone.",
        collapsible = true,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        trailing = {
            StatusPillBadge(
                label = statusBadge,
                isActive = modelState is ModelDownloadState.Ready,
            )
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Psychology,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Automatic sorting",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Runs privately on your phone without sending data.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MoneflectThemeTokens.extendedColors.mutedText,
                    )
                }
            }
            Switch(
                checked = uiState.aiEnabled,
                onCheckedChange = onSetAiEnabled,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Download over Wi-Fi only",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Switch(
                checked = uiState.aiWifiOnly,
                onCheckedChange = onSetAiWifiOnly,
            )
        }

        if (modelState is ModelDownloadState.Downloading) {
            val pct = (modelState.progressFraction * 100.0).toInt().coerceIn(0, 100)
            if (reducedMotion) {
                Text(
                    text = "Downloading language model: $pct%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                LinearProgressIndicator(
                    progress = { modelState.progressFraction.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (modelState is ModelDownloadState.Failed) {
            Text(
                text = modelState.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (modelState) {
                is ModelDownloadState.Downloading, is ModelDownloadState.Verifying -> {
                    OutlinedButton(
                        onClick = onCancelAiModelDownload,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Cancel download", style = MaterialTheme.typography.labelLarge)
                    }
                }

                is ModelDownloadState.Ready -> {
                    OutlinedButton(
                        onClick = onDeleteAiModel,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Delete model", style = MaterialTheme.typography.labelLarge)
                    }
                }

                else -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (showTokenField) {
                            OutlinedTextField(
                                value = hfTokenInput,
                                onValueChange = { hfTokenInput = it },
                                label = { Text("Hugging Face token (optional)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { onStartAiModelDownload(hfTokenInput.takeIf { it.isNotBlank() }) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = onImportAiModel,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Import File", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(onClick = onOpenGemmaLicensePage) {
                                Text("Accept Gemma License", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(onClick = { showTokenField = !showTokenField }) {
                                Text(
                                    text = if (showTokenField) "Hide token" else "Use HF token",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        SettingsAnimatedBanner(visible = uiState.aiStatusMessage != null, reducedMotion = reducedMotion) {
            uiState.aiStatusMessage?.let { message ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearAiStatusMessage,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss AI status",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudBackupAndUpdatesSection(
    uiState: SettingsUiState,
    onSignInWithGoogle: () -> Unit,
    localCloudError: String?,
    onRunCloudBackup: (String) -> Unit,
    onRestoreLatestCloudBackup: (String?, String?) -> Unit,
    onDeleteAllCloudBackups: () -> Unit,
    onDisconnectCloudAccount: () -> Unit,
    onSelectBackupSchedule: (BackupScheduleFrequency) -> Unit,
    onCheckForOtaUpdate: () -> Unit,
    onDownloadOtaUpdate: (OtaReleaseManifest) -> Unit,
    onInstallOtaUpdate: (File) -> Unit,
    onClearCloudMessages: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val cloud = uiState.cloudBackupStatus
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    var showBackupSecretDialog by remember { mutableStateOf(false) }
    var showRestoreSecretDialog by remember { mutableStateOf(false) }
    var showDeleteCloudBackupsDialog by remember { mutableStateOf(false) }
    var secretInput by remember { mutableStateOf("") }

    SectionCard(
        title = "Cloud Backup & Updates",
        subtitle = "Encrypted cloud backup and app updates",
        collapsible = true,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        trailing = {
            StatusPillBadge(
                label = if (cloud.isSignedIn) "Connected" else "Offline",
                isActive = cloud.isSignedIn,
            )
        },
    ) {
        Text(
            text = if (cloud.isSignedIn) {
                "${cloud.userEmail ?: "Signed in"} · ${cloud.cloudBackups.size} cloud backup(s)"
            } else {
                "Sign in to turn on encrypted cloud backups."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MoneflectThemeTokens.extendedColors.mutedText,
        )

        if (!cloud.isSignedIn) {
            Button(
                onClick = onSignInWithGoogle,
                enabled = !cloud.isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Sign in with Google", style = MaterialTheme.typography.labelLarge)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    secretInput = ""
                    showBackupSecretDialog = true
                },
                enabled = cloud.isSignedIn && !cloud.isBusy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudUpload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Backup Now", style = MaterialTheme.typography.labelLarge)
            }

            OutlinedButton(
                onClick = {
                    secretInput = ""
                    showRestoreSecretDialog = true
                },
                enabled = cloud.isSignedIn && !cloud.isBusy && cloud.cloudBackups.isNotEmpty(),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudDownload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Restore", style = MaterialTheme.typography.labelLarge)
            }
        }

        if (cloud.isSignedIn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDisconnectCloudAccount,
                    enabled = !cloud.isBusy,
                ) {
                    Text("Disconnect cloud account", style = MaterialTheme.typography.labelMedium)
                }

                TextButton(
                    onClick = { showDeleteCloudBackupsDialog = true },
                    enabled = cloud.isSignedIn && !cloud.isBusy && cloud.cloudBackups.isNotEmpty(),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete Cloud Backups", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Automatic Backup",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BackupScheduleFrequency.entries.forEach { freq ->
                    FilterChip(
                        selected = uiState.backupSchedule == freq,
                        onClick = { onSelectBackupSchedule(freq) },
                        label = {
                            Text(
                                text = freq.label,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }
            Text(
                text = "Daily phone scan runs automatically at 12:00 PM.",
                style = MaterialTheme.typography.bodySmall,
                color = MoneflectThemeTokens.extendedColors.mutedText,
            )
        }

        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "App Updates",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val otaLabel = when (val ota = cloud.otaState) {
                    OtaUpgradeState.Idle -> "Check for verified new versions"
                    OtaUpgradeState.Checking -> "Checking for updates..."
                    OtaUpgradeState.UpToDate -> "You are on the latest version"
                    is OtaUpgradeState.UpdateAvailable -> "Update available: v${ota.manifest.versionName}"
                    is OtaUpgradeState.Downloading -> "Downloading update..."
                    is OtaUpgradeState.Verifying -> "Verifying update..."
                    is OtaUpgradeState.ReadyToInstall -> "Verified v${ota.manifest.versionName} ready to install"
                    is OtaUpgradeState.Error -> ota.message
                }
                Text(
                    text = otaLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (cloud.otaState is OtaUpgradeState.Error) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MoneflectThemeTokens.extendedColors.mutedText
                    },
                )
            }

            when (val ota = cloud.otaState) {
                is OtaUpgradeState.UpdateAvailable -> {
                    Button(
                        onClick = { onDownloadOtaUpdate(ota.manifest) },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Download", style = MaterialTheme.typography.labelMedium)
                    }
                }

                is OtaUpgradeState.ReadyToInstall -> {
                    Button(
                        onClick = { onInstallOtaUpdate(ota.apkFile) },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Install", style = MaterialTheme.typography.labelMedium)
                    }
                }

                else -> {
                    OutlinedButton(
                        onClick = onCheckForOtaUpdate,
                        enabled = cloud.otaState !is OtaUpgradeState.Checking &&
                            cloud.otaState !is OtaUpgradeState.Downloading &&
                            cloud.otaState !is OtaUpgradeState.Verifying,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Check", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        SettingsAnimatedBanner(visible = cloud.statusMessage != null, reducedMotion = reducedMotion) {
            cloud.statusMessage?.let { status ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearCloudMessages,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss cloud status",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        val effectiveCloudError = cloud.errorMessage ?: localCloudError
        SettingsAnimatedBanner(visible = effectiveCloudError != null, reducedMotion = reducedMotion) {
            effectiveCloudError?.let { error ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearCloudMessages,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss cloud error",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showBackupSecretDialog) {
        AlertDialog(
            onDismissRequest = { showBackupSecretDialog = false },
            title = { Text("Backup Passphrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a passphrase (at least 12 characters) to protect your cloud backup.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = secretInput,
                        onValueChange = { secretInput = it },
                        label = { Text("Backup passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val value = secretInput
                        secretInput = ""
                        showBackupSecretDialog = false
                        onRunCloudBackup(value)
                    },
                    enabled = secretInput.length >= 12,
                ) {
                    Text("Backup")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBackupSecretDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showRestoreSecretDialog) {
        val sortedBackups = remember(cloud.cloudBackups) {
            cloud.cloudBackups.sortedByDescending { it.createdAtEpochMs }
        }
        var selectedBackupId by remember(showRestoreSecretDialog, sortedBackups) {
            mutableStateOf(sortedBackups.firstOrNull()?.backupId)
        }
        val dateFormatter = remember {
            SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault())
        }

        AlertDialog(
            onDismissRequest = { showRestoreSecretDialog = false },
            title = { Text("Restore Cloud Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (sortedBackups.isNotEmpty()) {
                        Text(
                            text = "Select a backup to restore:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            sortedBackups.forEachIndexed { index, backup ->
                                val isSelected = selectedBackupId == backup.backupId
                                val formattedDate = remember(backup.createdAtEpochMs) {
                                    dateFormatter.format(Date(backup.createdAtEpochMs))
                                }
                                val latestTag = if (index == 0) " (Latest)" else ""
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(role = Role.RadioButton) {
                                            selectedBackupId = backup.backupId
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    },
                                    border = BorderStroke(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MoneflectThemeTokens.extendedColors.divider
                                        },
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        RadioButton(
                                            selected = isSelected,
                                            onClick = null,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = "$formattedDate$latestTag",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "ID ${backup.backupId.take(8)} · ${formatByteSize(backup.sizeBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MoneflectThemeTokens.extendedColors.mutedText,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        text = "Optional: enter your backup passphrase if restoring on a new phone.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = secretInput,
                        onValueChange = { secretInput = it },
                        label = { Text("Backup passphrase (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val value = secretInput
                        secretInput = ""
                        showRestoreSecretDialog = false
                        onRestoreLatestCloudBackup(
                            selectedBackupId,
                            value.takeIf { it.isNotBlank() },
                        )
                    },
                ) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreSecretDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showDeleteCloudBackupsDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteCloudBackupsDialog = false },
            title = { Text("Delete All Cloud Backups?") },
            text = {
                Text(
                    text = "This permanently deletes all ${cloud.cloudBackups.size} encrypted backup(s) from your cloud storage. Your local data on this device will not be affected.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteCloudBackupsDialog = false
                        onDeleteAllCloudBackups()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Delete All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCloudBackupsDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SettingsAnimatedBanner(
    visible: Boolean,
    reducedMotion: Boolean,
    content: @Composable () -> Unit,
) {
    if (reducedMotion) {
        if (visible) {
            content()
        }
    } else {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)) +
                expandVertically(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)) +
                shrinkVertically(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)),
        ) {
            content()
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun formatGoogleAuthError(err: Throwable, fallback: String): String {
    val raw = err.message.orEmpty()
    return if (raw.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true)) {
        "Google Sign-In is not configured in Firebase Authentication yet."
    } else {
        raw.ifBlank { fallback }
    }
}
