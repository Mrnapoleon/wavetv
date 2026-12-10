package com.wavetv.iptv.player

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.wavetv.iptv.AppRoute
import kotlin.math.roundToInt

object PipHelper {
    // Android PictureInPictureParams requires aspect ratio strictly within [1/2.39, 2.39]
    private const val MIN_PIP_RATIO = 0.42f
    private const val MAX_PIP_RATIO = 2.38f

    fun isHandsetPipSupported(
        sdkInt: Int,
        hasLeanback: Boolean,
        hasPipFeature: Boolean
    ): Boolean {
        return sdkInt >= Build.VERSION_CODES.O && !hasLeanback && hasPipFeature
    }

    fun isHandsetPipSupported(context: Context): Boolean {
        val pm = context.packageManager
        return isHandsetPipSupported(
            sdkInt = Build.VERSION.SDK_INT,
            hasLeanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            hasPipFeature = pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        )
    }

    fun clampAspectRatio(rawRatio: Float): Pair<Int, Int> {
        if (!rawRatio.isFinite() || rawRatio <= 0f) {
            return 16 to 9
        }
        val clamped = rawRatio.coerceIn(MIN_PIP_RATIO, MAX_PIP_RATIO)
        val numerator = (clamped * 1000f).roundToInt().coerceIn(420, 2380)
        return numerator to 1000
    }

    fun shouldEnableAutoPip(
        isHandsetPipSupported: Boolean,
        currentRoute: AppRoute,
        hasActiveWatchSession: Boolean,
        hasActiveLiveStream: Boolean,
        isDvrPlayback: Boolean,
        isPlaying: Boolean
    ): Boolean {
        if (!isHandsetPipSupported) return false
        val userInitiatedPlayback = currentRoute == AppRoute.FULLSCREEN || hasActiveWatchSession
        if (!userInitiatedPlayback) return false
        return hasActiveLiveStream || (isDvrPlayback && isPlaying)
    }
}
