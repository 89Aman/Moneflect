package com.moneflect.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.moneflect.app.ui.navigation.MoneflectRoutes
import com.moneflect.app.ui.navigation.PrimaryDestination
import com.moneflect.app.ui.theme.DarkBackground
import com.moneflect.app.ui.theme.DarkSecondary
import com.moneflect.app.ui.theme.DarkSurface
import com.moneflect.app.ui.theme.LightBackground
import com.moneflect.app.ui.theme.LightPrimary
import com.moneflect.app.ui.theme.LightSecondary
import com.moneflect.app.ui.theme.LightSurface
import com.moneflect.app.ui.theme.LightTextPrimary
import com.moneflect.app.ui.theme.MoneflectTypography
import com.moneflect.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScaffoldSmokeTest {

    @Test
    fun primaryDestinationsAreExactlyFourAndExcludeSettings() {
        val destinations = PrimaryDestination.entries
        assertEquals(4, destinations.size)
        assertEquals(
            listOf("Home", "Activity", "Accounts", "Insights"),
            destinations.map { it.label },
        )
        assertNull(PrimaryDestination.fromRoute(MoneflectRoutes.SETTINGS))
    }

    @Test
    fun themeModeStorageKeyRoundTripsAndFallsBackToSystem() {
        ThemeMode.entries.forEach { mode ->
            assertEquals(mode, ThemeMode.fromStorageKey(mode.storageKey))
        }
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorageKey(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorageKey("invalid"))
    }

    @Test
    fun designTokensMatchPlanHexValues() {
        assertEquals(Color(0xFFF7F8F6), LightBackground)
        assertEquals(Color(0xFFFFFFFF), LightSurface)
        assertEquals(Color(0xFF244A35), LightPrimary)
        assertEquals(Color(0xFFA5C4A9), LightSecondary)
        assertEquals(Color(0xFF202923), LightTextPrimary)

        assertEquals(Color(0xFF151916), DarkBackground)
        assertEquals(Color(0xFF222B25), DarkSurface)
        assertEquals(Color(0xFFA5C4A9), DarkSecondary)
    }

    @Test
    fun typographyHierarchyHasDistinctWeightsAndCompactBodySmall() {
        assertEquals(FontWeight.Bold, MoneflectTypography.headlineSmall.fontWeight)
        assertEquals(FontWeight.SemiBold, MoneflectTypography.titleMedium.fontWeight)
        assertEquals(FontWeight.Light, MoneflectTypography.bodySmall.fontWeight)
        assertEquals(11.sp, MoneflectTypography.bodySmall.fontSize)
    }
}
