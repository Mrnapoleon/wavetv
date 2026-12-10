package com.wavetv.iptv

import android.os.Build
import com.wavetv.iptv.player.PipHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipPolicyTest {

    @Test
    fun handsetPipSupport_enablesOnPhonesAndDisablesOnTvOrPreOreo() {
        assertTrue(
            PipHelper.isHandsetPipSupported(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                hasLeanback = false,
                hasPipFeature = true
            )
        )
        assertFalse(
            "Android TV / Fire TV with Leanback must not use phone PiP",
            PipHelper.isHandsetPipSupported(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                hasLeanback = true,
                hasPipFeature = true
            )
        )
        assertFalse(
            "Pre-Oreo API 25 devices do not support PictureInPictureParams",
            PipHelper.isHandsetPipSupported(
                sdkInt = Build.VERSION_CODES.N_MR1,
                hasLeanback = false,
                hasPipFeature = true
            )
        )
        assertFalse(
            PipHelper.isHandsetPipSupported(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                hasLeanback = false,
                hasPipFeature = false
            )
        )
    }

    @Test
    fun clampAspectRatio_staysStrictlyWithinAndroidPipBounds() {
        val (nDefault, dDefault) = PipHelper.clampAspectRatio(Float.NaN)
        assertEquals(16, nDefault)
        assertEquals(9, dDefault)

        val (nWide, dWide) = PipHelper.clampAspectRatio(16f / 9f)
        val wideRatio = nWide.toFloat() / dWide.toFloat()
        assertTrue(wideRatio in 1.77f..1.78f)

        val (nExtremeWide, dExtremeWide) = PipHelper.clampAspectRatio(5.0f)
        val clampedWide = nExtremeWide.toFloat() / dExtremeWide.toFloat()
        assertTrue("Must stay <= 2.39", clampedWide <= 2.39f)
        assertEquals(2.38f, clampedWide, 0.005f)

        val (nExtremeTall, dExtremeTall) = PipHelper.clampAspectRatio(0.1f)
        val clampedTall = nExtremeTall.toFloat() / dExtremeTall.toFloat()
        assertTrue("Must stay >= 1/2.39 (~0.4184)", clampedTall >= 0.419f)
        assertEquals(0.42f, clampedTall, 0.005f)
    }

    @Test
    fun shouldEnableAutoPip_onlyWhenUserWatchingOnHandset() {
        // Fullscreen live stream on Pixel -> auto-enter PiP on Home swipe
        assertTrue(
            PipHelper.shouldEnableAutoPip(
                isHandsetPipSupported = true,
                currentRoute = AppRoute.FULLSCREEN,
                hasActiveWatchSession = true,
                hasActiveLiveStream = true,
                isDvrPlayback = false,
                isPlaying = true
            )
        )

        // Minimized background stream after user started watching -> auto-enter PiP on Home swipe
        assertTrue(
            PipHelper.shouldEnableAutoPip(
                isHandsetPipSupported = true,
                currentRoute = AppRoute.LIVE,
                hasActiveWatchSession = true,
                hasActiveLiveStream = true,
                isDvrPlayback = false,
                isPlaying = true
            )
        )

        // Passive guide preview (user never clicked Watch) -> must NOT trap user in PiP on Home swipe
        assertFalse(
            PipHelper.shouldEnableAutoPip(
                isHandsetPipSupported = true,
                currentRoute = AppRoute.HOME,
                hasActiveWatchSession = false,
                hasActiveLiveStream = true,
                isDvrPlayback = false,
                isPlaying = true
            )
        )

        // DVR playback paused -> do not auto-enter PiP
        assertFalse(
            PipHelper.shouldEnableAutoPip(
                isHandsetPipSupported = true,
                currentRoute = AppRoute.FULLSCREEN,
                hasActiveWatchSession = false,
                hasActiveLiveStream = false,
                isDvrPlayback = true,
                isPlaying = false
            )
        )

        // DVR playback actively playing in Fullscreen -> auto-enter PiP
        assertTrue(
            PipHelper.shouldEnableAutoPip(
                isHandsetPipSupported = true,
                currentRoute = AppRoute.FULLSCREEN,
                hasActiveWatchSession = false,
                hasActiveLiveStream = false,
                isDvrPlayback = true,
                isPlaying = true
            )
        )
    }
}
