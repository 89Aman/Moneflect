package com.moneflect.app.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.ui.graphics.vector.ImageVector

enum class PrimaryDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME(
        route = "home",
        label = "Home",
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home,
    ),
    ACTIVITY(
        route = "activity",
        label = "Activity",
        selectedIcon = Icons.Rounded.ReceiptLong,
        unselectedIcon = Icons.Outlined.ReceiptLong,
    ),
    ACCOUNTS(
        route = "accounts",
        label = "Accounts",
        selectedIcon = Icons.Rounded.AccountBalanceWallet,
        unselectedIcon = Icons.Outlined.AccountBalanceWallet,
    ),
    INSIGHTS(
        route = "insights",
        label = "Insights",
        selectedIcon = Icons.Rounded.Insights,
        unselectedIcon = Icons.Outlined.Insights,
    );

    companion object {
        fun fromRoute(route: String?): PrimaryDestination? =
            entries.firstOrNull { it.route == route }
    }
}

object MoneflectRoutes {
    const val HOME = "home"
    const val ACTIVITY = "activity"
    const val ACCOUNTS = "accounts"
    const val INSIGHTS = "insights"
    const val SETTINGS = "settings"
    const val ASSISTANT = "assistant"
}
