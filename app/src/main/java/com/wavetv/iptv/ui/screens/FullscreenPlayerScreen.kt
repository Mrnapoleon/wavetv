package com.wavetv.iptv.ui.screens

import android.app.Activity
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.data.local.AppSettings
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.local.VideoResizeMode
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.dvr.ActiveRecordingStatus
import com.wavetv.iptv.player.PlayerController
import com.wavetv.iptv.player.PlayerUiState
import com.wavetv.iptv.ui.components.DialogInitialFocus
import com.wavetv.iptv.ui.components.RecordDurationDialog
import com.wavetv.iptv.ui.components.SharedPlayerSurface
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TechBadgePill
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors
import kotlinx.coroutines.delay

@Composable
fun FullscreenPlayerScreen(
    playerController: PlayerController,
    playerState: PlayerUiState,
    visibleChannels: List<ChannelEntity>,
    favoriteChannels: List<ChannelEntity>,
    recentChannels: List<ChannelEntity>,
    visibleGroups: List<GroupCount>,
    selectedGroup: String = "All",
    onSelectGroup: (String) -> Unit = {},
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    settings: AppSettings,
    activeRecording: ActiveRecordingStatus?,
    driveState: DriveAccountState,
    onWatchChannel: (ChannelEntity) -> Unit,
    onZapChannel: (Int) -> ChannelEntity?,
    onRecallLastChannel: () -> ChannelEntity?,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onStartRecording: (ChannelEntity, EpgProgramEntity?, Int) -> Unit,
    onStopRecording: () -> Unit,
    onOpenQrSetup: () -> Unit,
    onExitFullscreen: () -> Unit,
    onEnterPip: (() -> Unit)? = null,
    onToggleOrientation: (() -> Unit)? = null,
    onPortraitDragDelta: ((Float) -> Unit)? = null,
    onPortraitDragEnd: ((Float) -> Unit)? = null
) {
    val context = LocalContext.current
    val layout = LocalWaveLayout.current
    val compactPortrait = layout.isCompactPortrait
    val isHandset = !layout.isTv

    // Keep TV screen awake during playback
    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var showOsd by remember { mutableStateOf(true) }
    var showDrawer by remember { mutableStateOf(false) }
    var showTracksDialog by remember { mutableStateOf(false) }
    var showRecordDialog by remember { mutableStateOf(false) }
    var showZapBanner by remember { mutableStateOf(false) }
    var osdInteractionTick by remember { mutableIntStateOf(0) }
    var zapTick by remember { mutableIntStateOf(0) }

    val rootFocusRequester = remember { FocusRequester() }
    val latestPortraitDragDelta by rememberUpdatedState(onPortraitDragDelta)
    val latestPortraitDragEnd by rememberUpdatedState(onPortraitDragEnd)
    val osdDefaultFocus = remember { FocusRequester() }
    val drawerDefaultFocus = remember { FocusRequester() }
    val errorPrimaryFocus = remember { FocusRequester() }

    // Error card (terminal failure or reconnecting) state
    val errorCardVisible = playerState.errorMessage != null
    val isTerminalError = playerState.isTerminalError

    // Direct channel-number entry (remote 0-9 keys)
    var digitBuffer by remember { mutableStateOf("") }
    var digitTick by remember { mutableIntStateOf(0) }
    var noMatchNumber by remember { mutableStateOf<Int?>(null) }

    val drawerListState = rememberLazyListState()

    val currentChannel = playerState.currentChannel?.let { cur ->
        visibleChannels.firstOrNull { it.id == cur.id } ?: cur
    }
    val nowNext = currentChannel?.let { nowNextByTvgId[it.tvgId] }
    val currentShow = nowNext?.now
    val nextShow = nowNext?.next

    val pendingDigitNumber = digitBuffer.toIntOrNull()
    val matchedDigitChannel = remember(pendingDigitNumber, visibleChannels) {
        pendingDigitNumber?.let { num -> visibleChannels.firstOrNull { it.channelNumber == num } }
    }

    fun commitDigitEntry() {
        val num = digitBuffer.toIntOrNull()
        digitBuffer = ""
        if (num != null) {
            val match = visibleChannels.firstOrNull { it.channelNumber == num }
            if (match != null) {
                noMatchNumber = null
                if (match.id != currentChannel?.id) {
                    onWatchChannel(match)
                }
                showOsd = false
                showZapBanner = true
                zapTick++
            } else {
                noMatchNumber = num
            }
        }
    }

    LaunchedEffect(digitBuffer, digitTick) {
        if (digitBuffer.isNotEmpty()) {
            delay(1800L)
            commitDigitEntry()
        }
    }

    LaunchedEffect(noMatchNumber) {
        if (noMatchNumber != null) {
            delay(2200L)
            noMatchNumber = null
        }
    }

    val quickSwitchChannels = remember(recentChannels, favoriteChannels, currentChannel) {
        (recentChannels + favoriteChannels)
            .distinctBy { it.id }
            .filter { it.id != currentChannel?.id }
            .take(12)
    }

    // Hide OSD when a terminal error arrives so D-pad focuses the Retry / Back buttons
    LaunchedEffect(isTerminalError) {
        if (isTerminalError) {
            showOsd = false
        }
    }

    // Auto-hide OSD after inactivity (remain visible while paused)
    LaunchedEffect(showOsd, osdInteractionTick, showDrawer, showTracksDialog, showRecordDialog, playerState.isPaused) {
        if (showOsd && !showDrawer && !showTracksDialog && !showRecordDialog && !playerState.isPaused) {
            delay(5500L)
            showOsd = false
        }
    }

    // Auto-hide Zap Banner
    LaunchedEffect(showZapBanner, zapTick) {
        if (showZapBanner) {
            delay(3500L)
            showZapBanner = false
        }
    }

    // Request focus appropriately as overlays or error cards open/close
    LaunchedEffect(showOsd, showDrawer, showTracksDialog, showRecordDialog, errorCardVisible) {
        when {
            showDrawer -> {
                delay(50L)
                runCatching { drawerDefaultFocus.requestFocus() }
            }
            errorCardVisible && !showOsd && !showTracksDialog && !showRecordDialog -> {
                delay(60L)
                runCatching { errorPrimaryFocus.requestFocus() }
            }
            showOsd && !showTracksDialog && !showRecordDialog -> runCatching { osdDefaultFocus.requestFocus() }
            !showOsd && !showDrawer && !showTracksDialog && !showRecordDialog -> runCatching { rootFocusRequester.requestFocus() }
        }
    }

    BackHandler(enabled = digitBuffer.isNotEmpty() || showRecordDialog || showTracksDialog || showDrawer) {
        when {
            digitBuffer.isNotEmpty() -> digitBuffer = ""
            showRecordDialog -> showRecordDialog = false
            showTracksDialog -> showTracksDialog = false
            showDrawer -> showDrawer = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .pointerInput(showDrawer, showTracksDialog, showRecordDialog) {
                detectTapGestures(
                    onTap = {
                        when {
                            showDrawer -> showDrawer = false
                            !showTracksDialog && !showRecordDialog -> {
                                showZapBanner = false
                                showOsd = !showOsd
                                osdInteractionTick++
                            }
                        }
                    }
                )
            }
            .pointerInput(
                isHandset,
                compactPortrait,
                playerState.isDvrPlayback,
                showDrawer,
                showTracksDialog,
                showRecordDialog,
                onToggleOrientation,
                onPortraitDragDelta != null,
                onPortraitDragEnd != null
            ) {
                if (isHandset && !showDrawer && !showTracksDialog && !showRecordDialog) {
                    if (compactPortrait) {
                        val hasContinuousDrag = latestPortraitDragDelta != null && latestPortraitDragEnd != null
                        if (hasContinuousDrag) {
                            var totalDragY = 0f
                            var dragStarted = false
                            var dragEnded = false
                            try {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        totalDragY = 0f
                                        dragStarted = true
                                        dragEnded = false
                                        showOsd = false
                                        showZapBanner = false
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragStarted = true
                                        totalDragY += dragAmount
                                        latestPortraitDragDelta?.invoke(dragAmount)
                                    },
                                    onDragEnd = {
                                        dragEnded = true
                                        if (dragStarted) {
                                            dragStarted = false
                                            latestPortraitDragEnd?.invoke(totalDragY)
                                        }
                                    },
                                    onDragCancel = {
                                        dragEnded = true
                                        if (dragStarted) {
                                            dragStarted = false
                                            latestPortraitDragEnd?.invoke(totalDragY)
                                        }
                                    }
                                )
                            } finally {
                                if (dragStarted && !dragEnded) {
                                    latestPortraitDragEnd?.invoke(totalDragY)
                                }
                            }
                        } else {
                            val thresholdPx = 42.dp.toPx()
                            var dragTotalY = 0f
                            var handledInGesture = false
                            detectVerticalDragGestures(
                                onDragStart = {
                                    dragTotalY = 0f
                                    handledInGesture = false
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    dragTotalY += dragAmount
                                    if (!handledInGesture) {
                                        when {
                                            dragTotalY >= thresholdPx -> {
                                                handledInGesture = true
                                                showOsd = false
                                                showZapBanner = false
                                                onExitFullscreen()
                                            }
                                            dragTotalY <= -thresholdPx -> {
                                                handledInGesture = true
                                                if (onToggleOrientation != null) {
                                                    onToggleOrientation()
                                                } else {
                                                    showOsd = false
                                                }
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    } else if (!playerState.isDvrPlayback) {
                        val thresholdPx = 56.dp.toPx()
                        var dragTotalY = 0f
                        var zappedInGesture = false
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragTotalY = 0f
                                zappedInGesture = false
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragTotalY += dragAmount
                                if (!zappedInGesture && kotlin.math.abs(dragTotalY) >= thresholdPx) {
                                    zappedInGesture = true
                                    if (dragTotalY < 0f) {
                                        onZapChannel(+1)
                                    } else {
                                        onZapChannel(-1)
                                    }
                                    showOsd = false
                                    showZapBanner = true
                                    zapTick++
                                }
                            }
                        )
                    }
                }
            }
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = ev.nativeKeyEvent.keyCode

                if (showOsd) {
                    osdInteractionTick++
                }

                // Back dismisses active overlay or pending number entry first
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                    return@onPreviewKeyEvent when {
                        digitBuffer.isNotEmpty() -> {
                            digitBuffer = ""
                            true
                        }
                        showRecordDialog -> {
                            showRecordDialog = false
                            true
                        }
                        showTracksDialog -> {
                            showTracksDialog = false
                            true
                        }
                        showDrawer -> {
                            showDrawer = false
                            true
                        }
                        showOsd -> {
                            showOsd = false
                            true
                        }
                        else -> {
                            onExitFullscreen()
                            true
                        }
                    }
                }

                // Direct 0-9 remote channel-number entry (Live TV mode)
                if (!playerState.isDvrPlayback && !showTracksDialog && !showRecordDialog) {
                    val typedDigit = digitFromKeyCode(code)
                    if (typedDigit != null) {
                        noMatchNumber = null
                        showOsd = false
                        showDrawer = false
                        digitBuffer = (if (digitBuffer.length >= 4) "" else digitBuffer) + typedDigit
                        digitTick++
                        return@onPreviewKeyEvent true
                    }
                    if (code == KeyEvent.KEYCODE_DEL && digitBuffer.isNotEmpty()) {
                        digitBuffer = digitBuffer.dropLast(1)
                        digitTick++
                        return@onPreviewKeyEvent true
                    }
                    if (digitBuffer.isNotEmpty() && (
                            code == KeyEvent.KEYCODE_DPAD_CENTER ||
                                code == KeyEvent.KEYCODE_ENTER ||
                                code == KeyEvent.KEYCODE_NUMPAD_ENTER
                            )
                    ) {
                        commitDigitEntry()
                        return@onPreviewKeyEvent true
                    }
                }

                // Menu button always opens Tracks & Playback panel
                if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BOOKMARK) {
                    showDrawer = false
                    showTracksDialog = !showTracksDialog
                    return@onPreviewKeyEvent true
                }

                if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    playerController.togglePlayPause()
                    showOsd = true
                    osdInteractionTick++
                    return@onPreviewKeyEvent true
                }
                if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                    playerController.pausePlayback()
                    showOsd = true
                    osdInteractionTick++
                    return@onPreviewKeyEvent true
                }
                if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
                    playerController.resumePlayback()
                    showOsd = true
                    osdInteractionTick++
                    return@onPreviewKeyEvent true
                }

                if (playerState.isDvrPlayback || playerState.isTimeshiftActive) {
                    if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                        playerController.seekBy(-15_000L)
                        showOsd = true
                        osdInteractionTick++
                        return@onPreviewKeyEvent true
                    }
                    if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                        val ffMs = if (playerState.isDvrPlayback) 30_000L else 15_000L
                        playerController.seekBy(ffMs)
                        showOsd = true
                        osdInteractionTick++
                        return@onPreviewKeyEvent true
                    }
                }
                if (!playerState.isDvrPlayback) {
                    if (code == KeyEvent.KEYCODE_CHANNEL_UP) {
                        onZapChannel(+1)
                        showOsd = false
                        showZapBanner = true
                        zapTick++
                        return@onPreviewKeyEvent true
                    }
                    if (code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                        onZapChannel(-1)
                        showOsd = false
                        showZapBanner = true
                        zapTick++
                        return@onPreviewKeyEvent true
                    }
                }

                // When overlays and error card are hidden, map TiviMate / YouTube TV remote shortcuts
                if (!errorCardVisible && !showOsd && !showDrawer && !showTracksDialog && !showRecordDialog) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_INFO -> {
                            showZapBanner = false
                            showOsd = true
                            osdInteractionTick++
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_PAGE_UP -> {
                            if (playerState.isDvrPlayback) {
                                showOsd = true
                                osdInteractionTick++
                            } else {
                                onZapChannel(+1)
                                showZapBanner = true
                                zapTick++
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_PAGE_DOWN -> {
                            if (playerState.isDvrPlayback) {
                                showOsd = true
                                osdInteractionTick++
                            } else {
                                onZapChannel(-1)
                                showZapBanner = true
                                zapTick++
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            when {
                                playerState.isDvrPlayback ||
                                    (playerState.isTimeshiftActive && (playerState.isPaused || !playerState.isAtLiveEdge)) -> {
                                    playerController.seekBy(-15_000L)
                                    showOsd = true
                                    osdInteractionTick++
                                }
                                else -> {
                                    showZapBanner = false
                                    showDrawer = true
                                }
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            when {
                                playerState.isDvrPlayback -> {
                                    playerController.seekBy(30_000L)
                                    showOsd = true
                                    osdInteractionTick++
                                }
                                playerState.isTimeshiftActive && (playerState.isPaused || !playerState.isAtLiveEdge) -> {
                                    playerController.seekBy(15_000L)
                                    showOsd = true
                                    osdInteractionTick++
                                }
                                else -> {
                                    val recalled = onRecallLastChannel()
                                    if (recalled != null) {
                                        showZapBanner = true
                                        zapTick++
                                    } else {
                                        showOsd = true
                                        osdInteractionTick++
                                    }
                                }
                            }
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    ) {
        // Video surface is rendered by the persistent root SharedPlayerSurface in MainActivity
        // so transitions between Fullscreen and Home/Guide/Library never detach or flicker.

        // Direct Channel Number Entry Overlay (0-9 remote keys)
        if (digitBuffer.isNotEmpty() || noMatchNumber != null) {
            Surface(
                color = WaveColors.BgElevated.copy(alpha = 0.94f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 28.dp, end = 36.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    if (digitBuffer.isNotEmpty()) {
                        Text(
                            text = "CH $digitBuffer",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (matchedDigitChannel != null) {
                            ChannelLogoBox(
                                channelName = matchedDigitChannel.name,
                                logoUrl = matchedDigitChannel.logoUrl,
                                size = 34.dp
                            )
                            Text(
                                text = matchedDigitChannel.name,
                                color = WaveColors.SuccessGreen,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 220.dp)
                            )
                        } else {
                            Text(
                                text = "Press OK to tune",
                                color = WaveColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                    } else if (noMatchNumber != null) {
                        Text(
                            text = "No channel #$noMatchNumber",
                            color = Color(0xFFFF8C94),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Buffering Pill
        if (playerState.isBuffering && playerState.errorMessage == null) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (compactPortrait) 10.dp else 28.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(
                        horizontal = if (compactPortrait) 12.dp else 18.dp,
                        vertical = if (compactPortrait) 6.dp else 9.dp
                    )
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(if (compactPortrait) 13.dp else 16.dp),
                        strokeWidth = 2.dp,
                        color = WaveColors.AccentRed
                    )
                    Text(
                        text = "Buffering stream...",
                        color = Color.White,
                        fontSize = if (compactPortrait) 11.sp else 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Stream Error / Reconnecting Overlay (D-pad reachable Retry, Cancel & Back to Guide)
        if (playerState.errorMessage != null) {
            Surface(
                color = WaveColors.BgElevated.copy(alpha = 0.94f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(if (compactPortrait) 0.94f else 0.9f)
                    .widthIn(max = 480.dp)
            ) {
                Column(
                    modifier = Modifier.padding(if (compactPortrait) 14.dp else 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compactPortrait) 10.dp else 14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!playerState.isTerminalError) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(if (compactPortrait) 15.dp else 18.dp),
                                strokeWidth = 2.dp,
                                color = WaveColors.AccentRed
                            )
                        }
                        Text(
                            text = playerState.errorMessage,
                            color = Color.White,
                            fontSize = if (compactPortrait) 13.sp else 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (playerState.isTerminalError) {
                            TvFocusableSurface(
                                onClick = { playerController.retry() },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = Color(0xFFE6E6E6),
                                focusedColor = Color.White,
                                modifier = Modifier.focusRequester(errorPrimaryFocus)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = WaveColors.BgPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Retry",
                                        color = WaveColors.BgPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            TvFocusableSurface(
                                onClick = onExitFullscreen,
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = "Back to Guide",
                                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                )
                            }
                        } else {
                            TvFocusableSurface(
                                onClick = {
                                    playerController.stopPlayback(clearChannel = true)
                                    onExitFullscreen()
                                },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = Color(0xFFE6E6E6),
                                focusedColor = Color.White,
                                modifier = Modifier.focusRequester(errorPrimaryFocus)
                            ) {
                                Text(
                                    text = "Back to Guide",
                                    color = WaveColors.BgPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                )
                            }

                            TvFocusableSurface(
                                onClick = { playerController.cancelReconnect() },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = "Cancel",
                                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Sleek Channel Zap Banner (on ▲/▼ or Last Channel)
        AnimatedVisibility(
            visible = showZapBanner && !showOsd && !showDrawer && currentChannel != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    horizontal = if (compactPortrait) 10.dp else 48.dp,
                    vertical = if (compactPortrait) 8.dp else 34.dp
                )
        ) {
            if (currentChannel != null) {
                Surface(
                    color = WaveColors.BgElevated.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(if (compactPortrait) 12.dp else 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = if (compactPortrait) 12.dp else 22.dp,
                                vertical = if (compactPortrait) 10.dp else 16.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compactPortrait) 10.dp else 16.dp)
                    ) {
                        ChannelLogoBox(
                            channelName = currentChannel.name,
                            logoUrl = currentChannel.logoUrl,
                            size = if (compactPortrait) 34.dp else 54.dp
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LiveBadgePill()
                                Text(
                                    text = "${currentChannel.channelNumber} • ${currentChannel.name}",
                                    color = Color.White,
                                    fontSize = if (compactPortrait) 14.sp else 18.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!compactPortrait && playerState.videoSizeLabel.isNotBlank()) {
                                    TechBadgePill(playerState.videoSizeLabel)
                                }
                                if (!compactPortrait && playerState.audioCodecLabel.isNotBlank()) {
                                    TechBadgePill(playerState.audioCodecLabel)
                                }
                            }
                            Text(
                                text = currentShow?.title ?: currentChannel.groupTitle,
                                color = WaveColors.TextPrimary,
                                fontSize = if (compactPortrait) 12.sp else 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (currentShow != null && !compactPortrait) {
                                val prog = EpgTimeUtils.progressFraction(currentShow.startTimeMs, currentShow.endTimeMs, nowMs)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.5f)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White.copy(alpha = 0.16f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(prog)
                                            .fillMaxHeight()
                                            .background(WaveColors.AccentRed)
                                    )
                                }
                            }
                        }
                        if (nextShow != null && !compactPortrait) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "UP NEXT • ${EpgTimeUtils.formatTime(nextShow.startTimeMs)}",
                                    color = WaveColors.TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = nextShow.title,
                                    color = WaveColors.TextSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // YouTube TV Fullscreen OSD (Live TV mode)
        AnimatedVisibility(
            visible = showOsd && !showDrawer && !playerState.isDvrPlayback && currentChannel != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            if (currentChannel != null) {
                val isRecordingThisChannel = activeRecording?.matchesChannel(currentChannel) == true
                val osdHPad = when {
                    compactPortrait -> 12.dp
                    isHandset -> 24.dp
                    else -> 40.dp
                }
                val osdVPad = when {
                    compactPortrait -> 8.dp
                    isHandset -> 14.dp
                    else -> 24.dp
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    // Top scrim + Channel / Tech / Clock bar
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)
                                )
                            )
                            .padding(horizontal = osdHPad, vertical = osdVPad)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (compactPortrait) 8.dp else 14.dp)
                        ) {
                            ChannelLogoBox(
                                channelName = currentChannel.name,
                                logoUrl = currentChannel.logoUrl,
                                size = if (compactPortrait) 30.dp else 46.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    when {
                                        playerState.isPaused -> {
                                            val behindSuffix = if (playerState.timeshiftBehindLiveMs >= 3_000L) {
                                                " • -${formatPlaybackClock(playerState.timeshiftBehindLiveMs)}"
                                            } else {
                                                ""
                                            }
                                            TimeshiftStatusBadge(
                                                text = "PAUSED$behindSuffix",
                                                containerColor = Color(0xFFD97706)
                                            )
                                        }
                                        playerState.isTimeshiftActive && !playerState.isAtLiveEdge -> {
                                            val behindText = if (playerState.timeshiftBehindLiveMs >= 1_000L) {
                                                "-${formatPlaybackClock(playerState.timeshiftBehindLiveMs)}"
                                            } else {
                                                "TIMESHIFT"
                                            }
                                            TimeshiftStatusBadge(
                                                text = behindText,
                                                containerColor = Color(0xFF1E64B4)
                                            )
                                        }
                                        else -> LiveBadgePill()
                                    }
                                    if (activeRecording != null) {
                                        LiveBadgePill(text = if (isRecordingThisChannel) "● REC" else "● REC ACTIVE")
                                    }
                                    Text(
                                        text = "${currentChannel.channelNumber} • ${currentChannel.name}",
                                        color = Color.White,
                                        fontSize = if (compactPortrait) 13.sp else 19.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!compactPortrait) {
                                    Text(
                                        text = currentChannel.groupTitle,
                                        color = WaveColors.TextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TechBadgePill(playerState.videoSizeLabel)
                                if (!compactPortrait) {
                                    TechBadgePill(playerState.fpsLabel)
                                    TechBadgePill(playerState.audioCodecLabel)
                                    playerState.sleepTimerRemainingSec?.let { sec ->
                                        TechBadgePill("Sleep ${sec / 60}m")
                                    }
                                    Text(
                                        text = EpgTimeUtils.formatTime(nowMs),
                                        color = WaveColors.TextPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Bottom scrim + Show Title + Action Pills + YouTube TV Quick Switch Strip
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.82f),
                                        Color.Black.copy(alpha = 0.96f)
                                    )
                                )
                            )
                            .padding(horizontal = osdHPad, vertical = osdVPad),
                        verticalArrangement = Arrangement.spacedBy(if (compactPortrait) 6.dp else 12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(if (compactPortrait) 2.dp else 4.dp)) {
                            Text(
                                text = currentShow?.title ?: currentChannel.name,
                                color = Color.White,
                                fontSize = if (compactPortrait) 14.sp else 23.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (currentShow != null) {
                                if (!compactPortrait) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${EpgTimeUtils.formatTimeRange(currentShow.startTimeMs, currentShow.endTimeMs)} • ${EpgTimeUtils.formatRemaining(currentShow.endTimeMs, nowMs)}",
                                            color = WaveColors.TextSecondary,
                                            fontSize = 13.sp
                                        )
                                        if (nextShow != null) {
                                            Text(
                                                text = "Up Next: ${nextShow.title} (${EpgTimeUtils.formatTime(nextShow.startTimeMs)})",
                                                color = WaveColors.TextSecondary,
                                                fontSize = 13.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                val progress = EpgTimeUtils.progressFraction(
                                    currentShow.startTimeMs,
                                    currentShow.endTimeMs,
                                    nowMs
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (compactPortrait) 3.dp else 4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White.copy(alpha = 0.2f))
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

                        // Live Timeshift Buffer & Seek Bar
                        val tsActive = playerState.isTimeshiftActive
                        val totalBufMs = playerState.timeshiftBufferedMs
                        if (tsActive && totalBufMs >= 3_000L) {
                            val tsPosMs = playerState.timeshiftPositionMs.coerceIn(0L, totalBufMs)
                            val tsFrac = (tsPosMs.toDouble() / totalBufMs.toDouble()).toFloat().coerceIn(0f, 1f)
                            val leftStatusText = when {
                                playerState.isPaused -> {
                                    val behindPart = if (playerState.timeshiftBehindLiveMs >= 1_000L) {
                                        " • -${formatPlaybackClock(playerState.timeshiftBehindLiveMs)}"
                                    } else {
                                        ""
                                    }
                                    "PAUSED$behindPart  •  ${formatPlaybackClock(totalBufMs)} buffered"
                                }
                                !playerState.isAtLiveEdge ->
                                    "-${formatPlaybackClock(playerState.timeshiftBehindLiveMs)} behind live  •  ${formatPlaybackClock(totalBufMs)} buffered"
                                else ->
                                    "Live Timeshift  •  ${formatPlaybackClock(totalBufMs)} buffered"
                            }
                            val leftStatusColor = if (playerState.isPaused || !playerState.isAtLiveEdge) {
                                Color(0xFFFBBF24)
                            } else {
                                WaveColors.TextSecondary
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = leftStatusText,
                                        color = leftStatusColor,
                                        fontSize = if (compactPortrait) 11.sp else 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "LIVE",
                                        color = if (playerState.isAtLiveEdge && !playerState.isPaused) {
                                            WaveColors.AccentRed
                                        } else {
                                            WaveColors.TextMuted
                                        },
                                        fontSize = if (compactPortrait) 10.sp else 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                var tsBarWidthPx by remember { mutableIntStateOf(0) }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (compactPortrait) 12.dp else 14.dp)
                                        .onSizeChanged { tsBarWidthPx = it.width }
                                        .pointerInput(totalBufMs) {
                                            detectTapGestures { tapOffset ->
                                                if (tsBarWidthPx > 0 && totalBufMs > 0L) {
                                                    val frac = (tapOffset.x / tsBarWidthPx.toFloat()).coerceIn(0f, 1f)
                                                    playerController.seekTo((frac * totalBufMs).toLong())
                                                    osdInteractionTick++
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(if (compactPortrait) 4.dp else 5.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color.White.copy(alpha = 0.22f))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(tsFrac.coerceIn(0.01f, 1f))
                                                .fillMaxHeight()
                                                .background(
                                                    if (playerState.isPaused || !playerState.isAtLiveEdge) {
                                                        Color(0xFFF59E0B)
                                                    } else {
                                                        WaveColors.AccentRed
                                                    }
                                                )
                                        )
                                    }
                                }
                            }
                        }

                        // Action Controls Row
                        val pauseGetsDefaultFocus = tsActive || compactPortrait
                        val channelsGetsDefaultFocus = !pauseGetsDefaultFocus && !compactPortrait
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(if (compactPortrait) 6.dp else 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (channelsGetsDefaultFocus) {
                                item(key = "pill_channels_first") {
                                    OsdActionPill(
                                        icon = Icons.Rounded.List,
                                        label = "Channels",
                                        modifier = Modifier.focusRequester(osdDefaultFocus),
                                        onClick = {
                                            showOsd = false
                                            showDrawer = true
                                        }
                                    )
                                }
                            }
                            if (tsActive) {
                                item(key = "pill_ts_rw60") {
                                    OsdActionPill(
                                        icon = Icons.Rounded.FastRewind,
                                        label = "-1m",
                                        onClick = {
                                            playerController.seekBy(-60_000L)
                                            osdInteractionTick++
                                        }
                                    )
                                }
                                item(key = "pill_ts_rw15") {
                                    OsdActionPill(
                                        icon = Icons.Rounded.FastRewind,
                                        label = "-15s",
                                        onClick = {
                                            playerController.seekBy(-15_000L)
                                            osdInteractionTick++
                                        }
                                    )
                                }
                            }
                            item(key = "pill_play_pause") {
                                val showPlayAction = playerState.isPaused ||
                                    (!playerState.isPlaying && !playerState.isBuffering)
                                OsdActionPill(
                                    icon = if (showPlayAction) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                    label = if (showPlayAction) "Play" else "Pause",
                                    modifier = if (pauseGetsDefaultFocus) Modifier.focusRequester(osdDefaultFocus) else Modifier,
                                    onClick = {
                                        playerController.togglePlayPause()
                                        osdInteractionTick++
                                    }
                                )
                            }
                            if (tsActive) {
                                item(key = "pill_ts_ff15") {
                                    OsdActionPill(
                                        icon = Icons.Rounded.FastForward,
                                        label = "+15s",
                                        onClick = {
                                            playerController.seekBy(15_000L)
                                            osdInteractionTick++
                                        }
                                    )
                                }
                                if (playerState.isPaused || !playerState.isAtLiveEdge) {
                                    item(key = "pill_ts_live") {
                                        OsdActionPill(
                                            icon = Icons.Rounded.SkipNext,
                                            label = "Go Live",
                                            iconTint = WaveColors.AccentRed,
                                            onClick = {
                                                playerController.jumpToLive()
                                                osdInteractionTick++
                                            }
                                        )
                                    }
                                }
                                if (!compactPortrait) {
                                    item(key = "pill_channels_ts") {
                                        OsdActionPill(
                                            icon = Icons.Rounded.List,
                                            label = "Channels",
                                            onClick = {
                                                showOsd = false
                                                showDrawer = true
                                            }
                                        )
                                    }
                                }
                            }
                            if (onToggleOrientation != null) {
                                item(key = "pill_orient") {
                                    OsdActionPill(
                                        icon = if (compactPortrait) Icons.Rounded.Fullscreen else Icons.Rounded.FullscreenExit,
                                        label = if (compactPortrait) "Fullscreen" else "Portrait",
                                        onClick = {
                                            onToggleOrientation()
                                            osdInteractionTick++
                                        }
                                    )
                                }
                            }
                            if (onEnterPip != null) {
                                item(key = "pill_pip") {
                                    OsdActionPill(
                                        icon = Icons.Rounded.PictureInPictureAlt,
                                        label = "PiP",
                                        onClick = onEnterPip
                                    )
                                }
                            }
                            item(key = "pill_record") {
                                OsdActionPill(
                                    icon = if (isRecordingThisChannel) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                    label = if (isRecordingThisChannel) "Stop Rec" else "Record",
                                    iconTint = WaveColors.AccentRed,
                                    onClick = {
                                        if (isRecordingThisChannel) {
                                            onStopRecording()
                                        } else {
                                            showRecordDialog = true
                                        }
                                        osdInteractionTick++
                                    }
                                )
                            }
                            item(key = "pill_last_ch") {
                                OsdActionPill(
                                    icon = Icons.Rounded.History,
                                    label = "Last Ch",
                                    onClick = {
                                        onRecallLastChannel()
                                        osdInteractionTick++
                                    }
                                )
                            }
                            item(key = "pill_fav") {
                                OsdActionPill(
                                    icon = if (currentChannel.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    label = if (currentChannel.isFavorite) "Favorited" else "Favorite",
                                    iconTint = if (currentChannel.isFavorite) WaveColors.AccentRed else null,
                                    onClick = {
                                        onToggleFavorite(currentChannel)
                                        osdInteractionTick++
                                    }
                                )
                            }
                            item(key = "pill_tracks") {
                                OsdActionPill(
                                    icon = Icons.Rounded.ClosedCaption,
                                    label = "Audio & CC",
                                    onClick = {
                                        showTracksDialog = true
                                        osdInteractionTick++
                                    }
                                )
                            }
                            item(key = "pill_resize") {
                                OsdActionPill(
                                    icon = Icons.Rounded.AspectRatio,
                                    label = playerState.resizeMode.label,
                                    onClick = {
                                        playerController.cycleResizeMode()
                                        osdInteractionTick++
                                    }
                                )
                            }
                            item(key = "pill_sleep") {
                                OsdActionPill(
                                    icon = Icons.Rounded.Bedtime,
                                    label = playerState.sleepTimerRemainingSec?.let { "Sleep ${it / 60}m" } ?: "Sleep",
                                    onClick = {
                                        showTracksDialog = true
                                        osdInteractionTick++
                                    }
                                )
                            }
                            item(key = "pill_guide") {
                                OsdActionPill(
                                    icon = Icons.Rounded.GridView,
                                    label = "Guide",
                                    onClick = onExitFullscreen
                                )
                            }
                        }

                        if (settings.showRemoteHints && !compactPortrait) {
                            val hintText = when {
                                isHandset ->
                                    "Swipe ▲/▼: Change Channel  •  Tap: Show/Hide Controls"
                                tsActive && (playerState.isPaused || !playerState.isAtLiveEdge) ->
                                    "◀ -15s  •  ▶ +15s  •  OK: Play / Controls  •  Back: Hide Bar"
                                tsActive ->
                                    "▲/▼ or 0–9: Channel  •  OK: Pause & Rewind  •  ◀ Channels  •  ▶ Last Ch  •  Menu: Tracks"
                                else ->
                                    "▲/▼ or 0–9: Change Channel  •  ◀ Channels  •  ▶ Last Ch  •  Hold OK or press Menu: Tracks & Sleep"
                            }
                            Text(
                                text = hintText,
                                color = WaveColors.TextMuted,
                                fontSize = 11.sp
                            )
                        }

                        // YouTube TV Quick Switch Strip
                        if (quickSwitchChannels.isNotEmpty() && !compactPortrait && (!isHandset || layout.screenHeightDp >= 440)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Quick Switch",
                                    color = WaveColors.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(quickSwitchChannels, key = { "qs_${it.id}" }) { ch ->
                                        val qsNow = nowNextByTvgId[ch.tvgId]?.now
                                        TvFocusableSurface(
                                            onClick = {
                                                if (ch.id != currentChannel.id) {
                                                    onWatchChannel(ch)
                                                }
                                                showOsd = false
                                                osdInteractionTick++
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            normalColor = Color(0xFF1F1F24).copy(alpha = 0.9f),
                                            focusedColor = Color(0xFF33333C),
                                            focusScale = 1.04f,
                                            modifier = Modifier.width(196.dp)
                                        ) { isFocused ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                ChannelLogoBox(
                                                    channelName = ch.name,
                                                    logoUrl = ch.logoUrl,
                                                    size = 36.dp
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = ch.name,
                                                        color = if (isFocused) Color.White else WaveColors.TextPrimary,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = qsNow?.title ?: "CH ${ch.channelNumber}",
                                                        color = WaveColors.TextSecondary,
                                                        fontSize = 11.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // YouTube TV Fullscreen DVR Playback OSD (Google Drive recordings)
        AnimatedVisibility(
            visible = showOsd && !showDrawer && playerState.isDvrPlayback,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            val dvrHPad = when {
                compactPortrait -> 12.dp
                isHandset -> 24.dp
                else -> 40.dp
            }
            val dvrVPad = when {
                compactPortrait -> 8.dp
                isHandset -> 16.dp
                else -> 26.dp
            }
            Box(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)
                            )
                        )
                        .padding(horizontal = dvrHPad, vertical = dvrVPad)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                color = Color(0xFF284162),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "DVR",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playerState.dvrTitle,
                                    color = Color.White,
                                    fontSize = if (compactPortrait) 14.sp else 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (playerState.dvrSubtitle.isNotBlank() && !compactPortrait) {
                                    Text(
                                        text = playerState.dvrSubtitle,
                                        color = WaveColors.TextSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (!compactPortrait) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TechBadgePill(playerState.videoSizeLabel)
                                TechBadgePill(playerState.audioCodecLabel)
                                Text(
                                    text = EpgTimeUtils.formatTime(nowMs),
                                    color = WaveColors.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Bottom DVR Seek & Controls Bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.82f),
                                    Color.Black.copy(alpha = 0.96f)
                                )
                            )
                        )
                        .padding(horizontal = dvrHPad, vertical = dvrVPad),
                    verticalArrangement = Arrangement.spacedBy(if (compactPortrait) 6.dp else 14.dp)
                ) {
                    val dur = playerState.durationMs.coerceAtLeast(0L)
                    val pos = playerState.positionMs.coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
                    val frac = if (dur > 0L) (pos.toDouble() / dur.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatPlaybackClock(pos),
                            color = WaveColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (dur > 0L) formatPlaybackClock(dur) else "--:--",
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .fillMaxHeight()
                                .background(WaveColors.AccentRed)
                        )
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item {
                            OsdActionPill(
                                icon = Icons.Rounded.FastRewind,
                                label = "-30s",
                                onClick = {
                                    playerController.seekBy(-30_000L)
                                    osdInteractionTick++
                                }
                            )
                        }
                        item {
                            OsdActionPill(
                                icon = Icons.Rounded.FastRewind,
                                label = "-15s",
                                onClick = {
                                    playerController.seekBy(-15_000L)
                                    osdInteractionTick++
                                }
                            )
                        }
                        item {
                            OsdActionPill(
                                icon = if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                label = if (playerState.isPlaying) "Pause" else "Play",
                                modifier = Modifier.focusRequester(osdDefaultFocus),
                                onClick = {
                                    playerController.togglePlayPause()
                                    osdInteractionTick++
                                }
                            )
                        }
                        item {
                            OsdActionPill(
                                icon = Icons.Rounded.FastForward,
                                label = "+30s",
                                onClick = {
                                    playerController.seekBy(30_000L)
                                    osdInteractionTick++
                                }
                            )
                        }
                        if (onToggleOrientation != null) {
                            item {
                                OsdActionPill(
                                    icon = if (compactPortrait) Icons.Rounded.Fullscreen else Icons.Rounded.FullscreenExit,
                                    label = if (compactPortrait) "Fullscreen" else "Portrait",
                                    onClick = {
                                        onToggleOrientation()
                                        osdInteractionTick++
                                    }
                                )
                            }
                        }
                        if (onEnterPip != null) {
                            item {
                                OsdActionPill(
                                    icon = Icons.Rounded.PictureInPictureAlt,
                                    label = "PiP",
                                    onClick = onEnterPip
                                )
                            }
                        }
                        item {
                            OsdActionPill(
                                icon = Icons.Rounded.ClosedCaption,
                                label = "Audio & CC",
                                onClick = {
                                    showTracksDialog = true
                                    osdInteractionTick++
                                }
                            )
                        }
                        item {
                            OsdActionPill(
                                icon = Icons.Rounded.AspectRatio,
                                label = playerState.resizeMode.label,
                                onClick = {
                                    playerController.cycleResizeMode()
                                    osdInteractionTick++
                                }
                            )
                        }
                        item {
                            OsdActionPill(
                                icon = Icons.Rounded.ArrowBack,
                                label = "Back to Library",
                                onClick = onExitFullscreen
                            )
                        }
                    }

                    if (settings.showRemoteHints && !compactPortrait && !isHandset) {
                        Text(
                            text = "◀ Rewind 15s  •  ▶ Fast Forward 30s  •  OK: Show/Hide Controls  •  Back: Library",
                            color = WaveColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // TiviMate Quick Channel Drawer (Left Translucent Overlay)
        AnimatedVisibility(
            visible = showDrawer,
            enter = slideInHorizontally { -it },
            exit = slideOutHorizontally { -it },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .fillMaxWidth(0.42f)
                .widthIn(min = 300.dp, max = 420.dp)
        ) {
            val drawerTabs = remember(visibleGroups, favoriteChannels.isNotEmpty(), recentChannels.isNotEmpty()) {
                buildList {
                    add("All")
                    if (favoriteChannels.isNotEmpty()) add("Favorites")
                    if (recentChannels.isNotEmpty()) add("Recent")
                    visibleGroups.forEach { add(it.groupTitle) }
                }
            }
            val normalizedDrawerGroup = if (selectedGroup == "Recents") "Recent" else selectedGroup
            val effectiveDrawerGroup = if (normalizedDrawerGroup in drawerTabs) normalizedDrawerGroup else "All"
            val drawerChannels = remember(visibleChannels, favoriteChannels, recentChannels, effectiveDrawerGroup) {
                when (effectiveDrawerGroup) {
                    "All" -> visibleChannels
                    "Favorites" -> favoriteChannels
                    "Recent", "Recents" -> recentChannels
                    else -> visibleChannels.filter { it.groupTitle == effectiveDrawerGroup }
                }
            }
            val targetFocusIndex = remember(drawerChannels, currentChannel?.id) {
                drawerChannels.indexOfFirst { it.id == currentChannel?.id }.takeIf { it >= 0 } ?: 0
            }

            LaunchedEffect(showDrawer) {
                if (showDrawer && drawerChannels.isNotEmpty()) {
                    drawerListState.scrollToItem((targetFocusIndex - 2).coerceAtLeast(0))
                    delay(40L)
                    runCatching { drawerDefaultFocus.requestFocus() }
                }
            }

            var lastScrolledDrawerGroup by remember { mutableStateOf(effectiveDrawerGroup) }
            LaunchedEffect(effectiveDrawerGroup) {
                if (showDrawer && effectiveDrawerGroup != lastScrolledDrawerGroup) {
                    lastScrolledDrawerGroup = effectiveDrawerGroup
                    val scrollIdx = if (drawerChannels.any { it.id == currentChannel?.id }) {
                        (targetFocusIndex - 2).coerceAtLeast(0)
                    } else {
                        0
                    }
                    drawerListState.scrollToItem(scrollIdx)
                } else {
                    lastScrolledDrawerGroup = effectiveDrawerGroup
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF101013).copy(alpha = 0.94f))
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Quick Channels",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                val drawerGroupListState = rememberLazyListState()
                LaunchedEffect(showDrawer, effectiveDrawerGroup, drawerTabs) {
                    if (showDrawer) {
                        val gIdx = drawerTabs.indexOf(effectiveDrawerGroup)
                        if (gIdx >= 0) {
                            drawerGroupListState.scrollToItem((gIdx - 1).coerceAtLeast(0))
                        }
                    }
                }

                LazyRow(state = drawerGroupListState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(drawerTabs, key = { "drg_$it" }) { grp ->
                        val selected = effectiveDrawerGroup == grp
                        val chipLabel = if (grp == "Recent") "Recents" else grp
                        TvFocusableSurface(
                            onClick = { onSelectGroup(grp) },
                            shape = RoundedCornerShape(999.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color(0xFF3A3A3A),
                            selected = selected,
                            selectedColor = Color.White,
                            focusScale = 1.04f,
                            borderWidth = 2.dp
                        ) { isFocused ->
                            Text(
                                text = chipLabel,
                                color = when {
                                    selected -> WaveColors.BgPrimary
                                    isFocused -> Color.White
                                    else -> WaveColors.TextSecondary
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    state = drawerListState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    itemsIndexed(drawerChannels, key = { _, ch -> "drc_${ch.id}" }) { index, ch ->
                        val isPlayingThis = ch.id == currentChannel?.id
                        val isFocusTarget = index == targetFocusIndex
                        val chShow = nowNextByTvgId[ch.tvgId]?.now
                        TvFocusableSurface(
                            onClick = {
                                if (!isPlayingThis) {
                                    onWatchChannel(ch)
                                }
                                showDrawer = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            normalColor = if (isPlayingThis) Color(0xFF282026) else WaveColors.BgElevated,
                            focusedColor = WaveColors.BgFocus,
                            focusScale = 1.02f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isFocusTarget) Modifier.focusRequester(drawerDefaultFocus) else Modifier)
                        ) { isFocused ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = ch.channelNumber.toString(),
                                    color = if (isPlayingThis) WaveColors.AccentRed else WaveColors.TextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier.widthIn(min = 42.dp)
                                )
                                ChannelLogoBox(
                                    channelName = ch.name,
                                    logoUrl = ch.logoUrl,
                                    size = 36.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = ch.name,
                                        color = if (isFocused) Color.White else WaveColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = chShow?.title ?: ch.groupTitle,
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
    }

    if (showTracksDialog) {
        TracksAndPlaybackDialog(
            playerState = playerState,
            playerController = playerController,
            onDismiss = { showTracksDialog = false }
        )
    }

    if (showRecordDialog && currentChannel != null) {
        RecordDurationDialog(
            channel = currentChannel,
            programTitle = currentShow?.title ?: currentChannel.name,
            currentShowEndMs = currentShow?.endTimeMs,
            nowMs = nowMs,
            isDriveConnected = driveState.isConnected,
            driveEmail = driveState.accountEmail,
            onSelectDurationMinutes = { mins -> onStartRecording(currentChannel, currentShow, mins) },
            onOpenQrSetup = {
                showRecordDialog = false
                onOpenQrSetup()
            },
            onDismiss = { showRecordDialog = false }
        )
    }
}

private fun digitFromKeyCode(keyCode: Int): Char? = when (keyCode) {
    KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> '0'
    KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> '1'
    KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> '2'
    KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> '3'
    KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> '4'
    KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> '5'
    KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> '6'
    KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> '7'
    KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> '8'
    KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> '9'
    else -> null
}

private fun formatPlaybackClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

@Composable
private fun TimeshiftStatusBadge(
    text: String,
    containerColor: Color
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun OsdActionPill(
    icon: ImageVector,
    label: String,
    iconTint: Color? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val compact = LocalWaveLayout.current.isCompactPortrait
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        normalColor = Color(0xFF242428).copy(alpha = 0.92f),
        focusedColor = Color.White,
        focusScale = 1.06f,
        modifier = modifier
    ) { isFocused ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 7.dp),
            modifier = Modifier.padding(
                horizontal = if (compact) 10.dp else 14.dp,
                vertical = if (compact) 6.dp else 9.dp
            )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint ?: if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                modifier = Modifier.size(if (compact) 14.dp else 17.dp)
            )
            Text(
                text = label,
                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                fontSize = if (compact) 11.sp else 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun TracksAndPlaybackDialog(
    playerState: PlayerUiState,
    playerController: PlayerController,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
        ) {
            DialogInitialFocus()
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Tracks & Playback Options",
                    color = WaveColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                // Aspect Ratio
                SectionChips(title = "Aspect Ratio") {
                    VideoResizeMode.entries.forEach { mode ->
                        DialogChip(
                            label = mode.label,
                            selected = playerState.resizeMode == mode,
                            onClick = { playerController.setResizeMode(mode) }
                        )
                    }
                }

                // Sleep Timer
                SectionChips(title = "Sleep Timer") {
                    val options = listOf(null to "Off", 15 to "15m", 30 to "30m", 60 to "60m", 90 to "90m")
                    options.forEach { (mins, label) ->
                        val active = if (mins == null) {
                            playerState.sleepTimerRemainingSec == null
                        } else {
                            val sec = playerState.sleepTimerRemainingSec
                            sec != null && sec in ((mins - 14) * 60)..(mins * 60)
                        }
                        DialogChip(
                            label = label,
                            selected = active,
                            onClick = { playerController.setSleepTimerMinutes(mins) }
                        )
                    }
                }

                // Audio Tracks
                if (playerState.audioTracks.isNotEmpty()) {
                    SectionChips(title = "Audio Track") {
                        playerState.audioTracks.forEach { tr ->
                            DialogChip(
                                label = tr.label,
                                selected = tr.isSelected,
                                onClick = { playerController.selectAudioTrack(tr) }
                            )
                        }
                    }
                }

                // Subtitles / CC
                SectionChips(title = "Subtitles / Captions") {
                    val anySubSelected = playerState.subtitleTracks.any { it.isSelected }
                    DialogChip(
                        label = "Off",
                        selected = !anySubSelected,
                        onClick = { playerController.selectSubtitleTrack(null) }
                    )
                    playerState.subtitleTracks.forEach { tr ->
                        DialogChip(
                            label = tr.label,
                            selected = tr.isSelected,
                            onClick = { playerController.selectSubtitleTrack(tr) }
                        )
                    }
                }

                // Video Quality Tracks
                if (playerState.videoTracks.isNotEmpty()) {
                    SectionChips(title = "Video Quality") {
                        DialogChip(
                            label = "Auto",
                            selected = false,
                            onClick = { playerController.selectVideoTrack(null) }
                        )
                        playerState.videoTracks.forEach { tr ->
                            DialogChip(
                                label = tr.label,
                                selected = tr.isSelected,
                                onClick = { playerController.selectVideoTrack(tr) }
                            )
                        }
                    }
                }

                TvFocusableSurface(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.BgCard,
                    focusedColor = Color.White,
                    modifier = Modifier.fillMaxWidth()
                ) { isFocused ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Close",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionChips(
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = WaveColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun DialogChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        normalColor = WaveColors.BgCard,
        focusedColor = Color(0xFF3E3E46),
        selected = selected,
        selectedColor = Color.White,
        focusScale = 1.04f,
        borderWidth = 2.dp
    ) { isFocused ->
        Text(
            text = label,
            color = when {
                selected -> WaveColors.BgPrimary
                isFocused -> Color.White
                else -> WaveColors.TextPrimary
            },
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
