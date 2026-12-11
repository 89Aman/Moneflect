package com.moneflect.app

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import com.moneflect.app.di.AppContainer
import com.moneflect.app.integration.part2.DailyScanScheduler
import com.moneflect.app.ui.screens.settings.BackupScheduleFrequency
import com.moneflect.app.ui.theme.ThemePreferences
import com.moneflect.backup.cloud.BackupScheduleConfig
import com.moneflect.backup.cloud.BackupWorkScheduler
import com.moneflect.backup.cloud.ScheduledBackupExecutor
import com.moneflect.backup.cloud.ScheduledBackupWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MoneflectApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val container: AppContainer by lazy {
        AppContainer(applicationContext)
    }

    val themePreferences: ThemePreferences
        get() = container.themePreferences

    override fun onCreate() {
        super.onCreate()
        ScheduledBackupWorker.executorProvider = {
            ScheduledBackupExecutor { retention ->
                container.part3Coordinator.runScheduledDeviceBackup(retention)
            }
        }
        appScope.launch {
            initFirebase()
            container.part2Coordinator.detectAndImportPersistentModelIfNeeded()
            DailyScanScheduler.scheduleDailyAtNoon(this@MoneflectApp)
            val intervalHours = BackupScheduleFrequency
                .fromKey(container.settingsRepository.getSetting("backup_schedule_frequency"))
                .intervalHours
            if (intervalHours != null) {
                BackupWorkScheduler(this@MoneflectApp).applySchedule(
                    BackupScheduleConfig(
                        enabled = true,
                        intervalHours = intervalHours,
                    ),
                )
            }
        }
    }

    private fun initFirebase() {
        runCatching {
            val app = FirebaseApp.initializeApp(this) ?: return
            val factoryClassName = if (BuildConfig.DEBUG) {
                "com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory"
            } else {
                "com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory"
            }
            val factoryClass = Class.forName(factoryClassName)
            val factory = factoryClass.getMethod("getInstance").invoke(null) as AppCheckProviderFactory
            FirebaseAppCheck.getInstance(app)
                .installAppCheckProviderFactory(factory)
        }
    }
}
