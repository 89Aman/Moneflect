package com.moneflect.app

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import com.moneflect.app.di.AppContainer
import com.moneflect.app.ui.theme.ThemePreferences

class MoneflectApp : Application() {
    val container: AppContainer by lazy {
        AppContainer(applicationContext)
    }

    val themePreferences: ThemePreferences
        get() = container.themePreferences

    override fun onCreate() {
        super.onCreate()
        initFirebase()
        container.part2Coordinator
    }

    private fun initFirebase() {
        runCatching {
            val app = FirebaseApp.initializeApp(this) ?: return
            if (BuildConfig.DEBUG) {
                val factoryClass = Class.forName(
                    "com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory"
                )
                val factory = factoryClass.getMethod("getInstance").invoke(null) as AppCheckProviderFactory
                FirebaseAppCheck.getInstance(app)
                    .installAppCheckProviderFactory(factory)
            }
        }
    }
}
