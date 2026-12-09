package com.moneflect.settings.backup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp

data class OpenSourceNotice(
    val libraryName: String,
    val licenseName: String,
    val noticeText: String,
)

data class AboutInfo(
    val appName: String = "Moneflect",
    val versionName: String = "1.0.0",
    val buildNumber: String = "1",
    val privacyPolicySummary: String = DEFAULT_PRIVACY_POLICY_SUMMARY,
    val gemmaLicenseTitle: String = "Gemma 3 1B IT Model Licence",
    val gemmaLicenseNotice: String = DEFAULT_GEMMA_LICENSE_NOTICE,
    val supportContact: String = "support@moneflect.local",
    val supportGuidance: String = "Include your app version and steps to reproduce. Never send bank statements, OTPs, or recovery secrets.",
    val openSourceNotices: List<OpenSourceNotice> = DEFAULT_OPEN_SOURCE_NOTICES,
) {
    companion object {
        const val DEFAULT_PRIVACY_POLICY_SUMMARY =
            "Moneflect stores your financial ledger locally in an encrypted SQLCipher database. " +
                "Cloud backups use client-side AES-256-GCM encryption before upload, with a key wrapped by your device keystore and your user-held recovery secret. " +
                "Plaintext financial records are never uploaded to Firebase. Cloud Firestore stores only minimal backup manifests (backup ID, timestamp, schema version, size, checksum, and verification state); therefore backups are described as client-side encrypted rather than end-to-end encrypted. " +
                "Crash reports and logs exclude message bodies, financial amounts, OTPs, tokens, and keys."

        const val DEFAULT_GEMMA_LICENSE_NOTICE =
            "Optional on-device categorization uses the quantized Gemma 3 1B IT model (LiteRT Community). " +
                "Gemma is provided under and subject to the Gemma Terms of Use found at ai.google.dev/gemma/terms, including the Gemma Prohibited Use Policy. " +
                "The model is downloaded only on explicit user action and runs entirely on-device."

        val DEFAULT_OPEN_SOURCE_NOTICES = listOf(
            OpenSourceNotice(
                libraryName = "AndroidX & Jetpack Compose",
                licenseName = "Apache License 2.0",
                noticeText = "Copyright The Android Open Source Project. Licensed under the Apache License, Version 2.0.",
            ),
            OpenSourceNotice(
                libraryName = "Kotlin & Kotlinx Coroutines / Serialization",
                licenseName = "Apache License 2.0",
                noticeText = "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors.",
            ),
            OpenSourceNotice(
                libraryName = "SQLCipher for Android",
                licenseName = "BSD-style License",
                noticeText = "Copyright Zetetic LLC. Encrypted SQLite database engine.",
            ),
            OpenSourceNotice(
                libraryName = "Bouncy Castle Crypto APIs",
                licenseName = "MIT-style Bouncy Castle License",
                noticeText = "Copyright The Legion of the Bouncy Castle Inc. Used for Argon2id key derivation.",
            ),
            OpenSourceNotice(
                libraryName = "Firebase Android SDK",
                licenseName = "Apache License 2.0",
                noticeText = "Copyright Google LLC. Authentication, Cloud Storage, Firestore, App Check, and Crashlytics.",
            ),
        )
    }
}

/**
 * Minimal, accessible About screen showing app version, privacy policy summary,
 * Gemma 3 1B IT licence notice, open-source notices, and support information.
 *
 * Uses flexible vertical layout (no fixed-height text containers) to support large
 * system font scaling, Material 3 surface/content tokens for dark/light contrast,
 * and [LocalReducedMotion] for 0ms transitions when reduced motion is enabled.
 */
@Composable
fun AboutScreen(
    info: AboutInfo = AboutInfo(),
    otaUiState: OtaUpdateUiState? = null,
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onOpenUnknownSourcesSettings: () -> Unit = {},
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val animDuration = reducedMotionDurationMillis(defaultMillis = 200, reducedMotion = reducedMotion)
    var noticesExpanded by remember { mutableStateOf(false) }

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
                        text = "About ${info.appName}",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Version ${info.versionName} (Build ${info.buildNumber})",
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

            if (otaUiState != null) {
                OtaUpdateSection(
                    uiState = otaUiState,
                    onCheckForUpdates = onCheckForUpdates,
                    onDownloadUpdate = onDownloadUpdate,
                    onInstallUpdate = onInstallUpdate,
                    onOpenUnknownSourcesSettings = onOpenUnknownSourcesSettings,
                )
            }

            AboutSectionCard(title = "Privacy & Encryption") {
                Text(
                    text = info.privacyPolicySummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            AboutSectionCard(title = info.gemmaLicenseTitle) {
                Text(
                    text = info.gemmaLicenseNotice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            AboutSectionCard(title = "Open-Source Notices") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${info.openSourceNotices.size} third-party libraries",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { noticesExpanded = !noticesExpanded }) {
                        Text(if (noticesExpanded) "Hide" else "Show")
                    }
                }

                AnimatedVisibility(
                    visible = noticesExpanded,
                    enter = fadeIn(tween(animDuration)) + expandVertically(tween(animDuration)),
                    exit = fadeOut(tween(animDuration)) + shrinkVertically(tween(animDuration)),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Spacer(modifier = Modifier.height(4.dp))
                        info.openSourceNotices.forEachIndexed { index, notice ->
                            if (index > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = notice.libraryName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = notice.licenseName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = notice.noticeText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            AboutSectionCard(title = "Support") {
                Text(
                    text = info.supportContact,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = info.supportGuidance,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AboutSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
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
}
