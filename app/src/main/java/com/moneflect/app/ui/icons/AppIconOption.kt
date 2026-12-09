package com.moneflect.app.ui.icons

import androidx.annotation.DrawableRes
import com.moneflect.app.R

enum class AppIconOption(
    val key: String,
    val displayName: String,
    val aliasClassName: String,
    @DrawableRes val foregroundDrawableRes: Int,
    @DrawableRes val mipmapRes: Int,
) {
    GROWTH(
        key = "growth",
        displayName = "Growth",
        aliasClassName = "com.moneflect.app.launcher.GrowthLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_growth_fg,
        mipmapRes = R.mipmap.ic_launcher_growth,
    ),
    WALLET(
        key = "wallet",
        displayName = "Wallet",
        aliasClassName = "com.moneflect.app.launcher.WalletLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_wallet_fg,
        mipmapRes = R.mipmap.ic_launcher_wallet,
    ),
    ANALYTICS(
        key = "analytics",
        displayName = "Analytics",
        aliasClassName = "com.moneflect.app.launcher.AnalyticsLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_analytics_fg,
        mipmapRes = R.mipmap.ic_launcher_analytics,
    ),
    LAYERS(
        key = "layers",
        displayName = "Layers",
        aliasClassName = "com.moneflect.app.launcher.LayersLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_layers_fg,
        mipmapRes = R.mipmap.ic_launcher_layers,
    ),
    CONNECTIONS(
        key = "connections",
        displayName = "Connections",
        aliasClassName = "com.moneflect.app.launcher.ConnectionsLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_connections_fg,
        mipmapRes = R.mipmap.ic_launcher_connections,
    ),
    SECURITY(
        key = "security",
        displayName = "Security",
        aliasClassName = "com.moneflect.app.launcher.SecurityLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_security_fg,
        mipmapRes = R.mipmap.ic_launcher_security,
    ),
    FOURFOLD(
        key = "fourfold",
        displayName = "Fourfold",
        aliasClassName = "com.moneflect.app.launcher.FourfoldLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_fourfold_fg,
        mipmapRes = R.mipmap.ic_launcher_fourfold,
    ),
    COMPASS(
        key = "compass",
        displayName = "Compass",
        aliasClassName = "com.moneflect.app.launcher.CompassLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_compass_fg,
        mipmapRes = R.mipmap.ic_launcher_compass,
    ),
    CONTINUITY(
        key = "continuity",
        displayName = "Continuity",
        aliasClassName = "com.moneflect.app.launcher.ContinuityLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_continuity_fg,
        mipmapRes = R.mipmap.ic_launcher_continuity,
    ),
    PROGRESS(
        key = "progress",
        displayName = "Progress",
        aliasClassName = "com.moneflect.app.launcher.ProgressLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_progress_fg,
        mipmapRes = R.mipmap.ic_launcher_progress,
    ),
    STACK(
        key = "stack",
        displayName = "Stack",
        aliasClassName = "com.moneflect.app.launcher.StackLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_stack_fg,
        mipmapRes = R.mipmap.ic_launcher_stack,
    ),
    HOME_FINANCE(
        key = "home_finance",
        displayName = "Home Finance",
        aliasClassName = "com.moneflect.app.launcher.HomeFinanceLauncherAlias",
        foregroundDrawableRes = R.drawable.ic_launcher_home_finance_fg,
        mipmapRes = R.mipmap.ic_launcher_home_finance,
    );

    companion object {
        val DEFAULT: AppIconOption = GROWTH

        fun fromKey(raw: String?): AppIconOption {
            if (raw.isNullOrBlank() || raw.equals("default", ignoreCase = true)) {
                return DEFAULT
            }
            val normalized = raw.trim().lowercase().replace(' ', '_').replace('-', '_')
            return entries.firstOrNull {
                it.key == normalized || it.displayName.lowercase().replace(' ', '_') == normalized
            } ?: DEFAULT
        }
    }
}
