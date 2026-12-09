package com.moneflect.app.ui.screens.settings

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StackedBarChart
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moneflect.app.ui.components.SectionCard
import com.moneflect.app.ui.theme.LightBackground
import com.moneflect.app.ui.theme.LightPrimary
import com.moneflect.app.ui.theme.LightSecondary
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import com.moneflect.app.ui.theme.ThemeMode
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
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val normalizedIconKey = remember(selectedIconKey) {
        SettingsUiState.normalizeIconKey(selectedIconKey)
    }

    SettingsContent(
        uiState = uiState,
        themeMode = themeMode,
        onSelectThemeMode = onSelectThemeMode,
        selectedIconKey = normalizedIconKey,
        onSelectIcon = onSelectIcon,
        onRestoreDefaultIcon = onRestoreDefaultIcon,
        onToggleBiometricLock = viewModel::setBiometricLockEnabled,
        onSelectInactivityTimeout = viewModel::setInactivityTimeoutMs,
        onTogglePrivacyScreen = viewModel::setPrivacyScreenEnabled,
        onExportJson = viewModel::exportJson,
        onExportCsv = viewModel::exportTransactionsCsv,
        onClearExportStatus = viewModel::clearExportStatus,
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
    onSelectInactivityTimeout: (Long) -> Unit,
    onTogglePrivacyScreen: (Boolean) -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onClearExportStatus: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "appearance") {
            AppearanceSection(
                themeMode = themeMode,
                onSelectThemeMode = onSelectThemeMode,
                selectedIconKey = selectedIconKey,
                onSelectIcon = onSelectIcon,
                onRestoreDefaultIcon = onRestoreDefaultIcon,
            )
        }

        item(key = "privacy_security") {
            PrivacyAndSecuritySection(
                uiState = uiState,
                onToggleBiometricLock = onToggleBiometricLock,
                onSelectInactivityTimeout = onSelectInactivityTimeout,
                onTogglePrivacyScreen = onTogglePrivacyScreen,
            )
        }

        item(key = "local_data_export") {
            LocalDataAndExportSection(
                uiState = uiState,
                onExportJson = onExportJson,
                onExportCsv = onExportCsv,
                onClearExportStatus = onClearExportStatus,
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
                    text = "Offline-first local ledger · Schema v${uiState.databaseSchemaVersion}",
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
) {
    val activeIcon = remember(selectedIconKey) {
        SettingsUiState.AppIconGallery.firstOrNull { it.key == selectedIconKey }
            ?: SettingsUiState.AppIconGallery.first()
    }
    val isDefaultIcon = selectedIconKey == SettingsUiState.DEFAULT_ICON_KEY

    SectionCard(
        title = "Appearance",
        subtitle = "Theme preference and launcher icon",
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
    onSelectInactivityTimeout: (Long) -> Unit,
    onTogglePrivacyScreen: (Boolean) -> Unit,
) {
    SectionCard(
        title = "Privacy & Security",
        subtitle = "Local encryption, biometric lock, and screen privacy",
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
                            text = "Encrypted SQLCipher DB",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (uiState.isDatabaseEncrypted) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                        )
                        Text(
                            text = "Android Keystore key · Schema v${uiState.databaseSchemaVersion}",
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
                    label = if (uiState.isDatabaseEncrypted) "Encrypted" else "Unencrypted",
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
                    text = "Require biometric or screen lock credential to open your ledger.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
            }
            Switch(
                checked = uiState.biometricLockEnabled,
                onCheckedChange = onToggleBiometricLock,
            )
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
                        text = "Privacy-safe app switcher",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = if (uiState.privacyScreenEnabled) {
                        "FLAG_SECURE active: balances are masked in recents and screenshots are blocked."
                    } else {
                        "FLAG_SECURE disabled: app-switcher previews and screenshots are allowed."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneflectThemeTokens.extendedColors.mutedText,
                )
                StatusPillBadge(
                    label = if (uiState.privacyScreenEnabled) "FLAG_SECURE Active" else "FLAG_SECURE Off",
                    isActive = uiState.privacyScreenEnabled,
                )
            }
            Switch(
                checked = uiState.privacyScreenEnabled,
                onCheckedChange = onTogglePrivacyScreen,
            )
        }
    }
}

@Composable
private fun LocalDataAndExportSection(
    uiState: SettingsUiState,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onClearExportStatus: () -> Unit,
) {
    SectionCard(
        title = "Local Data & Export",
        subtitle = "Export your offline ledger without encryption keys or raw message bodies",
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
                    text = "Export JSON",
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
                    text = "Export CSV",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        uiState.lastExport?.let { confirmation ->
            ExportConfirmationBanner(
                confirmation = confirmation,
                onDismiss = onClearExportStatus,
            )
        }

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

@Composable
private fun ExportConfirmationBanner(
    confirmation: ExportConfirmation,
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
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${confirmation.format.label} export complete",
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
    "connections" -> Icons.Rounded.Hub
    "security" -> Icons.Rounded.VerifiedUser
    "fourfold" -> Icons.Rounded.GridView
    "compass" -> Icons.Rounded.Explore
    "continuity" -> Icons.Rounded.AllInclusive
    "progress" -> Icons.Rounded.Speed
    "stack" -> Icons.Rounded.StackedBarChart
    "home_finance" -> Icons.Rounded.Home
    else -> Icons.AutoMirrored.Rounded.TrendingUp
}

private fun launcherIconPalette(iconKey: String): Pair<Color, Color> = when (iconKey) {
    "growth", "security", "compass", "home_finance" -> LightPrimary to LightBackground
    "wallet", "layers", "fourfold", "stack" -> Color(0xFF1D3C2B) to LightSecondary
    else -> Color(0xFF2E5942) to LightBackground
}

private fun formatByteSize(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}
