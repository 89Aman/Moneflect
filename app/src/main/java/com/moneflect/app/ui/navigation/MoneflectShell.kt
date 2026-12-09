package com.moneflect.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import com.moneflect.app.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneflectShell(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    selectedIconKey: String,
    onSelectIcon: (String) -> Unit,
    onRestoreDefaultIcon: () -> Unit,
    homeContent: @Composable (onNavigateToPrimary: (PrimaryDestination) -> Unit) -> Unit,
    activityContent: @Composable () -> Unit,
    accountsContent: @Composable () -> Unit,
    insightsContent: @Composable () -> Unit,
    settingsContent: @Composable (
        themeMode: ThemeMode,
        onSelectThemeMode: (ThemeMode) -> Unit,
        selectedIconKey: String,
        onSelectIcon: (String) -> Unit,
        onRestoreDefaultIcon: () -> Unit,
        onBack: () -> Unit,
    ) -> Unit,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val currentPrimary = PrimaryDestination.fromRoute(currentRoute)

    var lastSelectedPrimaryName by rememberSaveable { mutableStateOf(PrimaryDestination.HOME.name) }
    if (currentPrimary != null && lastSelectedPrimaryName != currentPrimary.name) {
        lastSelectedPrimaryName = currentPrimary.name
    }
    val selectedPrimary = currentPrimary ?: PrimaryDestination.valueOf(lastSelectedPrimaryName)
    val isSettingsRoute = currentRoute == MoneflectRoutes.SETTINGS
    val reducedMotion = MoneflectThemeTokens.isReducedMotion

    val navigateToPrimary: (PrimaryDestination) -> Unit = { destination ->
        if (destination.route != currentRoute) {
            navController.navigate(destination.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isSettingsRoute) "Settings" else selectedPrimary.label,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                },
                navigationIcon = {
                    if (isSettingsRoute) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                },
                actions = {
                    if (!isSettingsRoute) {
                        IconButton(
                            onClick = {
                                navController.navigate(MoneflectRoutes.SETTINGS) {
                                    launchSingleTop = true
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Settings",
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            if (!isSettingsRoute) {
                AnimatedPillBar(
                    destinations = PrimaryDestination.entries,
                    selectedDestination = selectedPrimary,
                    onSelect = navigateToPrimary,
                )
            }
        },
    ) { innerPadding ->
        val enterTransition: EnterTransition = if (reducedMotion) {
            EnterTransition.None
        } else {
            fadeIn(animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing))
        }
        val exitTransition: ExitTransition = if (reducedMotion) {
            ExitTransition.None
        } else {
            fadeOut(animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing))
        }

        NavHost(
            navController = navController,
            startDestination = MoneflectRoutes.HOME,
            enterTransition = { enterTransition },
            exitTransition = { exitTransition },
            popEnterTransition = { enterTransition },
            popExitTransition = { exitTransition },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            composable(MoneflectRoutes.HOME) { homeContent(navigateToPrimary) }
            composable(MoneflectRoutes.ACTIVITY) { activityContent() }
            composable(MoneflectRoutes.ACCOUNTS) { accountsContent() }
            composable(MoneflectRoutes.INSIGHTS) { insightsContent() }
            composable(MoneflectRoutes.SETTINGS) {
                settingsContent(
                    themeMode,
                    onThemeModeChange,
                    selectedIconKey,
                    onSelectIcon,
                    onRestoreDefaultIcon,
                    { navController.popBackStack() },
                )
            }
        }
    }
}
