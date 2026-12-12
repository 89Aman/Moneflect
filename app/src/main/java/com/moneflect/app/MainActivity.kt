package com.moneflect.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.moneflect.app.di.AppContainer
import com.moneflect.app.security.BiometricLockManager
import com.moneflect.app.security.LockStatus
import com.moneflect.app.ui.icons.AppIconOption
import com.moneflect.app.ui.navigation.MoneflectShell
import com.moneflect.app.ui.navigation.PrimaryDestination
import com.moneflect.app.ui.screens.accounts.AccountsScreen
import com.moneflect.app.ui.screens.accounts.AccountsViewModel
import com.moneflect.app.ui.screens.activity.ActivityScreen
import com.moneflect.app.ui.screens.activity.ActivityViewModel
import com.moneflect.app.ui.screens.home.HomeScreen
import com.moneflect.app.ui.screens.home.HomeViewModel
import com.moneflect.app.ui.screens.insights.InsightsScreen
import com.moneflect.app.ui.screens.insights.InsightsViewModel
import com.moneflect.app.ui.screens.onboarding.OnboardingSignInScreen
import com.moneflect.app.ui.screens.settings.SettingsScreen
import com.moneflect.app.ui.screens.settings.SettingsViewModel
import com.moneflect.app.ui.theme.MoneflectTheme
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import com.moneflect.app.ui.theme.ThemeMode
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val appContainer: AppContainer
        get() = (application as MoneflectApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = appContainer
        val lockManager = container.biometricLockManager
        val themePreferences = container.themePreferences
        val settingsRepository = container.settingsRepository
        val appIconManager = container.appIconManager

        setContent {
            val themeMode by themePreferences.themeMode.collectAsStateWithLifecycle(
                initialValue = ThemeMode.SYSTEM,
            )
            val selectedIconKey by appIconManager.selectedIconKey.collectAsStateWithLifecycle(
                initialValue = AppIconOption.DEFAULT.key,
            )
            val lockEnabledSetting by settingsRepository.observeBiometricLockEnabled()
                .collectAsStateWithLifecycle(initialValue = false)
            val inactivityTimeoutMs by settingsRepository.observeInactivityTimeoutMs()
                .collectAsStateWithLifecycle(
                    initialValue = BiometricLockManager.DEFAULT_INACTIVITY_TIMEOUT_MS,
                )
            val privacyScreenEnabled by settingsRepository.observePrivacyScreenEnabled()
                .collectAsStateWithLifecycle(initialValue = true)
            val onboardingCompleted by remember(settingsRepository) {
                settingsRepository.observeString("onboarding_completed", "false")
                    .map { it == "true" }
            }.collectAsStateWithLifecycle(initialValue = null)
            val lockState by lockManager.state.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            var isOnboardingScanning by remember { mutableStateOf(false) }
            var isHomeRefreshing by remember { mutableStateOf(false) }
            val syncScope = rememberCoroutineScope()
            val runHomeFullScan: () -> Unit = {
                if (!isHomeRefreshing) {
                    isHomeRefreshing = true
                    syncScope.launch {
                        try {
                            kotlinx.coroutines.withTimeoutOrNull(45_000L) {
                                container.part2Coordinator.runFullScanNow()
                                container.part3Coordinator.refreshStatus()
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            com.google.firebase.crashlytics.FirebaseCrashlytics.getInstance()
                                .recordException(t)
                        } finally {
                            isHomeRefreshing = false
                        }
                    }
                }
            }
            val homeSmsPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { _ ->
                runHomeFullScan()
            }

            LaunchedEffect(lockEnabledSetting) {
                lockManager.setLockEnabled(lockEnabledSetting)
            }
            LaunchedEffect(inactivityTimeoutMs) {
                lockManager.setInactivityTimeoutMs(inactivityTimeoutMs)
            }
            LaunchedEffect(privacyScreenEnabled) {
                lockManager.setPrivacyScreenEnabled(privacyScreenEnabled)
                BiometricLockManager.applyPrivacyFlagSecure(
                    window = window,
                    enabled = privacyScreenEnabled,
                )
            }

            val homeViewModel: HomeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        HomeViewModel(
                            accountRepository = container.accountRepository,
                            transactionRepository = container.transactionRepository,
                            creditCardRepository = container.creditCardRepository,
                            fixedDepositRepository = container.fixedDepositRepository,
                            insightsRepository = container.insightsRepository,
                        )
                    }
                },
            )
            val activityViewModel: ActivityViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ActivityViewModel(
                            transactionRepository = container.transactionRepository,
                            accountRepository = container.accountRepository,
                            creditCardRepository = container.creditCardRepository,
                        )
                    }
                },
            )
            val accountsViewModel: AccountsViewModel = viewModel(
                factory = AccountsViewModel.factory(
                    accountRepository = container.accountRepository,
                    creditCardRepository = container.creditCardRepository,
                    fixedDepositRepository = container.fixedDepositRepository,
                    cibilRepository = container.cibilRepository,
                    transactionRepository = container.transactionRepository,
                ),
            )
            val insightsViewModel: InsightsViewModel = viewModel(
                factory = InsightsViewModel.factory(
                    insightsRepository = container.insightsRepository,
                ),
            )
            val settingsViewModel: SettingsViewModel = viewModel(
                factory = SettingsViewModel.factory(
                    settingsRepository = container.settingsRepository,
                    localExportRepository = container.localExportRepository,
                    biometricLockManager = container.biometricLockManager,
                    isDatabaseEncrypted = true,
                    part2Coordinator = container.part2Coordinator,
                    part3Coordinator = container.part3Coordinator,
                ),
            )

            MoneflectTheme(themeMode = themeMode) {
                Box(modifier = Modifier.fillMaxSize()) {
                    when (onboardingCompleted) {
                        null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                            )
                        }

                        false -> {
                            OnboardingSignInScreen(
                                isScanning = isOnboardingScanning,
                                onGmailTokenReceived = { token ->
                                    scope.launch {
                                        container.part2Coordinator.setGmailAccessToken(token)
                                        container.part2Coordinator.setSourceEnabled(
                                            sourceType = SourceType.GMAIL,
                                            enabled = true,
                                            permissionStatus = PermissionStatus.GRANTED,
                                        )
                                    }
                                },
                                onGoogleIdTokenReceived = { idToken ->
                                    scope.launch {
                                        if (!idToken.isNullOrBlank()) {
                                            settingsRepository.setString(
                                                "google_oauth_id_token",
                                                idToken,
                                                recordAudit = false,
                                            )
                                            container.part3Coordinator.signInWithGoogleIdToken(idToken)
                                        } else {
                                            container.part3Coordinator.refreshStatus()
                                        }
                                    }
                                },
                                onAllowAllAndScanNow = {
                                    if (!isOnboardingScanning) {
                                        isOnboardingScanning = true
                                        syncScope.launch {
                                            try {
                                                container.part2Coordinator.runFullScanNow()
                                                container.part3Coordinator.refreshStatus()
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (t: Throwable) {
                                                com.google.firebase.crashlytics.FirebaseCrashlytics.getInstance()
                                                    .recordException(t)
                                            } finally {
                                                settingsRepository.setString(
                                                    "onboarding_completed",
                                                    "true",
                                                    recordAudit = false,
                                                )
                                                isOnboardingScanning = false
                                            }
                                        }
                                    }
                                },
                                onContinueOffline = {
                                    scope.launch {
                                        settingsRepository.setString(
                                            "onboarding_completed",
                                            "true",
                                            recordAudit = false,
                                        )
                                    }
                                },
                                onTargetCountsSelected = { bankCount, cardCount ->
                                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        settingsRepository.setString(
                                            "expected_bank_accounts",
                                            bankCount.toString(),
                                            recordAudit = false,
                                        )
                                        settingsRepository.setString(
                                            "expected_credit_cards",
                                            cardCount.toString(),
                                            recordAudit = false,
                                        )
                                    }
                                },
                            )
                        }

                        true -> {
                            MoneflectShell(
                                themeMode = themeMode,
                                onThemeModeChange = { nextMode ->
                                    scope.launch {
                                        themePreferences.setThemeMode(nextMode)
                                        settingsRepository.setThemeMode(nextMode.name)
                                    }
                                },
                                selectedIconKey = selectedIconKey,
                                onSelectIcon = { iconKey ->
                                    scope.launch {
                                        appIconManager.selectIcon(iconKey)
                                    }
                                },
                                onRestoreDefaultIcon = {
                                    scope.launch {
                                        appIconManager.restoreDefault()
                                    }
                                },
                                homeContent = { navigateToPrimary ->
                                    HomeScreen(
                                        viewModel = homeViewModel,
                                        onNavigateToActivity = {
                                            navigateToPrimary(PrimaryDestination.ACTIVITY)
                                        },
                                        onNavigateToAccounts = {
                                            navigateToPrimary(PrimaryDestination.ACCOUNTS)
                                        },
                                        onNavigateToInsights = {
                                            navigateToPrimary(PrimaryDestination.INSIGHTS)
                                        },
                                        isRefreshing = isHomeRefreshing,
                                        onRefresh = {
                                            if (!isHomeRefreshing) {
                                                val hasSmsPermission = ContextCompat.checkSelfPermission(
                                                    this@MainActivity,
                                                    Manifest.permission.READ_SMS,
                                                ) == PackageManager.PERMISSION_GRANTED
                                                if (hasSmsPermission) {
                                                    runHomeFullScan()
                                                } else {
                                                    homeSmsPermissionLauncher.launch(Manifest.permission.READ_SMS)
                                                }
                                            }
                                        },
                                    )
                                },
                                activityContent = {
                                    ActivityScreen(viewModel = activityViewModel)
                                },
                                accountsContent = {
                                    AccountsScreen(viewModel = accountsViewModel)
                                },
                                insightsContent = {
                                    InsightsScreen(viewModel = insightsViewModel)
                                },
                                assistantContent = {
                                    val adkClient = remember { com.moneflect.app.ai.RemoteAdkAgentClient() }
                                    val assistantAgent = remember(container, settingsRepository) {
                                        com.moneflect.app.ai.AssistantToolAgent(
                                            transactionDao = container.database.transactionDao(),
                                            creditCardDao = container.database.creditCardDao(),
                                            categoryDao = container.database.categoryDao(),
                                            merchantRuleDao = container.database.merchantRuleDao(),
                                            accountDao = container.database.accountDao(),
                                            budgetDao = container.database.budgetDao(),
                                            fixedDepositDao = container.database.fixedDepositDao(),
                                            onRunFullScan = {
                                                container.part2Coordinator.runFullScanNow(forceFullScan = true)
                                            },
                                            remoteAdkClient = adkClient,
                                            adkEndpointProvider = {
                                                settingsRepository.getSetting("ai_agent_endpoint_url")
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: com.moneflect.app.ai.RemoteAdkAgentClient.DEFAULT_CLOUD_RUN_URL
                                            },
                                            adkBearerTokenProvider = {
                                                settingsRepository.getSetting("ai_agent_api_key")
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: settingsRepository.getSetting("google_oauth_id_token")
                                            },
                                        )
                                    }
                                    com.moneflect.app.ui.screens.assistant.AssistantChatScreen(
                                        agent = assistantAgent,
                                    )
                                },
                                settingsContent = { currentTheme, onSelectTheme, currentIconKey, onIconSelect, onIconRestore, onBack ->
                                    SettingsScreen(
                                        viewModel = settingsViewModel,
                                        themeMode = currentTheme,
                                        onSelectThemeMode = onSelectTheme,
                                        selectedIconKey = currentIconKey,
                                        onSelectIcon = onIconSelect,
                                        onRestoreDefaultIcon = onIconRestore,
                                        onClearLocalData = {
                                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                container.database.clearAllTables()
                                                container.part2Coordinator.refreshSources()
                                            }
                                        },
                                        onBack = onBack,
                                    )
                                },
                            )
                        }
                    }

                    if (lockState.isLockEnabled && lockState.status == LockStatus.LOCKED) {
                        var authError by remember { mutableStateOf<String?>(null) }

                        LaunchedEffect(Unit) {
                            if (lockManager.canAuthenticate(this@MainActivity)) {
                                lockManager.authenticate(
                                    activity = this@MainActivity,
                                    onError = { _, err -> authError = err.toString() },
                                    onFailed = { authError = "Verification did not match. Try again." },
                                )
                            }
                        }

                        AppLockOverlay(
                            errorMessage = authError,
                            onUnlockClick = {
                                authError = null
                                if (lockManager.canAuthenticate(this@MainActivity)) {
                                    lockManager.authenticate(
                                        activity = this@MainActivity,
                                        onError = { _, err -> authError = err.toString() },
                                        onFailed = {
                                            authError = "Verification did not match. Try again."
                                        },
                                    )
                                } else {
                                    authError = "No fingerprint, face unlock, or screen lock is set up on this device."
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appContainer.biometricLockManager.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        appContainer.biometricLockManager.onAppBackgrounded()
    }
}

@Composable
private fun AppLockOverlay(
    errorMessage: String?,
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = CircleShape,
            modifier = Modifier.size(72.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = "App locked",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Moneflect is locked",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Verify your identity to view your accounts and transactions.",
            style = MaterialTheme.typography.bodyMedium,
            color = MoneflectThemeTokens.extendedColors.mutedText,
            textAlign = TextAlign.Center,
        )
        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onUnlockClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Text(text = "Unlock")
        }
    }
}
