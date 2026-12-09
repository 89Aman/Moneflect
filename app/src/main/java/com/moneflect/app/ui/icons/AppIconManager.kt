package com.moneflect.app.ui.icons

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.moneflect.app.data.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.iconPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "moneflect_icon_prefs"
)

fun interface LauncherAliasSwitcher {
    fun setAliasEnabled(aliasClassName: String, enabled: Boolean)
}

interface AppIconPreferencesStore {
    val selectedIconKey: Flow<String?>
    suspend fun setSelectedIconKey(key: String)
}

internal class AndroidLauncherAliasSwitcher(
    private val context: Context,
) : LauncherAliasSwitcher {
    override fun setAliasEnabled(aliasClassName: String, enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, aliasClassName),
            state,
            PackageManager.DONT_KILL_APP,
        )
    }
}

internal class DataStoreAppIconPreferencesStore(
    private val context: Context,
) : AppIconPreferencesStore {
    private val selectedIconKeyPref = stringPreferencesKey("selected_app_icon")

    override val selectedIconKey: Flow<String?> =
        context.iconPreferencesDataStore.data.map { prefs -> prefs[selectedIconKeyPref] }

    override suspend fun setSelectedIconKey(key: String) {
        context.iconPreferencesDataStore.edit { prefs ->
            prefs[selectedIconKeyPref] = key
        }
    }
}

class AppIconManager(
    private val aliasSwitcher: LauncherAliasSwitcher,
    private val preferencesStore: AppIconPreferencesStore,
    private val settingsRepository: SettingsRepository? = null,
) {
    constructor(
        context: Context,
        settingsRepository: SettingsRepository? = null,
    ) : this(
        aliasSwitcher = AndroidLauncherAliasSwitcher(context.applicationContext),
        preferencesStore = DataStoreAppIconPreferencesStore(context.applicationContext),
        settingsRepository = settingsRepository,
    )

    val selectedIcon: Flow<AppIconOption> = preferencesStore.selectedIconKey.map { rawKey ->
        AppIconOption.fromKey(rawKey)
    }

    val selectedIconKey: Flow<String> = selectedIcon.map { it.key }

    fun availableIcons(): List<AppIconOption> = AppIconOption.entries

    suspend fun getSelectedIcon(): AppIconOption = selectedIcon.first()

    suspend fun selectIcon(option: AppIconOption): AppIconOption = selectIcon(option.key)

    suspend fun selectIcon(iconKey: String): AppIconOption {
        val target = AppIconOption.fromKey(iconKey)
        applyLauncherAlias(target)
        preferencesStore.setSelectedIconKey(target.key)
        settingsRepository?.setAppIcon(target.key)
        return target
    }

    suspend fun restoreDefault(): AppIconOption = selectIcon(AppIconOption.DEFAULT.key)

    private fun applyLauncherAlias(target: AppIconOption) {
        // Enable target first so the launcher always sees at least one active entry.
        aliasSwitcher.setAliasEnabled(target.aliasClassName, enabled = true)
        AppIconOption.entries
            .filter { it != target }
            .forEach { option ->
                aliasSwitcher.setAliasEnabled(option.aliasClassName, enabled = false)
            }
    }
}
