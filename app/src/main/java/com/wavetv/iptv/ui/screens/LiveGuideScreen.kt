package com.wavetv.iptv.ui.screens

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import com.wavetv.iptv.MainViewModel
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.data.local.AppSettings
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.local.RecordingEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.dvr.ActiveRecordingStatus
import com.wavetv.iptv.player.PlayerController
import com.wavetv.iptv.player.PlayerUiState
import com.wavetv.iptv.ui.components.ChannelContextDialog
import com.wavetv.iptv.ui.components.FutureProgramDialog
import com.wavetv.iptv.ui.components.RecordDurationDialog
import com.wavetv.iptv.ui.components.SharedPlayerSurface
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TechBadgePill
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

private const val DP_PER_MIN = 4.2f
private val CHANNEL_COL_WIDTH = 216.dp
private val ROW_HEIGHT = 68.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiveGuideScreen(
    channels: List<ChannelEntity>,
    visibleGroups: List<GroupCount>,
    selectedGroup: String,
    focusedChannelFlow: StateFlow<ChannelEntity?>,
    programsByTvgId: Map<String, List<EpgProgramEntity>>,
    nowNextByTvgId: Map<String, NowNextProgram>,
    epgWindowStartMs: Long,
    nowMs: Long,
    settings: AppSettings,
    playerController: PlayerController,
    playerState: PlayerUiState,
    activeRecording: ActiveRecordingStatus?,
    scheduledRecordings: List<RecordingEntity>,
    driveState: DriveAccountState,
    onSelectGroup: (String) -> Unit,
    onFocusChannel: (ChannelEntity) -> Unit,
    onWatchChannel: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onHideChannel: (Long) -> Unit,
    onHideGroup: (String) -> Unit,
    onRecordChannelNow: (ChannelEntity, EpgProgramEntity?, Int) -> Unit,
    onStopRecording: () -> Unit,
    onScheduleRecording: (ChannelEntity, EpgProgramEntity) -> Unit,
    onCancelScheduled: (Long) -> Unit,
    onOpenQrSetup: () -> Unit,
    onShiftWindowHours: (Int) -> Unit,
    onJumpToNow: () -> Unit,
    onViewportChanged: (firstVisibleIndex: Int, visibleCount: Int) -> Unit,
    onOpenSettings: () -> Unit,
    channelListState: LazyListState = rememberLazyListState(),
    groupListState: LazyListState = rememberLazyListState(),
    timelineScrollState: ScrollState = rememberScrollState()
) {
    var contextChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var recordTargetChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var selectedFutureProgram by remember { mutableStateOf<Pair<ChannelEntity, EpgProgramEntity>?>(null) }
    val coroutineScope = rememberCoroutineScope()
    var pendingFocusChannelId by remember {
        mutableStateOf<Long?>(
            playerState.currentChannel?.id?.takeIf { id -> channels.any { it.id == id } }
                ?: focusedChannelFlow.value?.id
        )
    }
    var isFocusInChannelGrid by remember { mutableStateOf(false) }
    var pendingFocusGroupTitle by remember { mutableStateOf<String?>(null) }

    val groupTabs = remember(visibleGroups) {
        buildList {
            add("All" to null)
            add("Favorites" to null)
            add("Recent" to null)
            visibleGroups.forEach { add(it.groupTitle to it.count) }
        }
    }

    LaunchedEffect(selectedGroup, groupTabs) {
        val normalized = if (selectedGroup == "Recents") "Recent" else selectedGroup
        val idx = groupTabs.indexOfFirst { it.first == normalized }
        if (idx >= 0) {
            val visibleIndices = groupListState.layoutInfo.visibleItemsInfo.map { it.index }
            if (visibleIndices.isEmpty() || idx !in visibleIndices) {
                groupListState.scrollToItem((idx - 1).coerceAtLeast(0))
            }
        }
    }

    val layout = LocalWaveLayout.current
    val compactPortrait = layout.isCompactPortrait
    val compactWidth = layout.isCompactWidth
    val hPad = if (compactWidth) 12.dp else 36.dp
    val channelColWidth = if (compactWidth) 136.dp else CHANNEL_COL_WIDTH
    val hasBackgroundStream = playerState.hasActiveLiveStream && !compactPortrait
    val isHomeDvr = driveState.accountEmail.startsWith("Home Server DVR")

    BackHandler(enabled = !compactPortrait && isFocusInChannelGrid) {
        pendingFocusChannelId = null
        pendingFocusGroupTitle = selectedGroup
    }

    LaunchedEffect(pendingFocusGroupTitle, groupTabs) {
        val targetTitle = pendingFocusGroupTitle ?: return@LaunchedEffect
        val idx = groupTabs.indexOfFirst { it.first == targetTitle }
        if (idx < 0) {
            val fallback = groupTabs.firstOrNull()?.first
            if (fallback != null && fallback != targetTitle) {
                pendingFocusGroupTitle = fallback
            } else {
                pendingFocusGroupTitle = null
            }
            return@LaunchedEffect
        }
        val visibleIndices = groupListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (visibleIndices.isEmpty() || idx !in visibleIndices) {
            groupListState.scrollToItem((idx - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(pendingFocusChannelId, channels) {
        val targetId = pendingFocusChannelId ?: return@LaunchedEffect
        if (channels.isEmpty()) return@LaunchedEffect
        val idx = channels.indexOfFirst { it.id == targetId }
        if (idx < 0) {
            pendingFocusChannelId = null
            return@LaunchedEffect
        }
        // Let LazyColumn complete its initial measure at the preserved scroll offset before checking visibility
        delay(32L)
        val visibleIndices = channelListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (visibleIndices.isEmpty() || idx !in visibleIndices) {
            val targetTop = (idx - 2).coerceAtLeast(0)
            channelListState.scrollToItem(targetTop)
            onViewportChanged(targetTop, 20)
        }
    }

    LaunchedEffect(channelListState) {
        snapshotFlow {
            channelListState.firstVisibleItemIndex to channelListState.layoutInfo.visibleItemsInfo.size
        }.collect { (first, count) ->
            onViewportChanged(first, count)
        }
    }

    val windowEndMs = epgWindowStartMs + MainViewModel.EPG_WINDOW_HOURS * 3600_000L
    val totalMinutes = MainViewModel.EPG_WINDOW_HOURS * 60
    val timelineTotalWidth = (totalMinutes * DP_PER_MIN).dp

    val slotStarts = remember(epgWindowStartMs) {
        (0 until MainViewModel.EPG_WINDOW_HOURS * 2).map { idx ->
            epgWindowStartMs + idx * 30 * 60_000L
        }
    }

    // Keep the horizontal timeline anchored so the NOW line sits ~30 min from the left edge:
    // on first composition, whenever the window start changes, and when "Now" is pressed.
    val density = LocalDensity.current
    val latestNowMs by rememberUpdatedState(nowMs)
    val latestWindowStartMs by rememberUpdatedState(epgWindowStartMs)
    suspend fun scrollTimelineToNow(animated: Boolean) {
        // Wait (briefly) for the first layout pass so maxValue is known (it is Int.MAX_VALUE before measure).
        withTimeoutOrNull(1_000L) {
            snapshotFlow { timelineScrollState.maxValue }.first { it in 1 until Int.MAX_VALUE }
        }
        val targetPx = with(density) {
            nowScrollTargetDp(latestNowMs, latestWindowStartMs).dp.roundToPx()
        }.coerceIn(0, timelineScrollState.maxValue.coerceAtLeast(0))
        if (animated) timelineScrollState.animateScrollTo(targetPx) else timelineScrollState.scrollTo(targetPx)
    }
    var isFirstTimelineAnchor by remember { mutableStateOf(true) }
    LaunchedEffect(epgWindowStartMs) {
        val animated = !isFirstTimelineAnchor
        isFirstTimelineAnchor = false
        scrollTimelineToNow(animated)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (hasBackgroundStream) Color.Transparent else WaveColors.BgPrimary)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown &&
                    (ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU ||
                        ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BOOKMARK)
                ) {
                    val targetChannel = focusedChannelFlow.value ?: channels.firstOrNull()
                    if (targetChannel != null) {
                        contextChannel = targetChannel
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
    ) {
        // 1. Compact non-scrolling Preview & Program Info strip (isolated so D-pad row focus only recomposes this header)
        if (!compactPortrait && channels.isNotEmpty()) {
            LiveGuidePreviewHeader(
                focusedChannelFlow = focusedChannelFlow,
                channels = channels,
                nowNextByTvgId = nowNextByTvgId,
                nowMs = nowMs,
                hPad = hPad,
                hasBackgroundStream = hasBackgroundStream,
                playerState = playerState,
                settings = settings,
                onWatchChannel = onWatchChannel,
                onContextChannel = { contextChannel = it }
            )
        }

        // 2. Group Chips + Time Shift Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WaveColors.BgPrimary)
                .padding(horizontal = hPad, vertical = if (compactWidth) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactWidth) 8.dp else 12.dp)
        ) {
            LazyRow(
                state = groupListState,
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(groupTabs, key = { it.first }) { (title, count) ->
                    val isSelected = selectedGroup == title
                    val chipFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(pendingFocusGroupTitle == title) {
                        if (pendingFocusGroupTitle == title) {
                            delay(50L)
                            runCatching { chipFocusRequester.requestFocus() }
                            if (pendingFocusGroupTitle == title) {
                                pendingFocusGroupTitle = null
                            }
                        }
                    }
                    TvFocusableSurface(
                        onClick = {
                            if (title != selectedGroup) {
                                pendingFocusChannelId = null
                                onSelectGroup(title)
                                coroutineScope.launch {
                                    channelListState.scrollToItem(0)
                                    onViewportChanged(0, 20)
                                }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color(0xFF3A3A3A),
                        selected = isSelected,
                        selectedColor = Color(0xFFEAEAEA),
                        focusScale = 1.04f,
                        borderWidth = 2.dp,
                        modifier = Modifier.focusRequester(chipFocusRequester)
                    ) { isFocused ->
                        val label = if (count != null) "$title ($count)" else title
                        Text(
                            text = label,
                            color = if (isSelected || isFocused) {
                                if (isSelected) WaveColors.BgPrimary else Color.White
                            } else {
                                WaveColors.TextSecondary
                            },
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // EPG time controls
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TimeShiftButton(
                    icon = Icons.Rounded.ChevronLeft,
                    label = "-2h",
                    onClick = { onShiftWindowHours(-2) }
                )
                TimeShiftButton(
                    icon = Icons.Rounded.Schedule,
                    label = "Now",
                    onClick = {
                        onJumpToNow()
                        coroutineScope.launch { scrollTimelineToNow(animated = true) }
                    }
                )
                TimeShiftButton(
                    icon = Icons.Rounded.ChevronRight,
                    label = "+2h",
                    onClick = { onShiftWindowHours(2) }
                )
            }
        }

        if (channels.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (selectedGroup == "All") "No channels loaded yet" else "No channels in \"$selectedGroup\"",
                        color = WaveColors.TextSecondary,
                        fontSize = 16.sp
                    )
                    TvFocusableSurface(
                        onClick = if (selectedGroup == "All") onOpenSettings else {
                            { onSelectGroup("All") }
                        },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White
                    ) { isFocused ->
                        Text(
                            text = if (selectedGroup == "All") "Add Playlist in Settings" else "Show All Channels",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            return@Column
        }

        // 3. Synchronized Sticky Time Header Row
        val nowOffsetDp = ((nowMs - epgWindowStartMs).toFloat() / 60_000f * DP_PER_MIN)
            .takeIf { it >= 0f && it <= totalMinutes * DP_PER_MIN }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(if (hasBackgroundStream) WaveColors.BgElevated.copy(alpha = 0.84f) else WaveColors.BgElevated)
                .padding(start = hPad, end = hPad),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(channelColWidth)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "CHANNELS (${channels.size})",
                    color = WaveColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(timelineScrollState)
            ) {
                Row(modifier = Modifier.width(timelineTotalWidth).fillMaxHeight()) {
                    slotStarts.forEach { slotMs ->
                        val isNowSlot = nowMs in slotMs until (slotMs + 30 * 60_000L)
                        Box(
                            modifier = Modifier
                                .width((30 * DP_PER_MIN).dp)
                                .fillMaxHeight()
                                .border(0.5.dp, WaveColors.BorderSubtle.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = if (isNowSlot) "NOW • ${EpgTimeUtils.formatTime(slotMs)}" else EpgTimeUtils.formatTime(slotMs),
                                color = if (isNowSlot) WaveColors.AccentRed else WaveColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isNowSlot) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(start = 10.dp)
                            )
                        }
                    }
                }
                if (nowOffsetDp != null) {
                    Box(
                        modifier = Modifier
                            .offset(x = nowOffsetDp.dp)
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(WaveColors.AccentRed)
                    )
                }
            }
        }

        // 4. Channel + Program EPG Rows
        val scheduledByChannel = remember(scheduledRecordings) {
            scheduledRecordings.groupBy { it.channelId }
        }
        LazyColumn(
            state = channelListState,
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { isFocusInChannelGrid = it.hasFocus },
            contentPadding = PaddingValues(start = hPad, end = hPad, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(channels, key = { it.id }, contentType = { "epg_row" }) { channel ->
                EpgChannelRow(
                    channel = channel,
                    channelColWidth = channelColWidth,
                    compactChannelCell = compactWidth,
                    programs = programsByTvgId[channel.tvgId].orEmpty(),
                    windowStartMs = epgWindowStartMs,
                    windowEndMs = windowEndMs,
                    nowMs = nowMs,
                    nowOffsetDp = nowOffsetDp,
                    timelineTotalWidth = timelineTotalWidth,
                    timelineScrollState = timelineScrollState,
                    isCurrentlyPlaying = playerState.currentChannel?.id == channel.id,
                    isRecordingChannel = activeRecording?.matchesChannel(channel) == true,
                    scheduledForChannel = scheduledByChannel[channel.id].orEmpty(),
                    shouldRequestFocus = channel.id == pendingFocusChannelId,
                    onFocusRestored = {
                        if (pendingFocusChannelId == channel.id) {
                            pendingFocusChannelId = null
                        }
                    },
                    onFocused = { onFocusChannel(channel) },
                    onClickChannel = { onWatchChannel(channel) },
                    onClickSegment = { seg ->
                        val prog = seg.programEntity
                        if (!seg.isPlaceholder && prog != null && seg.startMs > nowMs) {
                            selectedFutureProgram = channel to prog
                        } else {
                            onWatchChannel(channel)
                        }
                    },
                    onLongClick = { contextChannel = channel }
                )
            }
        }
    }

    contextChannel?.let { ch ->
        ChannelContextDialog(
            channel = ch,
            isRecordingThisChannel = activeRecording?.matchesChannel(ch) == true,
            onWatchFullscreen = { onWatchChannel(ch) },
            onRecordNow = { recordTargetChannel = ch },
            onStopRecording = onStopRecording,
            onToggleFavorite = { onToggleFavorite(ch) },
            onHideChannel = { onHideChannel(ch.id) },
            onHideGroup = { onHideGroup(ch.groupTitle) },
            onDismiss = { contextChannel = null },
            recordLabel = if (isHomeDvr) "Record on Home DVR" else "Record to Google Drive"
        )
    }

    recordTargetChannel?.let { ch ->
        val currentShow = nowNextByTvgId[ch.tvgId]?.now
        RecordDurationDialog(
            channel = ch,
            programTitle = currentShow?.title ?: ch.name,
            currentShowEndMs = currentShow?.endTimeMs,
            nowMs = nowMs,
            isDriveConnected = driveState.isConnected,
            driveEmail = driveState.accountEmail,
            onSelectDurationMinutes = { mins -> onRecordChannelNow(ch, currentShow, mins) },
            onOpenQrSetup = onOpenQrSetup,
            onDismiss = { recordTargetChannel = null }
        )
    }

    selectedFutureProgram?.let { (ch, prog) ->
        val matchingScheduled = scheduledRecordings.firstOrNull {
            it.channelId == ch.id && it.scheduledStartMs == prog.startTimeMs
        }
        FutureProgramDialog(
            channel = ch,
            program = prog,
            isAlreadyScheduled = matchingScheduled != null,
            isDriveConnected = driveState.isConnected,
            onScheduleRecording = { onScheduleRecording(ch, prog) },
            onCancelSchedule = { matchingScheduled?.let { onCancelScheduled(it.id) } },
            onWatchChannelNow = { onWatchChannel(ch) },
            onOpenQrSetup = onOpenQrSetup,
            onDismiss = { selectedFutureProgram = null },
            isHomeDvr = isHomeDvr
        )
    }
}

@Composable
private fun LiveGuidePreviewHeader(
    focusedChannelFlow: StateFlow<ChannelEntity?>,
    channels: List<ChannelEntity>,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    hPad: Dp,
    hasBackgroundStream: Boolean,
    playerState: PlayerUiState,
    settings: AppSettings,
    onWatchChannel: (ChannelEntity) -> Unit,
    onContextChannel: (ChannelEntity) -> Unit
) {
    val focusedChannel by focusedChannelFlow.collectAsState()
    val activeChannel = focusedChannel ?: channels.firstOrNull() ?: return
    val focusedNowNext = nowNextByTvgId[activeChannel.tvgId]
    val focusedProgram = focusedNowNext?.now

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .background(if (hasBackgroundStream) WaveColors.BgElevated.copy(alpha = 0.76f) else WaveColors.BgElevated)
            .padding(horizontal = hPad, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChannelLogoBox(
                    channelName = activeChannel.name,
                    logoUrl = activeChannel.logoUrl,
                    size = 28.dp
                )
                LiveBadgePill()
                Text(
                    text = "${activeChannel.channelNumber} • ${activeChannel.name}",
                    color = WaveColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (activeChannel.isFavorite) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = WaveColors.AccentRed,
                        modifier = Modifier.size(14.dp)
                    )
                }
                if (playerState.videoSizeLabel.isNotBlank() &&
                    playerState.currentChannel?.id == activeChannel.id
                ) {
                    TechBadgePill(playerState.videoSizeLabel)
                }
            }

            Text(
                text = focusedProgram?.title ?: "Live Broadcast • ${activeChannel.name}",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (focusedProgram != null) {
                val progress = EpgTimeUtils.progressFraction(
                    focusedProgram.startTimeMs,
                    focusedProgram.endTimeMs,
                    nowMs
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${EpgTimeUtils.formatTimeRange(focusedProgram.startTimeMs, focusedProgram.endTimeMs)} (${EpgTimeUtils.formatRemaining(focusedProgram.endTimeMs, nowMs)})",
                        color = WaveColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .width(140.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .fillMaxHeight()
                                .background(WaveColors.AccentRed)
                        )
                    }
                    if (focusedProgram.category.isNotBlank()) {
                        TechBadgePill(focusedProgram.category)
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = focusedNowNext?.next?.let { "Up Next: ${it.title} (${EpgTimeUtils.formatTime(it.startTimeMs)})" }
                        ?: focusedProgram?.description?.takeIf { it.isNotBlank() }
                        ?: activeChannel.groupTitle,
                    color = WaveColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (settings.showRemoteHints) {
                    Text(
                        text = "OK: Watch  •  Back: Categories  •  Hold OK or press Menu: Options / Record",
                        color = WaveColors.TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        val playingChannel = playerState.currentChannel?.takeIf { playerState.hasActiveLiveStream }
        TvFocusableSurface(
            onClick = { onWatchChannel(playingChannel ?: activeChannel) },
            onLongClick = { onContextChannel(activeChannel) },
            shape = RoundedCornerShape(10.dp),
            normalColor = if (playingChannel != null) Color.Black.copy(alpha = 0.35f) else Color.Black,
            focusedColor = Color.Black.copy(alpha = 0.55f),
            focusScale = 1.02f,
            modifier = Modifier.size(width = 178.dp, height = 100.dp)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (playingChannel != null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ChannelLogoBox(
                            channelName = playingChannel.name,
                            logoUrl = playingChannel.logoUrl,
                            size = 40.dp
                        )
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = "Now Playing: ${playingChannel.name}",
                            color = Color.White,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color(0xFF1F1F26), Color(0xFF101014)))),
                        contentAlignment = Alignment.Center
                    ) {
                        ChannelLogoBox(
                            channelName = activeChannel.name,
                            logoUrl = activeChannel.logoUrl,
                            size = 48.dp
                        )
                    }
                }

                if (playingChannel != null && playerState.isBuffering) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = if (playerState.retryAttempt > 0) "Reconnecting..." else "Loading...",
                            color = Color.White,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeShiftButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        normalColor = WaveColors.BgCard,
        focusedColor = Color.White,
        focusScale = 1.05f,
        borderWidth = 2.dp
    ) { isFocused ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextSecondary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun EpgChannelRow(
    channel: ChannelEntity,
    channelColWidth: Dp = CHANNEL_COL_WIDTH,
    compactChannelCell: Boolean = false,
    programs: List<EpgProgramEntity>,
    windowStartMs: Long,
    windowEndMs: Long,
    nowMs: Long,
    nowOffsetDp: Float?,
    timelineTotalWidth: Dp,
    timelineScrollState: ScrollState,
    isCurrentlyPlaying: Boolean,
    isRecordingChannel: Boolean,
    scheduledForChannel: List<RecordingEntity>,
    shouldRequestFocus: Boolean,
    onFocusRestored: () -> Unit,
    onFocused: () -> Unit,
    onClickChannel: () -> Unit,
    onClickSegment: (TimelineSegment) -> Unit,
    onLongClick: () -> Unit
) {
    val rowFocusRequester = remember { FocusRequester() }
    LaunchedEffect(shouldRequestFocus) {
        if (shouldRequestFocus) {
            delay(60L)
            runCatching { rowFocusRequester.requestFocus() }
            onFocusRestored()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compactChannelCell) 6.dp else 8.dp)
    ) {
        // Left Fixed Channel Cell
        TvFocusableSurface(
            onClick = onClickChannel,
            onLongClick = onLongClick,
            onFocused = onFocused,
            shape = RoundedCornerShape(10.dp),
            normalColor = if (isCurrentlyPlaying) Color(0xFF232329) else WaveColors.BgElevated,
            focusedColor = WaveColors.BgFocus,
            focusScale = 1.02f,
            modifier = Modifier
                .focusRequester(rowFocusRequester)
                .width(channelColWidth)
                .fillMaxHeight()
        ) { isFocused ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (compactChannelCell) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compactChannelCell) 7.dp else 10.dp)
            ) {
                if (!compactChannelCell) {
                    Text(
                        text = channel.channelNumber.toString(),
                        color = WaveColors.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.widthIn(min = 40.dp)
                    )
                }
                ChannelLogoBox(
                    channelName = channel.name,
                    logoUrl = channel.logoUrl,
                    size = if (compactChannelCell) 30.dp else 38.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channel.name,
                        color = if (isFocused) Color.White else WaveColors.TextPrimary,
                        fontSize = if (compactChannelCell) 12.sp else 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (compactChannelCell) "CH ${channel.channelNumber}" else channel.groupTitle,
                        color = WaveColors.TextMuted,
                        fontSize = if (compactChannelCell) 10.sp else 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isRecordingChannel) {
                    Icon(
                        imageVector = Icons.Rounded.FiberManualRecord,
                        contentDescription = "Recording",
                        tint = WaveColors.AccentRed,
                        modifier = Modifier.size(14.dp)
                    )
                } else if (channel.isFavorite) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = WaveColors.AccentRed,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        // Right Synchronized Program Timeline Strip
        val slots = remember(programs, windowStartMs, windowEndMs) {
            buildTimelineSegments(programs, windowStartMs, windowEndMs, channel.name)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(timelineScrollState)
        ) {
            // Absolute positioning: each cell starts at its true time offset so the grid never
            // drifts away from the time header / NOW line, regardless of how short shows are.
            Box(
                modifier = Modifier
                    .width(timelineTotalWidth)
                    .fillMaxHeight()
            ) {
                slots.forEach { seg ->
                    val segOffsetDp = timelineOffsetDp(seg.startMs, windowStartMs)
                    val segWidthDp = timelineCellWidthDp(seg)
                    val segWidth = segWidthDp.dp
                    val isNarrow = segWidthDp < 48f
                    val isTiny = segWidthDp < 20f
                    val isLive = nowMs in seg.startMs until seg.endMs
                    val isScheduledSeg = !seg.isPlaceholder && scheduledForChannel.any {
                        it.scheduledStartMs == seg.programEntity?.startTimeMs
                    }
                    val progress = if (isLive) {
                        EpgTimeUtils.progressFraction(seg.startMs, seg.endMs, nowMs)
                    } else {
                        0f
                    }
                    TvFocusableSurface(
                        onClick = { onClickSegment(seg) },
                        onLongClick = onLongClick,
                        onFocused = onFocused,
                        shape = RoundedCornerShape(8.dp),
                        normalColor = when {
                            seg.isPlaceholder -> Color(0xFF151518)
                            isLive -> Color(0xFF22242C)
                            else -> WaveColors.BgElevated
                        },
                        focusedColor = Color(0xFF333640),
                        focusScale = 1.015f,
                        borderWidth = 2.dp,
                        modifier = Modifier
                            .offset(x = segOffsetDp.dp)
                            .width(segWidth)
                            .fillMaxHeight()
                    ) { isFocused ->
                        Box(modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))) {
                            if (!isTiny) Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(
                                        horizontal = if (isNarrow) 4.dp else 12.dp,
                                        vertical = 10.dp
                                    ),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (!isNarrow && (isScheduledSeg || (isLive && isRecordingChannel))) {
                                        Icon(
                                            imageVector = Icons.Rounded.FiberManualRecord,
                                            contentDescription = "Scheduled or Recording",
                                            tint = WaveColors.AccentRed,
                                            modifier = Modifier.size(10.dp)
                                        )
                                    }
                                    Text(
                                        text = seg.title,
                                        color = when {
                                            isFocused -> Color.White
                                            seg.isPlaceholder -> WaveColors.TextMuted
                                            else -> WaveColors.TextPrimary
                                        },
                                        fontSize = if (isNarrow) 11.sp else 13.sp,
                                        fontWeight = if (isLive || isFocused) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = if (isNarrow) TextOverflow.Clip else TextOverflow.Ellipsis
                                    )
                                }
                                if (!isNarrow) {
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = EpgTimeUtils.formatTimeRange(seg.startMs, seg.endMs),
                                        color = WaveColors.TextMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip
                                    )
                                }
                            }

                            if (isLive) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .height(2.5.dp)
                                        .background(Color.White.copy(alpha = 0.14f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(progress)
                                            .fillMaxHeight()
                                            .background(WaveColors.AccentRed)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (nowOffsetDp != null) {
                Box(
                    modifier = Modifier
                        .offset(x = nowOffsetDp.dp)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(WaveColors.AccentRed.copy(alpha = 0.75f))
                )
            }
        }
    }
}

internal data class TimelineSegment(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val durationMin: Float,
    val isPlaceholder: Boolean,
    val programEntity: EpgProgramEntity? = null
)

/** Minimum visual width of a program cell (keeps 1-minute shows focusable). */
internal const val MIN_CELL_WIDTH_DP = 6f
/** Visual gutter between adjacent cells, taken out of the cell's own width (never shifts later cells). */
internal const val CELL_GAP_DP = 3f

/** Horizontal offset (dp) of [timeMs] from the start of the guide window. */
internal fun timelineOffsetDp(timeMs: Long, windowStartMs: Long): Float =
    (timeMs - windowStartMs) / 60_000f * DP_PER_MIN

/** Visual width (dp) of a segment cell: true duration minus gutter, floored at [MIN_CELL_WIDTH_DP]. */
internal fun timelineCellWidthDp(seg: TimelineSegment): Float =
    maxOf(seg.durationMin * DP_PER_MIN - CELL_GAP_DP, MIN_CELL_WIDTH_DP)

/** Target horizontal scroll (dp) that puts "now" ~30 minutes from the left edge of the timeline. */
internal fun nowScrollTargetDp(nowMs: Long, windowStartMs: Long, leadMinutes: Int = 30): Float =
    maxOf(0f, timelineOffsetDp(nowMs, windowStartMs) - leadMinutes * DP_PER_MIN)

internal fun buildTimelineSegments(
    programs: List<EpgProgramEntity>,
    windowStartMs: Long,
    windowEndMs: Long,
    channelName: String
): List<TimelineSegment> {
    val relevant = programs
        .filter { it.endTimeMs > windowStartMs && it.startTimeMs < windowEndMs }
        .sortedBy { it.startTimeMs }

    if (relevant.isEmpty()) {
        val totalMin = ((windowEndMs - windowStartMs) / 60_000f).coerceAtLeast(30f)
        return listOf(
            TimelineSegment(
                title = "Live Broadcast • $channelName",
                startMs = windowStartMs,
                endMs = windowEndMs,
                durationMin = totalMin,
                isPlaceholder = true
            )
        )
    }

    val segments = ArrayList<TimelineSegment>()
    var cursor = windowStartMs
    for (p in relevant) {
        val clippedStart = maxOf(p.startTimeMs, windowStartMs)
        val clippedEnd = minOf(p.endTimeMs, windowEndMs)
        if (clippedEnd <= cursor) continue

        if (clippedStart > cursor) {
            val gapMin = (clippedStart - cursor) / 60_000f
            if (gapMin >= 1f) {
                segments.add(
                    TimelineSegment(
                        title = if (gapMin >= 10f) "No Program Info" else "",
                        startMs = cursor,
                        endMs = clippedStart,
                        durationMin = gapMin,
                        isPlaceholder = true
                    )
                )
                cursor = clippedStart
            }
        }
        // Overlapping programs: start where the previous one really ended so cells never stack.
        val effectiveStart = maxOf(clippedStart, cursor)
        if (clippedEnd <= effectiveStart) continue
        // True duration (no artificial minimum) so every cell stays aligned with the time header.
        val durMin = (clippedEnd - effectiveStart) / 60_000f
        segments.add(
            TimelineSegment(
                title = p.title,
                startMs = effectiveStart,
                endMs = clippedEnd,
                durationMin = durMin,
                isPlaceholder = false,
                programEntity = p
            )
        )
        cursor = clippedEnd
    }

    if (cursor < windowEndMs) {
        val tailMin = (windowEndMs - cursor) / 60_000f
        if (tailMin >= 10f) {
            segments.add(
                TimelineSegment(
                    title = "No Program Info",
                    startMs = cursor,
                    endMs = windowEndMs,
                    durationMin = tailMin,
                    isPlaceholder = true
                )
            )
        }
    }
    return segments
}
