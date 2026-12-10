package com.wavetv.iptv.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.local.HiddenGroupEntity
import com.wavetv.iptv.data.local.RecordingEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.drive.DriveRecordingItem
import com.wavetv.iptv.dvr.ActiveRecordingStatus
import com.wavetv.iptv.dvr.DvrRetentionPolicy
import com.wavetv.iptv.ui.components.ChannelCard
import com.wavetv.iptv.ui.components.ChannelContextDialog
import com.wavetv.iptv.ui.components.ConfirmDialog
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

enum class LibrarySection(val label: String, val icon: ImageVector) {
    RECORDINGS("Recordings", Icons.Rounded.VideoLibrary),
    SCHEDULED("Scheduled", Icons.Rounded.Schedule),
    FAVORITES("Favorites", Icons.Rounded.Favorite),
    RECENTS("Recently Watched", Icons.Rounded.History),
    GROUPS("Channel Groups", Icons.Rounded.Folder),
    HIDDEN("Hidden Channels", Icons.Rounded.VisibilityOff)
}

@Composable
fun LibraryScreen(
    favoriteChannels: List<ChannelEntity>,
    recentChannels: List<ChannelEntity>,
    allGroups: List<GroupCount>,
    hiddenGroups: List<HiddenGroupEntity>,
    hiddenChannels: List<ChannelEntity>,
    driveState: DriveAccountState,
    activeRecording: ActiveRecordingStatus?,
    driveRecordings: List<DriveRecordingItem>,
    isLoadingDriveRecordings: Boolean,
    scheduledRecordings: List<RecordingEntity>,
    dvrMaxRetentionHours: Int,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    openRecordingsTrigger: Int,
    onWatchChannel: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onSetChannelHidden: (Long, Boolean) -> Unit,
    onHideGroup: (String) -> Unit,
    onUnhideGroup: (String) -> Unit,
    onStopActiveRecording: () -> Unit,
    onRefreshDriveRecordings: () -> Unit,
    onPlayDriveRecording: (DriveRecordingItem) -> Unit,
    onDeleteDriveRecording: (String) -> Unit,
    onCancelScheduledRecording: (Long) -> Unit,
    onOpenQrSetup: () -> Unit,
    onOpenDriveSignIn: () -> Unit,
    hasBackgroundStream: Boolean = false
) {
    val isHomeDvr = driveState.accountEmail.startsWith("Home Server DVR")
    var selectedSection by remember {
        mutableStateOf(
            if (openRecordingsTrigger > 0 || driveState.isConnected) {
                LibrarySection.RECORDINGS
            } else {
                LibrarySection.FAVORITES
            }
        )
    }
    var contextChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var pendingDeleteRecording by remember { mutableStateOf<DriveRecordingItem?>(null) }
    var pendingHideGroup by remember { mutableStateOf<GroupCount?>(null) }

    pendingDeleteRecording?.let { rec ->
        ConfirmDialog(
            title = "Delete Recording?",
            message = "Permanently delete \"${rec.programTitle}\" from ${if (isHomeDvr) "Home DVR" else "Google Drive"}?",
            confirmLabel = "Delete",
            onConfirm = { onDeleteDriveRecording(rec.fileId) },
            onDismiss = { pendingDeleteRecording = null }
        )
    }

    pendingHideGroup?.let { gc ->
        ConfirmDialog(
            title = "Hide Group?",
            message = "All ${gc.count} channels in \"${gc.groupTitle}\" will be hidden from Home and the Live Guide. You can show them again anytime right here.",
            confirmLabel = "Hide Group",
            onConfirm = { onHideGroup(gc.groupTitle) },
            onDismiss = { pendingHideGroup = null }
        )
    }

    LaunchedEffect(openRecordingsTrigger) {
        if (openRecordingsTrigger > 0) {
            selectedSection = LibrarySection.RECORDINGS
        }
    }

    LaunchedEffect(selectedSection, driveState.isConnected) {
        if (selectedSection == LibrarySection.RECORDINGS && driveState.isConnected) {
            onRefreshDriveRecordings()
        }
    }

    val layout = LocalWaveLayout.current
    val compactPortrait = layout.isCompactPortrait
    val hiddenGroupNames = remember(hiddenGroups) {
        hiddenGroups.map { it.groupTitle }.toSet()
    }

    fun sectionCount(section: LibrarySection): Int = when (section) {
        LibrarySection.RECORDINGS -> driveRecordings.size + if (activeRecording != null) 1 else 0
        LibrarySection.SCHEDULED -> scheduledRecordings.size
        LibrarySection.FAVORITES -> favoriteChannels.size
        LibrarySection.RECENTS -> recentChannels.size
        LibrarySection.GROUPS -> allGroups.size
        LibrarySection.HIDDEN -> hiddenChannels.size
    }

    val renderRightPane: @Composable (Modifier) -> Unit = { paneModifier ->
        Column(modifier = paneModifier) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (compactPortrait) 10.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = selectedSection.label,
                    color = WaveColors.TextPrimary,
                    fontSize = if (compactPortrait) 18.sp else 20.sp,
                    fontWeight = FontWeight.Bold
                )
                if (selectedSection == LibrarySection.RECORDINGS && driveState.isConnected) {
                    val usedSec = remember(driveRecordings) { DvrRetentionPolicy.totalDurationSec(driveRecordings) }
                    val capLabel = if (dvrMaxRetentionHours > 0) "${dvrMaxRetentionHours}h cap" else "Unlimited"
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = WaveColors.BgCard,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "${DvrRetentionPolicy.formatDurationCompact(usedSec)} / $capLabel",
                                color = WaveColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        if (!compactPortrait) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDone,
                                    contentDescription = null,
                                    tint = WaveColors.SuccessGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = driveState.accountEmail.ifBlank { driveState.folderName },
                                    color = WaveColors.TextSecondary,
                                    fontSize = 13.sp
                                )
                            }
                        }
                        TvFocusableSurface(
                            onClick = onRefreshDriveRecordings,
                            shape = RoundedCornerShape(999.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color.White,
                            focusScale = 1.05f
                        ) { isFocused ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh",
                                    tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Refresh",
                                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            when (selectedSection) {
                LibrarySection.RECORDINGS -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (activeRecording != null) {
                            ActiveRecordingBanner(
                                active = activeRecording,
                                isHomeDvr = isHomeDvr,
                                onStop = onStopActiveRecording
                            )
                        }

                        if (!driveState.isConnected) {
                            Surface(
                                color = WaveColors.BgElevated,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(28.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "Connect Google Drive for Cloud DVR",
                                        color = WaveColors.TextPrimary,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "WaveTV records Live TV directly into Google Drive in 8 MB chunks — zero local TV storage used, and you can watch recordings anytime right here.",
                                        color = WaveColors.TextSecondary,
                                        fontSize = 14.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        if (driveState.hasTvDeviceClient) {
                                            TvFocusableSurface(
                                                onClick = onOpenDriveSignIn,
                                                shape = RoundedCornerShape(999.dp),
                                                normalColor = WaveColors.AccentRed,
                                                focusedColor = Color.White
                                            ) { isFocused ->
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CloudDone,
                                                        contentDescription = null,
                                                        tint = if (isFocused) WaveColors.BgPrimary else Color.White
                                                    )
                                                    Text(
                                                        text = "Sign in with Google Drive",
                                                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                            TvFocusableSurface(
                                                onClick = onOpenQrSetup,
                                                shape = RoundedCornerShape(999.dp),
                                                normalColor = WaveColors.BgElevated,
                                                focusedColor = Color.White
                                            ) { isFocused ->
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.QrCode2,
                                                        contentDescription = null,
                                                        tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary
                                                    )
                                                    Text(
                                                        text = "Phone QR / Manual Fallback",
                                                        color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        } else {
                                            TvFocusableSurface(
                                                onClick = onOpenQrSetup,
                                                shape = RoundedCornerShape(999.dp),
                                                normalColor = WaveColors.AccentRed,
                                                focusedColor = Color.White
                                            ) { isFocused ->
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.QrCode2,
                                                        contentDescription = null,
                                                        tint = if (isFocused) WaveColors.BgPrimary else Color.White
                                                    )
                                                    Text(
                                                        text = "Connect via Phone QR Code",
                                                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                            TvFocusableSurface(
                                                onClick = onOpenDriveSignIn,
                                                shape = RoundedCornerShape(999.dp),
                                                normalColor = WaveColors.BgElevated,
                                                focusedColor = Color.White
                                            ) { isFocused ->
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CloudDone,
                                                        contentDescription = null,
                                                        tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary
                                                    )
                                                    Text(
                                                        text = "TV Code Sign-In",
                                                        color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (isLoadingDriveRecordings && driveRecordings.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = WaveColors.AccentRed)
                            }
                        } else if (driveRecordings.isEmpty() && activeRecording == null) {
                            EmptyCenterText(
                                "No ${if (isHomeDvr) "Home DVR" else "Cloud DVR"} recordings yet. Press OK while watching any channel and select Record."
                            )
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 24.dp)
                            ) {
                                items(driveRecordings, key = { it.fileId }) { rec ->
                                    DriveRecordingRow(
                                        item = rec,
                                        onPlay = { onPlayDriveRecording(rec) },
                                        onDelete = { pendingDeleteRecording = rec }
                                    )
                                }
                            }
                        }
                    }
                }

                LibrarySection.SCHEDULED -> {
                    if (scheduledRecordings.isEmpty()) {
                        EmptyCenterText("No upcoming scheduled recordings. Select any future show in the Live Guide to schedule it.")
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(scheduledRecordings, key = { it.id }) { sched ->
                                Surface(
                                    color = WaveColors.BgElevated,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        ChannelLogoBox(
                                            channelName = sched.channelName,
                                            logoUrl = sched.channelLogoUrl,
                                            size = 44.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = sched.programTitle,
                                                color = WaveColors.TextPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${sched.channelName}  •  ${EpgTimeUtils.formatLastUpdated(sched.scheduledStartMs)} – ${EpgTimeUtils.formatTime(sched.scheduledEndMs)}",
                                                color = WaveColors.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                        TvFocusableSurface(
                                            onClick = { onCancelScheduledRecording(sched.id) },
                                            shape = RoundedCornerShape(999.dp),
                                            normalColor = Color(0xFF3E191E),
                                            focusedColor = Color.White,
                                            focusScale = 1.05f
                                        ) { isFocused ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Cancel,
                                                    contentDescription = null,
                                                    tint = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "Cancel",
                                                    color = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                LibrarySection.FAVORITES -> ChannelGridOrEmpty(
                    channels = favoriteChannels,
                    emptyText = "No favorite channels yet. Hold OK or press Menu on any channel to add it to Favorites.",
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    onWatchChannel = onWatchChannel,
                    onLongClickChannel = { contextChannel = it }
                )

                LibrarySection.RECENTS -> ChannelGridOrEmpty(
                    channels = recentChannels,
                    emptyText = "Channels you watch will appear here for quick return.",
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    onWatchChannel = onWatchChannel,
                    onLongClickChannel = { contextChannel = it }
                )

                LibrarySection.GROUPS -> {
                    if (allGroups.isEmpty()) {
                        EmptyCenterText("No channel groups found.")
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(allGroups, key = { it.groupTitle }) { gc ->
                                val isHidden = gc.groupTitle in hiddenGroupNames
                                TvFocusableSurface(
                                    onClick = {
                                        if (isHidden) onUnhideGroup(gc.groupTitle)
                                        else pendingHideGroup = gc
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    normalColor = WaveColors.BgElevated,
                                    focusedColor = WaveColors.BgFocus,
                                    modifier = Modifier.fillMaxWidth()
                                ) { isFocused ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = gc.groupTitle,
                                                color = if (isFocused) Color.White else WaveColors.TextPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "${gc.count} channels",
                                                color = WaveColors.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = null,
                                                tint = if (isHidden) WaveColors.TextMuted else WaveColors.SuccessGreen,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = if (isHidden) "Hidden (Press OK to Show)" else "Visible (Press OK to Hide)",
                                                color = if (isHidden) WaveColors.TextMuted else WaveColors.SuccessGreen,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                LibrarySection.HIDDEN -> {
                    if (hiddenChannels.isEmpty()) {
                        EmptyCenterText("No hidden channels.")
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(hiddenChannels, key = { it.id }) { ch ->
                                TvFocusableSurface(
                                    onClick = { onSetChannelHidden(ch.id, false) },
                                    shape = RoundedCornerShape(12.dp),
                                    normalColor = WaveColors.BgElevated,
                                    focusedColor = WaveColors.BgFocus,
                                    modifier = Modifier.fillMaxWidth()
                                ) { isFocused ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        ChannelLogoBox(
                                            channelName = ch.name,
                                            logoUrl = ch.logoUrl,
                                            size = 40.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${ch.channelNumber} • ${ch.name}",
                                                color = if (isFocused) Color.White else WaveColors.TextPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = ch.groupTitle,
                                                color = WaveColors.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                        Text(
                                            text = "Restore Channel",
                                            color = WaveColors.AccentRed,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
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

    if (compactPortrait) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(if (hasBackgroundStream) Color.Transparent else WaveColors.BgPrimary)
                .padding(horizontal = layout.horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(LibrarySection.entries, key = { "lib_tab_${it.name}" }) { section ->
                    val isSelected = selectedSection == section
                    val cnt = sectionCount(section)
                    TvFocusableSurface(
                        onClick = { selectedSection = section },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = WaveColors.BgFocus,
                        selected = isSelected,
                        selectedColor = Color.White,
                        focusScale = 1.03f
                    ) { isFocused ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = section.icon,
                                contentDescription = null,
                                tint = when {
                                    isSelected -> WaveColors.BgPrimary
                                    isFocused -> Color.White
                                    else -> WaveColors.TextSecondary
                                },
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${section.label} ($cnt)",
                                color = when {
                                    isSelected -> WaveColors.BgPrimary
                                    isFocused -> Color.White
                                    else -> WaveColors.TextPrimary
                                },
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            renderRightPane(Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(if (hasBackgroundStream) Color.Transparent else WaveColors.BgPrimary)
                .padding(horizontal = layout.horizontalPadding, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            Column(
                modifier = Modifier
                    .width(244.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Library",
                    color = WaveColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(bottom = 8.dp, start = 8.dp)
                )
                LibrarySection.entries.forEach { section ->
                    val isSelected = selectedSection == section
                    val count = sectionCount(section)
                    TvFocusableSurface(
                        onClick = { selectedSection = section },
                        shape = RoundedCornerShape(12.dp),
                        normalColor = Color.Transparent,
                        focusedColor = WaveColors.BgFocus,
                        selected = isSelected,
                        selectedColor = Color(0xFFEAEAEA),
                        focusScale = 1.03f,
                        modifier = Modifier.fillMaxWidth()
                    ) { isFocused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = section.icon,
                                contentDescription = null,
                                tint = when {
                                    isSelected -> WaveColors.BgPrimary
                                    isFocused -> Color.White
                                    else -> WaveColors.TextSecondary
                                },
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = section.label,
                                color = when {
                                    isSelected -> WaveColors.BgPrimary
                                    isFocused -> Color.White
                                    else -> WaveColors.TextPrimary
                                },
                                fontSize = 15.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = count.toString(),
                                color = if (isSelected) WaveColors.BgPrimary else WaveColors.TextMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            renderRightPane(Modifier.weight(1f).fillMaxHeight())
        }
    }

    contextChannel?.let { ch ->
        ChannelContextDialog(
            channel = ch,
            isRecordingThisChannel = activeRecording?.matchesChannel(ch) == true,
            onWatchFullscreen = { onWatchChannel(ch) },
            onStopRecording = onStopActiveRecording,
            onToggleFavorite = { onToggleFavorite(ch) },
            onHideChannel = { onSetChannelHidden(ch.id, true) },
            onHideGroup = { onHideGroup(ch.groupTitle) },
            onDismiss = { contextChannel = null },
            recordLabel = if (isHomeDvr) "Record on Home DVR" else "Record to Google Drive"
        )
    }
}

@Composable
private fun ActiveRecordingBanner(
    active: ActiveRecordingStatus,
    isHomeDvr: Boolean,
    onStop: () -> Unit
) {
    val recMb = active.bytesRecorded / (1024.0 * 1024.0)
    val upMb = active.bytesUploaded / (1024.0 * 1024.0)
    Surface(
        color = Color(0xFF311218),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.FiberManualRecord,
                contentDescription = null,
                tint = WaveColors.AccentRed,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (active.isFinalizing) {
                        "Finalizing Recording: ${active.programTitle}"
                    } else {
                        "Recording Live: ${active.programTitle}"
                    },
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isHomeDvr) {
                        String.format("%s  •  Captured on Home DVR: %.1f MB", active.channelName, recMb)
                    } else {
                        String.format(
                            "%s  •  Captured: %.1f MB  •  Uploaded to Drive: %.1f MB",
                            active.channelName,
                            recMb,
                            upMb
                        )
                    },
                    color = WaveColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            TvFocusableSurface(
                onClick = onStop,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.AccentRed,
                focusedColor = Color.White,
                focusScale = 1.05f
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        tint = if (isFocused) WaveColors.BgPrimary else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Stop & Save",
                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun DriveRecordingRow(
    item: DriveRecordingItem,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    val sizeText = if (item.sizeBytes >= 1024L * 1024L * 1024L) {
        String.format("%.2f GB", item.sizeBytes / (1024.0 * 1024.0 * 1024.0))
    } else {
        String.format("%.1f MB", item.sizeBytes / (1024.0 * 1024.0))
    }
    val durText = if (item.durationSec > 0L) {
        val m = item.durationSec / 60L
        if (m >= 60) "${m / 60}h ${m % 60}m" else "${m.coerceAtLeast(1)}m"
    } else {
        ""
    }
    val metaParts = listOfNotNull(
        item.channelName.takeIf { it.isNotBlank() },
        durText.takeIf { it.isNotBlank() },
        sizeText,
        item.createdTimeIso.take(10).takeIf { it.isNotBlank() }
    ).joinToString("  •  ")

    Surface(
        color = WaveColors.BgElevated,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ChannelLogoBox(
                channelName = item.channelName.ifBlank { item.programTitle },
                logoUrl = "",
                size = 44.dp
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.programTitle,
                    color = WaveColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = metaParts,
                    color = WaveColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }

            TvFocusableSurface(
                onClick = onPlay,
                shape = RoundedCornerShape(999.dp),
                normalColor = Color(0xFFE6E6E6),
                focusedColor = Color.White,
                focusScale = 1.05f
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = WaveColors.BgPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Play",
                        color = WaveColors.BgPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            TvFocusableSurface(
                onClick = onDelete,
                shape = RoundedCornerShape(999.dp),
                normalColor = Color(0xFF3E191E),
                focusedColor = Color.White,
                focusScale = 1.05f
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Delete",
                        tint = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Delete",
                        color = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelGridOrEmpty(
    channels: List<ChannelEntity>,
    emptyText: String,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    onWatchChannel: (ChannelEntity) -> Unit,
    onLongClickChannel: (ChannelEntity) -> Unit
) {
    if (channels.isEmpty()) {
        EmptyCenterText(emptyText)
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 230.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        items(channels, key = { it.id }) { ch ->
            ChannelCard(
                channel = ch,
                nowNext = nowNextByTvgId[ch.tvgId],
                nowMs = nowMs,
                onClick = { onWatchChannel(ch) },
                onLongClick = { onLongClickChannel(ch) },
                width = 240.dp
            )
        }
    }
}

@Composable
private fun EmptyCenterText(message: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = message,
            color = WaveColors.TextSecondary,
            fontSize = 15.sp
        )
    }
}
