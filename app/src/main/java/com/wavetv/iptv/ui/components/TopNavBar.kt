package com.wavetv.iptv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavetv.iptv.AppRoute
import com.wavetv.iptv.AppTab
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.data.repository.SyncStatus
import com.wavetv.iptv.dvr.ActiveRecordingStatus
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun TopNavBar(
    currentRoute: AppRoute,
    nowMs: Long,
    syncStatus: SyncStatus,
    activeRecording: ActiveRecordingStatus?,
    onSelectTab: (AppTab) -> Unit,
    onOpenRecordings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundChannel: ChannelEntity? = null,
    onResumeFullscreen: () -> Unit = {},
    onStopBackgroundStream: () -> Unit = {},
    onEnterPip: (() -> Unit)? = null,
    otaUpdateVersion: String? = null,
    onOpenOtaUpdate: () -> Unit = {}
) {
    val layout = LocalWaveLayout.current
    val compactPortrait = layout.isCompactPortrait
    val compactWidth = layout.isCompactWidth

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compactPortrait) 52.dp else 64.dp)
            .background(
                if (backgroundChannel != null && !compactPortrait) {
                    WaveColors.BgPrimary.copy(alpha = 0.76f)
                } else {
                    WaveColors.BgPrimary
                }
            )
            .padding(horizontal = layout.horizontalPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Brand emblem + wordmark
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactWidth) 8.dp else 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = if (compactWidth) 32.dp else 36.dp, height = if (compactWidth) 23.dp else 26.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(WaveColors.AccentRed),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(if (compactWidth) 18.dp else 20.dp)
                )
            }
            Text(
                text = "WaveTV",
                color = WaveColors.TextPrimary,
                fontSize = if (compactWidth) 18.sp else 20.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp
            )
        }

        if (!compactPortrait) {
            Spacer(modifier = Modifier.width(if (compactWidth) 16.dp else 36.dp))

            // Center YouTube TV tabs (hidden in phone portrait where MobileBottomNavBar is shown)
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compactWidth) 6.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTab.entries.forEach { tab ->
                    val isSelected = when (tab) {
                        AppTab.HOME -> currentRoute == AppRoute.HOME
                        AppTab.SPORTS -> currentRoute == AppRoute.SPORTS
                        AppTab.LIVE -> currentRoute == AppRoute.LIVE
                        AppTab.LIBRARY -> currentRoute == AppRoute.LIBRARY
                    }
                    TvFocusableSurface(
                        onClick = { onSelectTab(tab) },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = Color.Transparent,
                        focusedColor = Color(0xFF2B2B2B),
                        selected = false,
                        focusScale = 1.05f,
                        borderWidth = 2.dp
                    ) { isFocused ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(
                                horizontal = if (compactWidth) 12.dp else 18.dp,
                                vertical = 8.dp
                            )
                        ) {
                            Text(
                                text = tab.label,
                                color = when {
                                    isFocused -> Color.White
                                    isSelected -> WaveColors.TextPrimary
                                    else -> WaveColors.TextSecondary
                                },
                                fontSize = if (compactWidth) 14.sp else 16.sp,
                                fontWeight = if (isSelected || isFocused) FontWeight.Bold else FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Box(
                                modifier = Modifier
                                    .width(28.dp)
                                    .height(2.5.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        if (isSelected) Color.White else Color.Transparent
                                    )
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Right utility controls + Live Clock
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactWidth) 8.dp else 10.dp)
        ) {
            if (backgroundChannel != null && !compactPortrait) {
                TvFocusableSurface(
                    onClick = onResumeFullscreen,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = Color(0xFF3A151D),
                    focusedColor = Color.White,
                    focusScale = 1.05f
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = "Fullscreen",
                            tint = if (isFocused) WaveColors.BgPrimary else WaveColors.AccentRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = backgroundChannel.name,
                            color = if (isFocused) WaveColors.BgPrimary else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 150.dp)
                        )
                    }
                }

                if (onEnterPip != null) {
                    TvFocusableSurface(
                        onClick = onEnterPip,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgElevated.copy(alpha = 0.9f),
                        focusedColor = Color.White,
                        focusScale = 1.05f
                    ) { isFocused ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = "Picture-in-Picture",
                                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "PiP",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                TvFocusableSurface(
                    onClick = onStopBackgroundStream,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.BgElevated.copy(alpha = 0.9f),
                    focusedColor = Color.White,
                    focusScale = 1.05f
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop Stream",
                            tint = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Stop",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (activeRecording != null) {
                val tickMs by androidx.compose.runtime.produceState(System.currentTimeMillis(), activeRecording.recordingId) {
                    while (true) {
                        value = System.currentTimeMillis()
                        kotlinx.coroutines.delay(1_000L)
                    }
                }
                val elapsedSec = ((tickMs - activeRecording.startedAtMs) / 1000L).coerceAtLeast(0L)
                val mm = elapsedSec / 60L
                val ss = elapsedSec % 60L
                val recLabel = if (activeRecording.isFinalizing) {
                    if (compactWidth) "SAVING" else "SAVING DRIVE..."
                } else {
                    String.format("REC %02d:%02d", mm, ss)
                }
                TvFocusableSurface(
                    onClick = onOpenRecordings,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = Color(0xFF471219),
                    focusedColor = Color.White,
                    focusScale = 1.05f
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(
                            horizontal = if (compactWidth) 9.dp else 12.dp,
                            vertical = 6.dp
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FiberManualRecord,
                            contentDescription = null,
                            tint = WaveColors.AccentRed,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = recLabel,
                            color = if (isFocused) WaveColors.BgPrimary else Color.White,
                            fontSize = if (compactWidth) 11.sp else 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            if (syncStatus.isSyncing) {
                Surface(
                    color = Color(0xFF232B38),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(
                            horizontal = if (compactWidth) 9.dp else 12.dp,
                            vertical = 6.dp
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = null,
                            tint = Color(0xFF7CB4FF),
                            modifier = Modifier.size(14.dp)
                        )
                        if (!compactWidth) {
                            Text(
                                text = syncStatus.message.ifBlank { "Syncing..." },
                                color = WaveColors.TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 175.dp)
                            )
                        }
                    }
                }
            }

            if (!otaUpdateVersion.isNullOrBlank()) {
                TvFocusableSurface(
                    onClick = onOpenOtaUpdate,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = Color(0xFF153824),
                    focusedColor = Color.White,
                    focusScale = 1.05f
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(
                            horizontal = if (compactWidth) 9.dp else 11.dp,
                            vertical = 6.dp
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Update Available",
                            tint = if (isFocused) WaveColors.BgPrimary else WaveColors.SuccessGreen,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (compactWidth) "v$otaUpdateVersion" else "Update v$otaUpdateVersion",
                            color = if (isFocused) WaveColors.BgPrimary else Color.White,
                            fontSize = if (compactWidth) 11.sp else 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            TvFocusableSurface(
                onClick = onOpenSearch,
                shape = CircleShape,
                normalColor = if (currentRoute == AppRoute.SEARCH) WaveColors.BgFocus else WaveColors.BgElevated,
                focusedColor = Color.White,
                focusScale = 1.08f
            ) { isFocused ->
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search",
                    tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                    modifier = Modifier
                        .padding(if (compactWidth) 8.dp else 9.dp)
                        .size(if (compactWidth) 19.dp else 20.dp)
                )
            }

            TvFocusableSurface(
                onClick = onOpenSettings,
                shape = CircleShape,
                normalColor = if (currentRoute == AppRoute.SETTINGS || currentRoute == AppRoute.QR_SETUP) {
                    WaveColors.BgFocus
                } else {
                    WaveColors.BgElevated
                }
                ,
                focusedColor = Color.White,
                focusScale = 1.08f
            ) { isFocused ->
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Settings",
                    tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                    modifier = Modifier
                        .padding(if (compactWidth) 8.dp else 9.dp)
                        .size(if (compactWidth) 19.dp else 20.dp)
                )
            }

            if (!compactWidth) {
                Text(
                    text = EpgTimeUtils.formatTime(nowMs),
                    color = WaveColors.TextSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }
    }
}

@Composable
fun MobileBottomNavBar(
    currentRoute: AppRoute,
    onSelectTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF101014))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.08f))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            AppTab.entries.forEach { tab ->
                val isSelected = when (tab) {
                    AppTab.HOME -> currentRoute == AppRoute.HOME
                    AppTab.SPORTS -> currentRoute == AppRoute.SPORTS
                    AppTab.LIVE -> currentRoute == AppRoute.LIVE
                    AppTab.LIBRARY -> currentRoute == AppRoute.LIBRARY
                }
                val icon = when (tab) {
                    AppTab.HOME -> Icons.Rounded.Home
                    AppTab.SPORTS -> Icons.Rounded.EmojiEvents
                    AppTab.LIVE -> Icons.Rounded.LiveTv
                    AppTab.LIBRARY -> Icons.Rounded.VideoLibrary
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectTab(tab) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tab.label,
                        tint = if (isSelected) Color.White else WaveColors.TextMuted,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        color = if (isSelected) Color.White else WaveColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (isSelected) WaveColors.AccentRed else Color.Transparent)
                    )
                }
            }
        }
    }
}
