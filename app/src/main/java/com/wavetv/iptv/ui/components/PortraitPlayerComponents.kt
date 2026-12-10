package com.wavetv.iptv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.player.PlayerUiState
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun DockedMiniPlayerOverlay(
    channel: ChannelEntity?,
    currentShowTitle: String?,
    onExpand: () -> Unit,
    onStop: () -> Unit,
    onEnterPip: (() -> Unit)? = null,
    onRotateLandscape: (() -> Unit)? = null,
    onDragDelta: ((Float) -> Unit)? = null,
    onDragEnd: ((Float) -> Unit)? = null
) {
    val latestExpand by rememberUpdatedState(onExpand)
    val latestStop by rememberUpdatedState(onStop)
    val latestDragDelta by rememberUpdatedState(onDragDelta)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(onDragDelta != null, onDragEnd != null) {
                val upThresholdPx = 32.dp.toPx()
                val downThresholdPx = 42.dp.toPx()
                var dragTotalY = 0f
                var handledClose = false
                var startedContinuousDrag = false
                var dragEnded = false
                val hasContinuous = latestDragDelta != null && latestDragEnd != null
                try {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragTotalY = 0f
                            handledClose = false
                            startedContinuousDrag = false
                            dragEnded = false
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            dragTotalY += dragAmount
                            if (hasContinuous) {
                                if (startedContinuousDrag || dragTotalY < 0f || dragAmount < 0f) {
                                    startedContinuousDrag = true
                                    latestDragDelta?.invoke(dragAmount)
                                } else if (!handledClose && dragTotalY >= downThresholdPx) {
                                    handledClose = true
                                    latestStop()
                                }
                            } else if (!handledClose) {
                                when {
                                    dragTotalY <= -upThresholdPx -> {
                                        handledClose = true
                                        latestExpand()
                                    }
                                    dragTotalY >= downThresholdPx -> {
                                        handledClose = true
                                        latestStop()
                                    }
                                }
                            }
                        },
                        onDragEnd = {
                            dragEnded = true
                            if (hasContinuous && startedContinuousDrag) {
                                startedContinuousDrag = false
                                latestDragEnd?.invoke(dragTotalY)
                            }
                        },
                        onDragCancel = {
                            dragEnded = true
                            if (hasContinuous && startedContinuousDrag) {
                                startedContinuousDrag = false
                                latestDragEnd?.invoke(dragTotalY)
                            }
                        }
                    )
                } finally {
                    if (hasContinuous && startedContinuousDrag && !dragEnded) {
                        latestDragEnd?.invoke(dragTotalY)
                    }
                }
            }
            .clickable { onExpand() }
    ) {
        if (onRotateLandscape != null) {
            MiniPlayerIconButton(
                icon = Icons.Rounded.Fullscreen,
                contentDescription = "Fullscreen Landscape",
                size = 26.dp,
                iconSize = 15.dp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                onClick = onRotateLandscape
            )
        }

        MiniPlayerIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "Close Mini-Player",
            tint = Color(0xFFFF8C94),
            size = 26.dp,
            iconSize = 15.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp),
            onClick = onStop
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.85f)
                        )
                    )
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(WaveColors.AccentRed)
            )
            Text(
                text = channel?.let { "${it.channelNumber} • ${it.name}" } ?: "Live TV",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MiniPlayerIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: Dp = 32.dp,
    iconSize: Dp = 17.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFF222228).copy(alpha = 0.88f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
fun PortraitPlayerChannelPanel(
    playerState: PlayerUiState,
    visibleChannels: List<ChannelEntity>,
    favoriteChannels: List<ChannelEntity>,
    recentChannels: List<ChannelEntity>,
    visibleGroups: List<GroupCount>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    onWatchChannel: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onExitFullscreen: () -> Unit,
    onRotateLandscape: (() -> Unit)?,
    onDragDelta: ((Float) -> Unit)? = null,
    onDragEnd: ((Float) -> Unit)? = null
) {
    if (playerState.isDvrPlayback) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(WaveColors.BgPrimary)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = playerState.dvrTitle.ifBlank { "DVR Recording" },
                        color = WaveColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (playerState.dvrSubtitle.isNotBlank()) {
                        Text(
                            text = playerState.dvrSubtitle,
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onRotateLandscape != null) {
                            PortraitChipButton(
                                icon = Icons.Rounded.Fullscreen,
                                label = "Landscape Fullscreen",
                                onClick = onRotateLandscape
                            )
                        }
                        PortraitChipButton(
                            icon = Icons.Rounded.ArrowBack,
                            label = "Back to Library",
                            onClick = onExitFullscreen
                        )
                    }
                }
            }
        }
        return
    }

    val currentChannel = playerState.currentChannel?.let { cur ->
        visibleChannels.firstOrNull { it.id == cur.id } ?: cur
    }
    val currentShow = currentChannel?.let { nowNextByTvgId[it.tvgId]?.now }

    val groupTabs = remember(visibleGroups, favoriteChannels.isNotEmpty(), recentChannels.isNotEmpty()) {
        buildList {
            add("All")
            if (favoriteChannels.isNotEmpty()) add("Favorites")
            if (recentChannels.isNotEmpty()) add("Recent")
            visibleGroups.forEach { add(it.groupTitle) }
        }
    }
    val normalizedSelectedGroup = if (selectedGroup == "Recents") "Recent" else selectedGroup
    val effectiveGroup = if (normalizedSelectedGroup in groupTabs) normalizedSelectedGroup else "All"

    val filteredChannels = remember(effectiveGroup, visibleChannels, favoriteChannels, recentChannels) {
        when (effectiveGroup) {
            "All" -> visibleChannels
            "Favorites" -> favoriteChannels
            "Recent", "Recents" -> recentChannels
            else -> visibleChannels.filter { it.groupTitle == effectiveGroup }
        }
    }

    val groupListState = rememberLazyListState()
    LaunchedEffect(effectiveGroup, groupTabs) {
        val gIdx = groupTabs.indexOf(effectiveGroup)
        if (gIdx >= 0) {
            val visibleIndices = groupListState.layoutInfo.visibleItemsInfo.map { it.index }
            if (visibleIndices.isEmpty() || gIdx !in visibleIndices) {
                groupListState.scrollToItem((gIdx - 1).coerceAtLeast(0))
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(effectiveGroup, currentChannel?.id) {
        val idx = filteredChannels.indexOfFirst { it.id == currentChannel?.id }
        if (idx >= 0) {
            listState.scrollToItem((idx - 2).coerceAtLeast(0))
        } else {
            listState.scrollToItem(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveColors.BgPrimary)
    ) {
        // Now Playing info strip + quick actions (pull down to minimize to corner)
        if (currentChannel != null) {
            val latestExitFullscreen by rememberUpdatedState(onExitFullscreen)
            val latestDragDelta by rememberUpdatedState(onDragDelta)
            val latestDragEnd by rememberUpdatedState(onDragEnd)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(onDragDelta != null, onDragEnd != null) {
                        val hasContinuous = latestDragDelta != null && latestDragEnd != null
                        if (hasContinuous) {
                            var totalDragY = 0f
                            var dragStarted = false
                            var dragEnded = false
                            try {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        totalDragY = 0f
                                        dragStarted = true
                                        dragEnded = false
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragStarted = true
                                        totalDragY += dragAmount
                                        latestDragDelta?.invoke(dragAmount)
                                    },
                                    onDragEnd = {
                                        dragEnded = true
                                        if (dragStarted) {
                                            dragStarted = false
                                            latestDragEnd?.invoke(totalDragY)
                                        }
                                    },
                                    onDragCancel = {
                                        dragEnded = true
                                        if (dragStarted) {
                                            dragStarted = false
                                            latestDragEnd?.invoke(totalDragY)
                                        }
                                    }
                                )
                            } finally {
                                if (dragStarted && !dragEnded) {
                                    latestDragEnd?.invoke(totalDragY)
                                }
                            }
                        } else {
                            val downThresholdPx = 36.dp.toPx()
                            var dragTotalY = 0f
                            var handled = false
                            detectVerticalDragGestures(
                                onDragStart = {
                                    dragTotalY = 0f
                                    handled = false
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    dragTotalY += dragAmount
                                    if (!handled && dragTotalY >= downThresholdPx) {
                                        handled = true
                                        latestExitFullscreen()
                                    }
                                }
                            )
                        }
                    }
                    .background(WaveColors.BgElevated)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ChannelLogoBox(
                    channelName = currentChannel.name,
                    logoUrl = currentChannel.logoUrl,
                    size = 38.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${currentChannel.channelNumber} • ${currentChannel.name}",
                        color = WaveColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (currentShow != null) {
                            "${currentShow.title} • ${EpgTimeUtils.formatRemaining(currentShow.endTimeMs, nowMs)}"
                        } else {
                            currentChannel.groupTitle
                        },
                        color = WaveColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MiniPlayerIconButton(
                    icon = if (currentChannel.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (currentChannel.isFavorite) WaveColors.AccentRed else WaveColors.TextPrimary,
                    onClick = { onToggleFavorite(currentChannel) }
                )
                if (onRotateLandscape != null) {
                    MiniPlayerIconButton(
                        icon = Icons.Rounded.Fullscreen,
                        contentDescription = "Landscape Fullscreen",
                        onClick = onRotateLandscape
                    )
                }
                MiniPlayerIconButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Minimize to Browse",
                    onClick = onExitFullscreen
                )
            }
        }

        // Group filter chips
        LazyRow(
            state = groupListState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(groupTabs, key = { "pgrp_$it" }) { grp ->
                val selected = grp == effectiveGroup
                val chipLabel = if (grp == "Recent") "Recents" else grp
                Surface(
                    color = if (selected) Color.White else WaveColors.BgCard,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.clickable { onSelectGroup(grp) }
                ) {
                    Text(
                        text = chipLabel,
                        color = if (selected) WaveColors.BgPrimary else WaveColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Fast scrollable channel switcher
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(filteredChannels, key = { "pch_${it.id}" }) { ch ->
                val isPlayingThis = ch.id == currentChannel?.id
                val show = nowNextByTvgId[ch.tvgId]?.now
                Surface(
                    color = if (isPlayingThis) Color(0xFF281D24) else WaveColors.BgElevated,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (!isPlayingThis) {
                                onWatchChannel(ch)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = ch.channelNumber.toString(),
                            color = if (isPlayingThis) WaveColors.AccentRed else WaveColors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.widthIn(min = 36.dp)
                        )
                        ChannelLogoBox(
                            channelName = ch.name,
                            logoUrl = ch.logoUrl,
                            size = 34.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ch.name,
                                color = WaveColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = show?.title ?: ch.groupTitle,
                                color = WaveColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isPlayingThis) {
                            LiveBadgePill()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PortraitChipButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        color = WaveColors.BgCard,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = WaveColors.TextPrimary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = WaveColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
