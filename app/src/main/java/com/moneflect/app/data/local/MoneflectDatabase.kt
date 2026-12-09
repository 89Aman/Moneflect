package com.moneflect.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.moneflect.app.data.local.dao.AccountDao
import com.moneflect.app.data.local.dao.AppSettingDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.dao.BackupManifestDao
import com.moneflect.app.data.local.dao.BudgetDao
import com.moneflect.app.data.local.dao.CategoryDao
import com.moneflect.app.data.local.dao.CibilSnapshotDao
import com.moneflect.app.data.local.dao.CreditCardDao
import com.moneflect.app.data.local.dao.FixedDepositDao
import com.moneflect.app.data.local.dao.InsightsDao
import com.moneflect.app.data.local.dao.MerchantRuleDao
import com.moneflect.app.data.local.dao.TransactionDao
import com.moneflect.app.data.local.entity.AccountEntity
import com.moneflect.app.data.local.entity.AppSettingEntity
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.data.local.entity.BackupManifestEntity
import com.moneflect.app.data.local.entity.BudgetEntity
import com.moneflect.app.data.local.entity.CardPaymentEntity
import com.moneflect.app.data.local.entity.CardStatementEntity
import com.moneflect.app.data.local.entity.CategoryEntity
import com.moneflect.app.data.local.entity.CibilSnapshotEntity
import com.moneflect.app.data.local.entity.CreditCardEntity
import com.moneflect.app.data.local.entity.DefaultCategories
import com.moneflect.app.data.local.entity.FixedDepositEntity
import com.moneflect.app.data.local.entity.MerchantRuleEntity
import com.moneflect.app.data.local.entity.TransactionEntity
import com.moneflect.app.data.local.entity.TransactionSourceEntity
import com.moneflect.app.security.KeystoreKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        AccountEntity::class,
        TransactionEntity::class,
        TransactionSourceEntity::class,
        CategoryEntity::class,
        MerchantRuleEntity::class,
        CreditCardEntity::class,
        CardStatementEntity::class,
        CardPaymentEntity::class,
        FixedDepositEntity::class,
        CibilSnapshotEntity::class,
        BudgetEntity::class,
        AppSettingEntity::class,
        AuditEventEntity::class,
        BackupManifestEntity::class
    ],
    version = MoneflectDatabase.SCHEMA_VERSION,
    exportSchema = true
)
abstract class MoneflectDatabase : RoomDatabase() {

    abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun creditCardDao(): CreditCardDao
    abstract fun fixedDepositDao(): FixedDepositDao
    abstract fun cibilSnapshotDao(): CibilSnapshotDao
    abstract fun budgetDao(): BudgetDao
    abstract fun appSettingDao(): AppSettingDao
    abstract fun auditEventDao(): AuditEventDao
    abstract fun backupManifestDao(): BackupManifestDao
    abstract fun insightsDao(): InsightsDao

    suspend fun seedDefaultCategoriesIfNeeded(nowMillis: Long = System.currentTimeMillis()) {
        categoryDao().insertAllIgnore(DefaultCategories.seedList(nowMillis))
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val DATABASE_NAME: String = "moneflect_encrypted.db"

        fun createEncrypted(
            context: Context,
            keyManager: KeystoreKeyManager = KeystoreKeyManager.create(context)
        ): MoneflectDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = keyManager.getOrCreateDatabasePassphrase()
            val factory = try {
                SupportOpenHelperFactory(passphrase.copyOf())
            } finally {
                KeystoreKeyManager.zeroize(passphrase)
            }
            return Room.databaseBuilder(
                context.applicationContext,
                MoneflectDatabase::class.java,
                DATABASE_NAME
            )
                .openHelperFactory(factory)
                .addCallback(defaultCategoriesSeedCallback())
                .build()
        }

        fun createInMemoryForTest(context: Context): MoneflectDatabase =
            Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                MoneflectDatabase::class.java
            )
                .allowMainThreadQueries()
                .addCallback(defaultCategoriesSeedCallback())
                .build()

        private fun defaultCategoriesSeedCallback(): Callback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                val now = System.currentTimeMillis()
                db.beginTransaction()
                try {
                    for (cat in DefaultCategories.seedList(now)) {
                        db.execSQL(
                            """
                            INSERT OR IGNORE INTO categories (
                                id, name, parent_category_id, icon_key, color_hex,
                                is_system, is_income_category, sort_order, created_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """.trimIndent(),
                            arrayOf<Any?>(
                                cat.id,
                                cat.name,
                                cat.parentCategoryId,
                                cat.iconKey,
                                cat.colorHex,
                                if (cat.isSystem) 1 else 0,
                                if (cat.isIncomeCategory) 1 else 0,
                                cat.sortOrder,
                                cat.createdAt
                            )
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }
}
