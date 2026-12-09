package com.moneflect.backup.cloud

/**
 * Configuration for WorkManager scheduled encrypted backups and rolling retention.
 * Defaults enforce Wi-Fi only and charging only to keep Firebase usage within free allowances.
 */
data class BackupScheduleConfig(
    val enabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = true,
    val retentionCount: Int = DEFAULT_RETENTION_COUNT,
    val intervalHours: Long = DEFAULT_INTERVAL_HOURS,
) {
    init {
        require(retentionCount in MIN_RETENTION_COUNT..MAX_RETENTION_COUNT) {
            "retentionCount must be between $MIN_RETENTION_COUNT and $MAX_RETENTION_COUNT, was $retentionCount"
        }
        require(intervalHours >= MIN_INTERVAL_HOURS) {
            "intervalHours must be at least $MIN_INTERVAL_HOURS, was $intervalHours"
        }
    }

    companion object {
        const val MIN_RETENTION_COUNT: Int = 3
        const val MAX_RETENTION_COUNT: Int = 5
        const val DEFAULT_RETENTION_COUNT: Int = 3
        const val MIN_INTERVAL_HOURS: Long = 1L
        const val DEFAULT_INTERVAL_HOURS: Long = 24L
    }
}
