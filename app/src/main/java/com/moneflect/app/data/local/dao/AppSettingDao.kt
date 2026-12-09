package com.moneflect.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.moneflect.app.data.local.entity.AppSettingEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AppSettingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(setting: AppSettingEntity)

    @Query("SELECT * FROM app_settings ORDER BY setting_key ASC")
    fun observeAll(): Flow<List<AppSettingEntity>>

    @Query("SELECT setting_value FROM app_settings WHERE setting_key = :key LIMIT 1")
    fun observeValue(key: String): Flow<String?>

    @Query("SELECT setting_value FROM app_settings WHERE setting_key = :key LIMIT 1")
    suspend fun getValue(key: String): String?

    @Query("DELETE FROM app_settings WHERE setting_key = :key")
    suspend fun delete(key: String)
}
