package com.moneflect.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Light palette tokens
val LightBackground = Color(0xFFF7F8F6)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFEDF1EE)
val LightPrimary = Color(0xFF244A35)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFD8E6DB)
val LightOnPrimaryContainer = Color(0xFF132A1D)
val LightSecondary = Color(0xFFA5C4A9)
val LightOnSecondary = Color(0xFF1B2E21)
val LightSecondaryContainer = Color(0xFFE3EFE5)
val LightOnSecondaryContainer = Color(0xFF1F3827)
val LightTextPrimary = Color(0xFF202923)
val LightTextSecondary = Color(0xFF56635B)
val LightDivider = Color(0xFFDCE3DD)
val LightOutline = Color(0xFFC7D2C9)
val LightError = Color(0xFFAD3A34)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFF9DFDD)
val LightOnErrorContainer = Color(0xFF471210)

// Dark palette tokens
val DarkBackground = Color(0xFF151916)
val DarkSurface = Color(0xFF222B25)
val DarkSurfaceVariant = Color(0xFF2A352E)
val DarkPrimary = Color(0xFF3A6B50)
val DarkOnPrimary = Color(0xFFF2F6F3)
val DarkPrimaryContainer = Color(0xFF244A35)
val DarkOnPrimaryContainer = Color(0xFFDCEADF)
val DarkSecondary = Color(0xFFA5C4A9)
val DarkOnSecondary = Color(0xFF142419)
val DarkSecondaryContainer = Color(0xFF2B3E31)
val DarkOnSecondaryContainer = Color(0xFFD7E8DA)
val DarkTextPrimary = Color(0xFFECF0EC)
val DarkTextSecondary = Color(0xFFA5B2A8)
val DarkDivider = Color(0xFF2F3A33)
val DarkOutline = Color(0xFF3E4C43)
val DarkError = Color(0xFFE07A74)
val DarkOnError = Color(0xFF3A100D)
val DarkErrorContainer = Color(0xFF571E1A)
val DarkOnErrorContainer = Color(0xFFFADBD9)

// Shared pill bar & semantic tokens
val PureWhite = Color(0xFFFFFFFF)
val LightPillContainer = Color(0xFFE6EDE7)
val DarkPillContainer = Color(0xFF222B25)

@Immutable
data class MoneflectExtendedColors(
    val divider: Color,
    val mutedText: Color,
    val income: Color,
    val expense: Color,
    val warning: Color,
    val pillBarContainer: Color,
    val pillActiveIndicator: Color,
    val pillActiveContent: Color,
    val pillInactiveContent: Color,
)

val LightExtendedColors = MoneflectExtendedColors(
    divider = LightDivider,
    mutedText = LightTextSecondary,
    income = Color(0xFF244A35),
    expense = Color(0xFFAD3A34),
    warning = Color(0xFF9A6721),
    pillBarContainer = LightPillContainer,
    pillActiveIndicator = PureWhite,
    pillActiveContent = LightPrimary,
    pillInactiveContent = LightTextSecondary,
)

val DarkExtendedColors = MoneflectExtendedColors(
    divider = DarkDivider,
    mutedText = DarkTextSecondary,
    income = Color(0xFFA5C4A9),
    expense = Color(0xFFE07A74),
    warning = Color(0xFFD9A654),
    pillBarContainer = DarkPillContainer,
    pillActiveIndicator = PureWhite,
    pillActiveContent = LightPrimary,
    pillInactiveContent = DarkTextSecondary,
)

val LocalMoneflectColors = staticCompositionLocalOf { LightExtendedColors }
