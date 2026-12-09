package com.moneflect.backup.cloud

import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Configures Firebase App Check for personal builds using the Debug Provider so
 * Firestore and Storage security rules remain enforced without Play Integrity setup.
 */
interface AppCheckConfigurator {
    fun installDebugProvider()
}

class FirebaseAppCheckConfigurator(
    private val appCheckProvider: () -> FirebaseAppCheck = { FirebaseAppCheck.getInstance() },
    private val crashReporter: PrivacySafeCrashReporter = NoOpCrashReporter,
) : AppCheckConfigurator {

    override fun installDebugProvider() {
        appCheckProvider().installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance(),
        )
        crashReporter.logEvent("AppCheck debug provider installed")
    }
}
