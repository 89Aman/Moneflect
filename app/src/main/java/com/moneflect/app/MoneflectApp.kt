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
import io.sentry.ScreenshotStrategyType
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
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
        initSentry()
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

    private fun initSentry() {
        if (BuildConfig.SENTRY_DSN.isBlank()) return

        SentryAndroid.init(this) { options ->
            options.dsn = BuildConfig.SENTRY_DSN
            options.environment = if (BuildConfig.DEBUG) "development" else "production"
            options.release = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
            options.dataCollection.userInfo = false
            options.tracesSampleRate = if (BuildConfig.DEBUG) 1.0 else 0.1
            options.isEnableUserInteractionTracing = false
            options.isAttachScreenshot = false
            options.isAttachViewHierarchy = false
            options.sessionReplay.sessionSampleRate = if (BuildConfig.DEBUG) 1.0 else 0.1
            options.sessionReplay.onErrorSampleRate = 1.0
            options.sessionReplay.screenshotStrategy = ScreenshotStrategyType.CANVAS
            options.logs.isEnabled = true

            // Preserve exception types and stack frames while dropping potentially sensitive content.
            options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
                event.message = null
                event.user = null
                event.request = null
                event.breadcrumbs = emptyList()
                event.tags?.clear()
                event.exceptions?.forEach { exception -> exception.value = null }
                event
            }

            // Transactions use a separate callback; remove user and request context there too.
            options.beforeSendTransaction = SentryOptions.BeforeSendTransactionCallback { transaction, _ ->
                transaction.user = null
                transaction.request = null
                transaction.breadcrumbs = emptyList()
                transaction.tags?.clear()
                transaction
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
