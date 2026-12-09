package com.moneflect.app.ui.icons

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconManagerTest {

    private class FakeLauncherAliasSwitcher : LauncherAliasSwitcher {
        data class Call(val aliasClassName: String, val enabled: Boolean)

        val calls = mutableListOf<Call>()
        val enabledStates = mutableMapOf<String, Boolean>()

        override fun setAliasEnabled(aliasClassName: String, enabled: Boolean) {
            calls.add(Call(aliasClassName, enabled))
            enabledStates[aliasClassName] = enabled
        }
    }

    private class FakeAppIconPreferencesStore(
        initialKey: String? = null,
    ) : AppIconPreferencesStore {
        private val state = MutableStateFlow(initialKey)

        override val selectedIconKey: Flow<String?> = state

        override suspend fun setSelectedIconKey(key: String) {
            state.value = key
        }
    }

    @Test
    fun allTwelveIconOptionsAreDefinedWithExpectedKeysAndLabels() {
        val expectedKeys = listOf(
            "growth",
            "wallet",
            "analytics",
            "layers",
            "connections",
            "security",
            "fourfold",
            "compass",
            "continuity",
            "progress",
            "stack",
            "home_finance",
        )
        val expectedLabels = listOf(
            "Growth",
            "Wallet",
            "Analytics",
            "Layers",
            "Connections",
            "Security",
            "Fourfold",
            "Compass",
            "Continuity",
            "Progress",
            "Stack",
            "Home Finance",
        )

        assertEquals(12, AppIconOption.entries.size)
        assertEquals(expectedKeys, AppIconOption.entries.map { it.key })
        assertEquals(expectedLabels, AppIconOption.entries.map { it.displayName })
    }

    @Test
    fun allTwelveOptionsHaveUniqueAliasNamesKeysAndResources() {
        val options = AppIconOption.entries
        assertEquals(12, options.map { it.key }.distinct().size)
        assertEquals(12, options.map { it.displayName }.distinct().size)
        assertEquals(12, options.map { it.aliasClassName }.distinct().size)
        assertEquals(12, options.map { it.foregroundDrawableRes }.distinct().size)
        assertEquals(12, options.map { it.mipmapRes }.distinct().size)
        assertTrue(options.all { it.aliasClassName.startsWith("com.moneflect.app.launcher.") })
    }

    @Test
    fun fromKeyResolvesDefaultVariationsAndUnknownFallback() {
        assertEquals(AppIconOption.GROWTH, AppIconOption.DEFAULT)
        assertEquals(AppIconOption.GROWTH, AppIconOption.fromKey(null))
        assertEquals(AppIconOption.GROWTH, AppIconOption.fromKey(""))
        assertEquals(AppIconOption.GROWTH, AppIconOption.fromKey("default"))
        assertEquals(AppIconOption.GROWTH, AppIconOption.fromKey("unknown_icon"))
        assertEquals(AppIconOption.HOME_FINANCE, AppIconOption.fromKey("home_finance"))
        assertEquals(AppIconOption.HOME_FINANCE, AppIconOption.fromKey("Home Finance"))
        assertEquals(AppIconOption.HOME_FINANCE, AppIconOption.fromKey("home-finance"))
        assertEquals(AppIconOption.COMPASS, AppIconOption.fromKey("COMPASS"))
    }

    @Test
    fun managerDefaultsToGrowthWhenStoreIsEmpty() = runTest {
        val switcher = FakeLauncherAliasSwitcher()
        val store = FakeAppIconPreferencesStore(initialKey = null)
        val manager = AppIconManager(aliasSwitcher = switcher, preferencesStore = store)

        assertEquals(AppIconOption.GROWTH, manager.selectedIcon.first())
        assertEquals("growth", manager.selectedIconKey.first())
        assertEquals(AppIconOption.GROWTH, manager.getSelectedIcon())
        assertEquals(12, manager.availableIcons().size)
    }

    @Test
    fun selectIconEnablesTargetFirstDisablesOthersAndPersistsKey() = runTest {
        val switcher = FakeLauncherAliasSwitcher()
        val store = FakeAppIconPreferencesStore()
        val manager = AppIconManager(aliasSwitcher = switcher, preferencesStore = store)

        val chosen = manager.selectIcon("security")

        assertEquals(AppIconOption.SECURITY, chosen)
        assertEquals(AppIconOption.SECURITY, manager.selectedIcon.first())
        assertEquals("security", manager.selectedIconKey.first())
        assertEquals(12, switcher.calls.size)
        // First call must enable the target alias so the launcher always has an active entry
        assertEquals(
            FakeLauncherAliasSwitcher.Call(AppIconOption.SECURITY.aliasClassName, true),
            switcher.calls.first(),
        )
        // Remaining 11 calls must disable all other aliases
        assertTrue(switcher.calls.drop(1).all { !it.enabled })
        assertEquals(1, switcher.enabledStates.values.count { it })
        assertEquals(true, switcher.enabledStates[AppIconOption.SECURITY.aliasClassName])
    }

    @Test
    fun restoreDefaultSwitchesBackToGrowthAndPersists() = runTest {
        val switcher = FakeLauncherAliasSwitcher()
        val store = FakeAppIconPreferencesStore(initialKey = "compass")
        val manager = AppIconManager(aliasSwitcher = switcher, preferencesStore = store)

        assertEquals(AppIconOption.COMPASS, manager.selectedIcon.first())

        val restored = manager.restoreDefault()

        assertEquals(AppIconOption.GROWTH, restored)
        assertEquals(AppIconOption.GROWTH, manager.selectedIcon.first())
        assertEquals("growth", manager.selectedIconKey.first())
        assertEquals(
            FakeLauncherAliasSwitcher.Call(AppIconOption.GROWTH.aliasClassName, true),
            switcher.calls.first(),
        )
        assertEquals(1, switcher.enabledStates.values.count { it })
        assertEquals(true, switcher.enabledStates[AppIconOption.GROWTH.aliasClassName])
    }
}
