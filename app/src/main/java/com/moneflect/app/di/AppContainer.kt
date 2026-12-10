package com.moneflect.app.di

import android.content.Context
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.repository.AccountRepository
import com.moneflect.app.data.repository.CibilRepository
import com.moneflect.app.data.repository.CreditCardRepository
import com.moneflect.app.data.repository.FixedDepositRepository
import com.moneflect.app.data.repository.InsightsRepository
import com.moneflect.app.data.repository.LocalExportRepository
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.app.data.repository.TransactionRepository
import com.moneflect.app.integration.part2.Part2Coordinator
import com.moneflect.app.integration.part3.Part3Coordinator
import com.moneflect.app.security.BiometricLockManager
import com.moneflect.app.security.KeystoreKeyManager
import com.moneflect.app.ui.icons.AppIconManager
import com.moneflect.app.ui.theme.ThemePreferences

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val dbLock = Any()

    @Volatile
    private var _database: MoneflectDatabase? = null

    val keyManager: KeystoreKeyManager by lazy {
        KeystoreKeyManager.create(appContext)
    }

    val database: MoneflectDatabase
        get() = _database ?: synchronized(dbLock) {
            _database ?: MoneflectDatabase.createEncrypted(appContext, keyManager).also {
                _database = it
            }
        }

    fun closeDatabase() {
        synchronized(dbLock) {
            _database?.close()
            _database = null
        }
    }

    fun reopenDatabase(): MoneflectDatabase = database

    val accountRepository: AccountRepository by lazy {
        AccountRepository(
            accountDao = database.accountDao(),
            auditEventDao = database.auditEventDao(),
        )
    }

    val transactionRepository: TransactionRepository by lazy {
        TransactionRepository(
            transactionDao = database.transactionDao(),
            auditEventDao = database.auditEventDao(),
            merchantRuleDao = database.merchantRuleDao(),
        )
    }

    val creditCardRepository: CreditCardRepository by lazy {
        CreditCardRepository(
            creditCardDao = database.creditCardDao(),
            auditEventDao = database.auditEventDao(),
        )
    }

    val fixedDepositRepository: FixedDepositRepository by lazy {
        FixedDepositRepository(
            fixedDepositDao = database.fixedDepositDao(),
            auditEventDao = database.auditEventDao(),
        )
    }

    val cibilRepository: CibilRepository by lazy {
        CibilRepository(
            cibilSnapshotDao = database.cibilSnapshotDao(),
            auditEventDao = database.auditEventDao(),
        )
    }

    val insightsRepository: InsightsRepository by lazy {
        InsightsRepository(insightsDao = database.insightsDao())
    }

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(
            appSettingDao = database.appSettingDao(),
            auditEventDao = database.auditEventDao(),
        )
    }

    val localExportRepository: LocalExportRepository by lazy {
        LocalExportRepository(
            accountDao = database.accountDao(),
            transactionDao = database.transactionDao(),
            categoryDao = database.categoryDao(),
            creditCardDao = database.creditCardDao(),
            fixedDepositDao = database.fixedDepositDao(),
            cibilSnapshotDao = database.cibilSnapshotDao(),
            budgetDao = database.budgetDao(),
            auditEventDao = database.auditEventDao(),
        )
    }

    val biometricLockManager: BiometricLockManager by lazy {
        BiometricLockManager()
    }

    val themePreferences: ThemePreferences by lazy {
        ThemePreferences(appContext)
    }

    val appIconManager: AppIconManager by lazy {
        AppIconManager(
            context = appContext,
            settingsRepository = settingsRepository,
        )
    }

    val part2Coordinator: Part2Coordinator by lazy {
        Part2Coordinator.create(
            context = appContext,
            database = database,
            settingsRepository = settingsRepository,
        )
    }

    val part3Coordinator: Part3Coordinator by lazy {
        Part3Coordinator.create(
            context = appContext,
            backupManifestDao = database.backupManifestDao(),
            keyManager = keyManager,
            databaseProvider = { database },
            onCloseDatabase = ::closeDatabase,
            onReopenDatabase = { reopenDatabase() },
        )
    }
}
