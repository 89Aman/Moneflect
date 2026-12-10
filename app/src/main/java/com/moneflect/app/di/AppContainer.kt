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

    @Volatile
    private var _accountRepository: AccountRepository? = null

    @Volatile
    private var _transactionRepository: TransactionRepository? = null

    @Volatile
    private var _creditCardRepository: CreditCardRepository? = null

    @Volatile
    private var _fixedDepositRepository: FixedDepositRepository? = null

    @Volatile
    private var _cibilRepository: CibilRepository? = null

    @Volatile
    private var _insightsRepository: InsightsRepository? = null

    @Volatile
    private var _settingsRepository: SettingsRepository? = null

    @Volatile
    private var _localExportRepository: LocalExportRepository? = null

    fun closeDatabase() {
        synchronized(dbLock) {
            _database?.close()
            _database = null
            _accountRepository = null
            _transactionRepository = null
            _creditCardRepository = null
            _fixedDepositRepository = null
            _cibilRepository = null
            _insightsRepository = null
            _settingsRepository = null
            _localExportRepository = null
        }
    }

    fun reopenDatabase(): MoneflectDatabase = database

    val accountRepository: AccountRepository
        get() = _accountRepository ?: synchronized(dbLock) {
            _accountRepository ?: AccountRepository(
                accountDao = database.accountDao(),
                auditEventDao = database.auditEventDao(),
            ).also { _accountRepository = it }
        }

    val transactionRepository: TransactionRepository
        get() = _transactionRepository ?: synchronized(dbLock) {
            _transactionRepository ?: TransactionRepository(
                transactionDao = database.transactionDao(),
                auditEventDao = database.auditEventDao(),
                merchantRuleDao = database.merchantRuleDao(),
            ).also { _transactionRepository = it }
        }

    val creditCardRepository: CreditCardRepository
        get() = _creditCardRepository ?: synchronized(dbLock) {
            _creditCardRepository ?: CreditCardRepository(
                creditCardDao = database.creditCardDao(),
                auditEventDao = database.auditEventDao(),
            ).also { _creditCardRepository = it }
        }

    val fixedDepositRepository: FixedDepositRepository
        get() = _fixedDepositRepository ?: synchronized(dbLock) {
            _fixedDepositRepository ?: FixedDepositRepository(
                fixedDepositDao = database.fixedDepositDao(),
                auditEventDao = database.auditEventDao(),
            ).also { _fixedDepositRepository = it }
        }

    val cibilRepository: CibilRepository
        get() = _cibilRepository ?: synchronized(dbLock) {
            _cibilRepository ?: CibilRepository(
                cibilSnapshotDao = database.cibilSnapshotDao(),
                auditEventDao = database.auditEventDao(),
            ).also { _cibilRepository = it }
        }

    val insightsRepository: InsightsRepository
        get() = _insightsRepository ?: synchronized(dbLock) {
            _insightsRepository ?: InsightsRepository(
                insightsDao = database.insightsDao(),
            ).also { _insightsRepository = it }
        }

    val settingsRepository: SettingsRepository
        get() = _settingsRepository ?: synchronized(dbLock) {
            _settingsRepository ?: SettingsRepository(
                appSettingDao = database.appSettingDao(),
                auditEventDao = database.auditEventDao(),
            ).also { _settingsRepository = it }
        }

    val localExportRepository: LocalExportRepository
        get() = _localExportRepository ?: synchronized(dbLock) {
            _localExportRepository ?: LocalExportRepository(
                accountDao = database.accountDao(),
                transactionDao = database.transactionDao(),
                categoryDao = database.categoryDao(),
                creditCardDao = database.creditCardDao(),
                fixedDepositDao = database.fixedDepositDao(),
                cibilSnapshotDao = database.cibilSnapshotDao(),
                budgetDao = database.budgetDao(),
                auditEventDao = database.auditEventDao(),
            ).also { _localExportRepository = it }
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
