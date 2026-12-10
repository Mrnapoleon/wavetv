package com.wavetv.iptv.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class WaveLayoutMode(
    val isTv: Boolean = true,
    val isPortrait: Boolean = false,
    val screenWidthDp: Int = 960,
    val screenHeightDp: Int = 540
) {
    val isCompactPortrait: Boolean
        get() = !isTv && isPortrait

    val isCompactWidth: Boolean
        get() = !isTv && screenWidthDp < 600

    val horizontalPadding: Dp
        get() = if (isCompactWidth) 16.dp else 36.dp
}

val LocalWaveLayout = compositionLocalOf { WaveLayoutMode() }
