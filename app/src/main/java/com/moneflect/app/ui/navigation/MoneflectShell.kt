package com.moneflect.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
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
    assistantContent: @Composable () -> Unit = {},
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
    val isAssistantRoute = currentRoute == MoneflectRoutes.ASSISTANT
    val isSubRoute = isSettingsRoute || isAssistantRoute

    val navigateToPrimary: (PrimaryDestination) -> Unit = remember(navController) {
        { destination ->
            if (navController.currentDestination?.route != destination.route) {
                navController.navigate(destination.route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
    }

    val openSettings: () -> Unit = remember(navController) {
        {
            navController.navigate(MoneflectRoutes.SETTINGS) {
                launchSingleTop = true
            }
        }
    }

    val openAssistant: () -> Unit = remember(navController) {
        {
            navController.navigate(MoneflectRoutes.ASSISTANT) {
                launchSingleTop = true
            }
        }
    }

    val navigateBack: () -> Unit = remember(navController) {
        { navController.popBackStack() }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when {
                            isSettingsRoute -> "Settings"
                            isAssistantRoute -> "AI Assistant"
                            else -> selectedPrimary.label
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                },
                navigationIcon = {
                    if (isSubRoute) {
                        IconButton(onClick = navigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                },
                actions = {
                    if (!isSubRoute) {
                        IconButton(onClick = openSettings) {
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
        floatingActionButton = {
            if (!isSubRoute) {
                FloatingActionButton(
                    onClick = openAssistant,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Chat,
                        contentDescription = "AI Chat",
                    )
                }
            }
        },
        bottomBar = {
            if (!isSubRoute) {
                AnimatedPillBar(
                    destinations = PrimaryDestination.entries,
                    selectedDestination = selectedPrimary,
                    onSelect = navigateToPrimary,
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = MoneflectRoutes.HOME,
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None },
            sizeTransform = { null },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            composable(
                route = MoneflectRoutes.HOME,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { homeContent(navigateToPrimary) }
            composable(
                route = MoneflectRoutes.ACTIVITY,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { activityContent() }
            composable(
                route = MoneflectRoutes.ACCOUNTS,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { accountsContent() }
            composable(
                route = MoneflectRoutes.INSIGHTS,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { insightsContent() }
            composable(
                route = MoneflectRoutes.ASSISTANT,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { assistantContent() }
            composable(
                route = MoneflectRoutes.SETTINGS,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) {
                settingsContent(
                    themeMode,
                    onThemeModeChange,
                    selectedIconKey,
                    onSelectIcon,
                    onRestoreDefaultIcon,
                    navigateBack,
                )
            }
        }
    }
}
