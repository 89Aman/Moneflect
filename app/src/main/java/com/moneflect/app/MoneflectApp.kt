package com.moneflect.app

import android.app.Application
import com.moneflect.app.di.AppContainer
import com.moneflect.app.ui.theme.ThemePreferences

class MoneflectApp : Application() {
    val container: AppContainer by lazy {
        AppContainer(applicationContext)
    }

    val themePreferences: ThemePreferences
        get() = container.themePreferences
}
