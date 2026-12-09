package com.moneflect.settings.backup

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * CompositionLocal indicating whether reduced-motion mode is active.
 * When true, UI animations must collapse to 0ms duration.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * Returns 0 when [reducedMotion] is enabled, otherwise [defaultMillis].
 */
fun reducedMotionDurationMillis(defaultMillis: Int, reducedMotion: Boolean): Int {
    require(defaultMillis >= 0) { "defaultMillis must be non-negative" }
    return if (reducedMotion) 0 else defaultMillis
}

/**
 * Checks Android's system animator duration scale to determine whether the user
 * enabled "Remove animations" in accessibility settings.
 */
fun isSystemReducedMotion(context: Context): Boolean {
    return try {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f,
        )
        scale == 0.0f
    } catch (_: Throwable) {
        false
    }
}

/**
 * Provides [LocalReducedMotion] to [content], defaulting to Android's system setting
 * when [overrideReducedMotion] is null.
 */
@Composable
fun ProvideReducedMotion(
    overrideReducedMotion: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val reducedMotion = overrideReducedMotion ?: isSystemReducedMotion(context)
    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
        content()
    }
}
