package com.moneflect.ota

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Outcome of attempting to launch the Android package installer for a verified APK.
 */
sealed interface ApkInstallLaunchResult {
    data object Launched : ApkInstallLaunchResult
    data class UnknownSourcesPermissionRequired(val settingsIntent: Intent) : ApkInstallLaunchResult
    data class Failed(val message: String) : ApkInstallLaunchResult
}

/**
 * Safe Android APK installer that:
 * - Verifies `PackageManager.canRequestPackageInstalls()` on Android 8+ (API 26+)
 * - Provides an explicit `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` intent when not granted
 * - Shares the verified APK exclusively via [FileProvider] (`content://` URI with
 *   `FLAG_GRANT_READ_URI_PERMISSION`, never `file://`) scoped to `cacheDir/ota/`
 */
class ApkInstaller(
    private val authorityProvider: (Context) -> String = { context ->
        "${context.packageName}$FILE_PROVIDER_AUTHORITY_SUFFIX"
    },
    private val otaCacheDirProvider: (Context) -> File = { context ->
        File(context.cacheDir, OTA_CACHE_SUBDIR)
    },
) {

    /**
     * Returns true when this app is allowed to request package installations on Android 8+ (API 26+).
     */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /**
     * Builds the system settings intent allowing the user to grant "Install unknown apps"
     * permission for this app on Android 8+ (API 26+).
     */
    fun createUnknownSourcesSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Creates a `content://` [Intent.ACTION_VIEW] intent for [apkFile] using [FileProvider].
     * Enforces that [apkFile] exists and resides inside the app-private `cacheDir/ota/` directory.
     */
    fun createInstallIntent(context: Context, apkFile: File): Intent {
        require(apkFile.exists() && apkFile.isFile) { "APK file does not exist: ${apkFile.name}" }

        val allowedDir = otaCacheDirProvider(context).canonicalFile
        val canonicalApk = apkFile.canonicalFile
        val allowedPrefix = allowedDir.path.trimEnd(File.separatorChar) + File.separatorChar
        require(canonicalApk.path.startsWith(allowedPrefix)) {
            "APK file must reside inside app-private cacheDir/$OTA_CACHE_SUBDIR"
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            authorityProvider(context),
            canonicalApk,
        )
        require("content".equals(contentUri.scheme, ignoreCase = true)) {
            "Installer URI must use content:// scheme"
        }

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Launches the Android system package installer for [apkFile], or returns
     * [ApkInstallLaunchResult.UnknownSourcesPermissionRequired] if unknown-sources
     * permission has not yet been granted.
     */
    fun launchInstall(context: Context, apkFile: File): ApkInstallLaunchResult {
        if (!canRequestPackageInstalls(context)) {
            return ApkInstallLaunchResult.UnknownSourcesPermissionRequired(
                settingsIntent = createUnknownSourcesSettingsIntent(context),
            )
        }

        return try {
            val installIntent = createInstallIntent(context, apkFile)
            context.startActivity(installIntent)
            ApkInstallLaunchResult.Launched
        } catch (e: Exception) {
            ApkInstallLaunchResult.Failed(e.message ?: "Failed to launch APK installer")
        }
    }

    companion object {
        const val OTA_CACHE_SUBDIR = "ota"
        const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".ota.fileprovider"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
