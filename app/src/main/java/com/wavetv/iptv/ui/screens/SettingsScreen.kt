package com.wavetv.iptv.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wavetv.iptv.BuildConfig
import com.wavetv.iptv.data.local.AppSettings
import com.wavetv.iptv.data.local.BufferProfile
import com.wavetv.iptv.data.local.PlaylistEntity
import com.wavetv.iptv.data.local.TimeshiftBufferOption
import com.wavetv.iptv.data.local.VideoResizeMode
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.data.repository.SyncStatus
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.network.NetworkUtils
import com.wavetv.iptv.network.StreamMirrorResolver
import com.wavetv.iptv.network.XtreamUrlBuilder
import com.wavetv.iptv.ui.components.CuratedAccountDialog
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors
import com.wavetv.iptv.update.OtaUpdatePolicy
import com.wavetv.iptv.update.OtaUpdateState

private enum class PlaylistAddMode {
    XTREAM,
    M3U
}

@Composable
fun SettingsScreen(
    playlists: List<PlaylistEntity>,
    settings: AppSettings,
    syncStatus: SyncStatus,
    totalChannels: Int,
    totalPrograms: Int,
    driveState: DriveAccountState,
    onOpenQrSetup: () -> Unit,
    onOpenDriveSignIn: () -> Unit,
    onDisconnectDrive: () -> Unit,
    onAddPlaylist: (name: String, m3uUrl: String, epgUrl: String, userAgent: String, epgOffsetMinutes: Int) -> Unit,
    onUpdatePlaylist: (PlaylistEntity, Boolean) -> Unit,
    onRefreshPlaylist: (Long) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onRefreshAll: () -> Unit,
    onRefreshEpgAll: () -> Unit,
    onClearEpgCache: () -> Unit,
    onTrySampleStreams: () -> Unit,
    onRestoreDefaultPlaylist: () -> Unit,
    onUpdateCuratedStreamAccount: (host: String, username: String, password: String) -> Unit,
    onClearCuratedStreamAccount: () -> Unit,
    onSetUsSanDiegoFilter: (Boolean) -> Unit,
    onSetGuideLivePreview: (Boolean) -> Unit,
    onSetInvertZapKeys: (Boolean) -> Unit,
    onSetConfirmExitOnBack: (Boolean) -> Unit,
    onSetShowRemoteHints: (Boolean) -> Unit,
    onSetBufferProfile: (BufferProfile) -> Unit,
    onSetTimeshiftMinutes: (Int) -> Unit,
    onSetDefaultResizeMode: (VideoResizeMode) -> Unit,
    onSetEpgRefreshHours: (Int) -> Unit,
    onSetDvrRetentionHours: (Int) -> Unit,
    otaState: OtaUpdateState = OtaUpdateState.Idle,
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {}
) {
    var addDialogMode by remember { mutableStateOf<PlaylistAddMode?>(null) }
    var editingPlaylist by remember { mutableStateOf<PlaylistEntity?>(null) }
    var showCuratedAccountDialog by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    pendingConfirm?.let { (title, message, action) ->
        com.wavetv.iptv.ui.components.ConfirmDialog(
            title = title,
            message = message,
            confirmLabel = title.removeSuffix("?"),
            onConfirm = action,
            onDismiss = { pendingConfirm = null }
        )
    }
    val localIp = remember { NetworkUtils.getLocalIpv4Address() ?: "Unavailable" }
    val layout = LocalWaveLayout.current
    val compactPortrait = layout.isCompactPortrait

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveColors.BgPrimary),
        contentPadding = PaddingValues(
            horizontal = if (layout.isCompactWidth) 16.dp else 42.dp,
            vertical = if (layout.isCompactWidth) 14.dp else 22.dp
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "hdr") {
            Text(
                text = "Settings",
                color = WaveColors.TextPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        // Sync status notice
        if (syncStatus.isSyncing || syncStatus.error != null || syncStatus.message.isNotBlank()) {
            item(key = "sync_banner") {
                val isErr = syncStatus.error != null
                Surface(
                    color = if (isErr) Color(0xFF3A181D) else Color(0xFF1A2838),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = syncStatus.error ?: syncStatus.message,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        // Featured Phone QR Setup Card
        item(key = "qr_featured") {
            TvFocusableSurface(
                onClick = onOpenQrSetup,
                shape = RoundedCornerShape(16.dp),
                normalColor = Color(0xFF1F161A),
                focusedColor = Color(0xFF2F2026),
                focusScale = 1.02f,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .background(WaveColors.AccentRed, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Setup Playlist via Phone QR Code (Recommended)",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Scan a QR code from your phone to update your Curated Account login, enter Xtream Codes credentials, paste M3U/EPG URLs, or upload an .m3u file without typing on the TV remote.",
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }

        // Playlist Action Row
        item(key = "pl_actions") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    ActionButtonPill(
                        icon = Icons.Rounded.VpnKey,
                        label = "Add Xtream Codes",
                        onClick = { addDialogMode = PlaylistAddMode.XTREAM }
                    )
                }
                item {
                    ActionButtonPill(
                        icon = Icons.Rounded.AddLink,
                        label = "Add M3U Manually",
                        onClick = { addDialogMode = PlaylistAddMode.M3U }
                    )
                }
                item {
                    ActionButtonPill(
                        icon = Icons.Rounded.Refresh,
                        label = "Restore Pre-Configured Playlist",
                        onClick = onRestoreDefaultPlaylist
                    )
                }
                item {
                    ActionButtonPill(
                        icon = Icons.Rounded.PlayArrow,
                        label = "Try Sample Free Channels",
                        onClick = onTrySampleStreams
                    )
                }
                if (playlists.isNotEmpty()) {
                    item {
                        ActionButtonPill(
                            icon = Icons.Rounded.Refresh,
                            label = "Refresh All Playlists & Guide",
                            onClick = onRefreshAll
                        )
                    }
                }
            }
        }

        item(key = "toggle_us_sd_filter") {
            SettingToggleRow(
                title = "Curated Channel Filter",
                subtitle = "Organizes the bundled playlist into US, Local, Entertainment, News, Movies, Kids & Sports categories. Custom M3U & Xtream playlists always load all their channels.",
                checked = settings.usSanDiegoFilterEnabled,
                onToggle = { onSetUsSanDiegoFilter(!settings.usSanDiegoFilterEnabled) }
            )
        }

        item(key = "curated_stream_account") {
            val effectiveCreds = StreamMirrorResolver.resolveEffectiveCredentials(
                customHost = settings.customStreamHost,
                customUsername = settings.customStreamUsername,
                customPassword = settings.customStreamPassword,
                buildHost = BuildConfig.DEFAULT_STREAM_HOST,
                buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
                buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
            )
            val activeHost = effectiveCreds.host
            val statusSubtitle = when (effectiveCreds.source) {
                StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE ->
                    "Signed in: ${effectiveCreds.username} @ $activeHost"
                StreamMirrorResolver.CredentialSource.BUILD_DEFAULT ->
                    "Pre-configured login: ${effectiveCreds.username} @ $activeHost"
                StreamMirrorResolver.CredentialSource.ACCOUNT_REQUIRED ->
                    "Account login required — enter your IPTV server host, username & password."
            }
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VpnKey,
                            contentDescription = null,
                            tint = when (effectiveCreds.source) {
                                StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE -> WaveColors.SuccessGreen
                                StreamMirrorResolver.CredentialSource.ACCOUNT_REQUIRED -> Color(0xFFFFB74D)
                                StreamMirrorResolver.CredentialSource.BUILD_DEFAULT -> WaveColors.TextSecondary
                            },
                            modifier = Modifier.size(26.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Curated Playlist Stream Account",
                                color = WaveColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = statusSubtitle,
                                color = WaveColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        if (!compactPortrait) {
                            ActionButtonPill(
                                icon = Icons.Rounded.Edit,
                                label = if (effectiveCreds.source == StreamMirrorResolver.CredentialSource.ACCOUNT_REQUIRED) {
                                    "Enter Login"
                                } else {
                                    "Change Account"
                                },
                                onClick = { showCuratedAccountDialog = true }
                            )
                            ActionButtonPill(
                                icon = Icons.Rounded.QrCode2,
                                label = "Phone QR",
                                onClick = onOpenQrSetup
                            )
                            if (effectiveCreds.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE) {
                                ActionIconPill(
                                    icon = Icons.Rounded.Delete,
                                    label = "Sign Out",
                                    tint = Color(0xFFFF7A85),
                                    onClick = {
                                        pendingConfirm = Triple(
                                            "Sign Out?",
                                            "Your saved IPTV username & password will be removed from this device. You'll need to enter them again to watch Live TV.",
                                            onClearCuratedStreamAccount
                                        )
                                    }
                                )
                            }
                        }
                    }
                    if (compactPortrait) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                ActionButtonPill(
                                    icon = Icons.Rounded.Edit,
                                    label = if (effectiveCreds.source == StreamMirrorResolver.CredentialSource.ACCOUNT_REQUIRED) {
                                        "Enter Login"
                                    } else {
                                        "Change Account"
                                    },
                                    onClick = { showCuratedAccountDialog = true }
                                )
                            }
                            item {
                                ActionButtonPill(
                                    icon = Icons.Rounded.QrCode2,
                                    label = "LAN Setup",
                                    onClick = onOpenQrSetup
                                )
                            }
                            if (effectiveCreds.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE) {
                                item {
                                    ActionIconPill(
                                        icon = Icons.Rounded.Delete,
                                        label = "Sign Out",
                                        tint = Color(0xFFFF7A85),
                                        onClick = {
                                            pendingConfirm = Triple(
                                                "Sign Out?",
                                                "Your saved IPTV username & password will be removed from this device. You'll need to enter them again to watch Live TV.",
                                                onClearCuratedStreamAccount
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Saved Playlists List
        item(key = "pl_section_title") {
            SectionHeading("Saved Playlists (${playlists.size})")
        }

        if (playlists.isEmpty()) {
            item(key = "pl_empty") {
                Text(
                    text = "No playlists added yet. Scan QR code or click \"Add M3U Manually\".",
                    color = WaveColors.TextMuted,
                    fontSize = 14.sp
                )
            }
        } else {
            items(playlists, key = { "pl_${it.id}" }) { pl ->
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pl.name,
                                color = WaveColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${pl.channelCount} channels  •  Synced: ${EpgTimeUtils.formatLastUpdated(pl.lastUpdatedMs)}  •  EPG: ${EpgTimeUtils.formatLastUpdated(pl.epgLastUpdatedMs)}",
                                color = WaveColors.TextSecondary,
                                fontSize = 12.sp
                            )
                            Text(
                                text = XtreamUrlBuilder.redactPasswordForDisplay(pl.m3uUrl),
                                color = WaveColors.TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        ActionIconPill(
                            icon = Icons.Rounded.Refresh,
                            label = "Refresh",
                            onClick = { onRefreshPlaylist(pl.id) }
                        )
                        ActionIconPill(
                            icon = Icons.Rounded.Edit,
                            label = "Edit",
                            onClick = { editingPlaylist = pl }
                        )
                        ActionIconPill(
                            icon = Icons.Rounded.Delete,
                            label = "Delete",
                            tint = Color(0xFFFF7A85),
                            onClick = {
                                pendingConfirm = Triple(
                                    "Delete Playlist?",
                                    "\"${pl.name}\" and its ${pl.channelCount} channels, favorites and guide data will be removed from this device.",
                                    { onDeletePlaylist(pl.id) }
                                )
                            }
                        )
                    }
                }
            }
        }

        // DVR Storage Section (Home Server SSD or Google Drive)
        item(key = "drive_title") {
            val isLocalDvr = settings.localDvrServerUrl.isNotBlank()
            SectionHeading(if (isLocalDvr) "Home Server DVR (Local SSD)" else "Cloud DVR (Google Drive)")
        }
        item(key = "drive_card") {
            val isLocalDvr = settings.localDvrServerUrl.isNotBlank()
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        imageVector = if (driveState.isConnected) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = if (driveState.isConnected) WaveColors.SuccessGreen else WaveColors.TextSecondary,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isLocalDvr) {
                                "Connected: ${driveState.accountEmail}"
                            } else if (driveState.isConnected) {
                                "Connected: ${driveState.accountEmail.ifBlank { "Google Drive Linked" }}"
                            } else {
                                "Google Drive Not Connected"
                            },
                            color = WaveColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isLocalDvr) {
                                "Recordings capture server-side directly into /media/Recordings/WaveTV on your home SSD"
                            } else if (driveState.isConnected) {
                                "Live TV recordings stream in 2 MB paced chunks to '${driveState.folderName}'"
                            } else {
                                "Connect Google Drive via the Phone QR setup page to record Live TV"
                            },
                            color = WaveColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (!isLocalDvr) {
                        if (!driveState.isConnected) {
                            if (driveState.hasTvDeviceClient) {
                                ActionButtonPill(
                                    icon = Icons.Rounded.CloudDone,
                                    label = "Sign in with Google Drive",
                                    onClick = onOpenDriveSignIn
                                )
                                ActionButtonPill(
                                    icon = Icons.Rounded.QrCode2,
                                    label = "Phone QR Fallback",
                                    onClick = onOpenQrSetup
                                )
                            } else {
                                ActionButtonPill(
                                    icon = Icons.Rounded.QrCode2,
                                    label = "Connect via Phone QR",
                                    onClick = onOpenQrSetup
                                )
                                ActionButtonPill(
                                    icon = Icons.Rounded.CloudDone,
                                    label = "TV Code Sign-In",
                                    onClick = onOpenDriveSignIn
                                )
                            }
                        } else {
                            ActionButtonPill(
                                icon = Icons.Rounded.QrCode2,
                                label = "Manage via Phone QR",
                                onClick = onOpenQrSetup
                            )
                            ActionIconPill(
                                icon = Icons.Rounded.Delete,
                                label = "Disconnect",
                                tint = Color(0xFFFF7A85),
                                onClick = {
                                    pendingConfirm = Triple(
                                        "Disconnect DVR?",
                                        "Recording will stop working on this device until you link it again. Existing recordings are not deleted.",
                                        onDisconnectDrive
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        item(key = "drive_retention") {
            val isLocalDvr = settings.localDvrServerUrl.isNotBlank()
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(
                            text = "DVR Storage Limit (Auto-Overwrite Oldest)",
                            color = WaveColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Automatically deletes the oldest recordings in ${if (isLocalDvr) "Home Server DVR" else "Google Drive"} when new recordings exceed this cap",
                            color = WaveColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            5 to "5 hrs",
                            10 to "10 hrs",
                            20 to "20 hrs",
                            50 to "50 hrs",
                            0 to "Unlimited"
                        ).forEach { (hours, label) ->
                            val selected = settings.dvrMaxRetentionHours == hours
                            TvFocusableSurface(
                                onClick = { onSetDvrRetentionHours(hours) },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = label,
                                    color = when {
                                        selected -> WaveColors.BgPrimary
                                        isFocused -> Color.White
                                        else -> WaveColors.TextPrimary
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Playback & Remote Controls
        item(key = "playback_title") {
            SectionHeading("Playback & Remote Controls")
        }

        item(key = "toggle_preview") {
            SettingToggleRow(
                title = "Auto-Tune Channel on Highlight in Guide",
                subtitle = "OFF (recommended): Click a channel to switch to it. ON: Automatically tune channels while scrolling the EPG.",
                checked = settings.guideLivePreviewEnabled,
                onToggle = { onSetGuideLivePreview(!settings.guideLivePreviewEnabled) }
            )
        }
        item(key = "toggle_invert") {
            SettingToggleRow(
                title = "Invert Up/Down Channel Zapping",
                subtitle = "Swap Up/Down remote arrows when flipping channels fullscreen",
                checked = settings.invertZapKeys,
                onToggle = { onSetInvertZapKeys(!settings.invertZapKeys) }
            )
        }
        item(key = "toggle_hints") {
            SettingToggleRow(
                title = "Show Remote Shortcut Hints",
                subtitle = "Display subtle button reminders in the Guide and OSD",
                checked = settings.showRemoteHints,
                onToggle = { onSetShowRemoteHints(!settings.showRemoteHints) }
            )
        }
        item(key = "toggle_exit") {
            SettingToggleRow(
                title = "Confirm Exit on Back Button",
                subtitle = "Press Back twice on Home screen to leave WaveTV",
                checked = settings.confirmExitOnBack,
                onToggle = { onSetConfirmExitOnBack(!settings.confirmExitOnBack) }
            )
        }

        // Buffer Profile
        item(key = "buffer_profile") {
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Stream Buffer Profile",
                        color = WaveColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BufferProfile.entries.forEach { profile ->
                            val selected = settings.bufferProfile == profile
                            TvFocusableSurface(
                                onClick = { onSetBufferProfile(profile) },
                                shape = RoundedCornerShape(10.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White,
                                modifier = Modifier.weight(1f)
                            ) { isFocused ->
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = profile.label,
                                        color = when {
                                            selected -> WaveColors.BgPrimary
                                            isFocused -> Color.White
                                            else -> WaveColors.TextPrimary
                                        },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = profile.description,
                                        color = if (selected) Color(0xFF333333) else WaveColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live TV Pause & Rewind (Timeshift)
        item(key = "timeshift_buffer") {
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "Live TV Pause & Rewind (Timeshift)",
                            color = WaveColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Buffers the active channel in temporary cache so you can pause, rewind, and resume using only 1 IPTV connection. Cleared automatically when you change channels.",
                            color = WaveColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TimeshiftBufferOption.entries.forEach { option ->
                            val selected = settings.timeshiftMinutes == option.minutes
                            TvFocusableSurface(
                                onClick = { onSetTimeshiftMinutes(option.minutes) },
                                shape = RoundedCornerShape(10.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White,
                                modifier = Modifier.weight(1f)
                            ) { isFocused ->
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = option.label,
                                        color = when {
                                            selected -> WaveColors.BgPrimary
                                            isFocused -> Color.White
                                            else -> WaveColors.TextPrimary
                                        },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = option.description,
                                        color = if (selected) Color(0xFF333333) else WaveColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Default Aspect Ratio
        item(key = "aspect_default") {
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Default Video Aspect Ratio",
                        color = WaveColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResizeMode.entries.forEach { mode ->
                            val selected = settings.defaultResizeMode == mode
                            TvFocusableSurface(
                                onClick = { onSetDefaultResizeMode(mode) },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = mode.label,
                                    color = when {
                                        selected -> WaveColors.BgPrimary
                                        isFocused -> Color.White
                                        else -> WaveColors.TextPrimary
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // EPG Section
        item(key = "epg_title") {
            SectionHeading("TV Guide (XMLTV EPG)")
        }
        item(key = "epg_controls") {
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Auto-Refresh Guide Interval",
                            color = WaveColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(6 to "6h", 12 to "12h", 24 to "24h", 0 to "Manual").forEach { (hrs, lbl) ->
                                val selected = settings.epgAutoRefreshHours == hrs
                                TvFocusableSurface(
                                    onClick = { onSetEpgRefreshHours(hrs) },
                                    shape = RoundedCornerShape(999.dp),
                                    normalColor = WaveColors.BgCard,
                                    focusedColor = Color(0xFF3C3C44),
                                    selected = selected,
                                    selectedColor = Color.White
                                ) { isFocused ->
                                    Text(
                                        text = lbl,
                                        color = when {
                                            selected -> WaveColors.BgPrimary
                                            isFocused -> Color.White
                                            else -> WaveColors.TextPrimary
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionButtonPill(
                            icon = Icons.Rounded.Refresh,
                            label = "Update TV Guide Now",
                            onClick = onRefreshEpgAll
                        )
                        ActionButtonPill(
                            icon = Icons.Rounded.Delete,
                            label = "Clear Guide Cache",
                            onClick = onClearEpgCache
                        )
                    }
                }
            }
        }

        // App Updates (Self-Hosted OTA)
        item(key = "ota_section") {
            SectionHeading("App Updates (OTA)")
        }
        item(key = "ota_card") {
            val trackLabel = when {
                BuildConfig.OTA_TRACK.equals("bayarea", ignoreCase = true) -> "Bay Area"
                BuildConfig.OTA_TRACK.equals("sandiego", ignoreCase = true) -> "San Diego"
                BuildConfig.OTA_TRACK.equals("public", ignoreCase = true) || BuildConfig.OTA_TRACK.isBlank() -> "GitHub Releases"
                else -> BuildConfig.OTA_TRACK.replaceFirstChar { it.uppercase() }
            }
            val otaStatusText = when (otaState) {
                OtaUpdateState.Idle ->
                    "Check for new WaveTV releases directly over the air — your saved IPTV login & settings stay intact."
                OtaUpdateState.Checking ->
                    "Checking WaveTV update server ($trackLabel)..."
                is OtaUpdateState.UpToDate ->
                    "Up to date — running latest $trackLabel release (v${BuildConfig.VERSION_NAME})."
                is OtaUpdateState.Available ->
                    "WaveTV v${otaState.manifest.versionName} is ready (${OtaUpdatePolicy.formatBytes(otaState.manifest.sizeBytes)})."
                is OtaUpdateState.Downloading -> {
                    val total = otaState.totalBytes.coerceAtLeast(1L)
                    val pct = ((otaState.downloadedBytes.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(0, 100)
                    "Downloading WaveTV v${otaState.manifest.versionName} ($pct%)..."
                }
                is OtaUpdateState.ReadyToInstall ->
                    "WaveTV v${otaState.manifest.versionName} downloaded & SHA-256 verified — ready to install."
                is OtaUpdateState.Error ->
                    otaState.message
            }
            val otaButtonLabel = when (otaState) {
                is OtaUpdateState.Available -> "Download v${otaState.manifest.versionName}"
                is OtaUpdateState.ReadyToInstall -> "Install v${otaState.manifest.versionName}"
                OtaUpdateState.Checking,
                is OtaUpdateState.Downloading -> "View Progress"
                else -> "Check for Updates"
            }
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = when (otaState) {
                                is OtaUpdateState.Available,
                                is OtaUpdateState.ReadyToInstall -> WaveColors.SuccessGreen
                                is OtaUpdateState.Error -> Color(0xFFFF8C94)
                                else -> WaveColors.TextSecondary
                            },
                            modifier = Modifier.size(26.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "WaveTV v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})  •  $trackLabel",
                                color = WaveColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = otaStatusText,
                                color = WaveColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        if (!compactPortrait) {
                            ActionButtonPill(
                                icon = Icons.Rounded.SystemUpdate,
                                label = otaButtonLabel,
                                onClick = {
                                    when (otaState) {
                                        OtaUpdateState.Idle,
                                        is OtaUpdateState.UpToDate,
                                        is OtaUpdateState.Error -> {
                                            onCheckForUpdates()
                                            onOpenUpdateDialog()
                                        }
                                        else -> onOpenUpdateDialog()
                                    }
                                }
                            )
                        }
                    }
                    if (compactPortrait) {
                        ActionButtonPill(
                            icon = Icons.Rounded.SystemUpdate,
                            label = otaButtonLabel,
                            onClick = {
                                when (otaState) {
                                    OtaUpdateState.Idle,
                                    is OtaUpdateState.UpToDate,
                                    is OtaUpdateState.Error -> {
                                        onCheckForUpdates()
                                        onOpenUpdateDialog()
                                    }
                                    else -> onOpenUpdateDialog()
                                }
                            }
                        )
                    }
                }
            }
        }

        // About
        item(key = "about_section") {
            SectionHeading("About WaveTV")
        }
        item(key = "about_card") {
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "WaveTV v${BuildConfig.VERSION_NAME}  •  LAN IP: $localIp",
                        color = WaveColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "$totalChannels channels  •  $totalPrograms EPG programs",
                        color = WaveColors.TextSecondary,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    addDialogMode?.let { mode ->
        PlaylistFormDialog(
            initial = null,
            initialMode = mode,
            onSave = { name, m3uUrl, epgUrl, ua, offset ->
                onAddPlaylist(name, m3uUrl, epgUrl, ua, offset)
                addDialogMode = null
            },
            onDismiss = { addDialogMode = null }
        )
    }

    editingPlaylist?.let { existing ->
        val editMode = if (XtreamUrlBuilder.parseXtreamM3uUrl(existing.m3uUrl) != null) {
            PlaylistAddMode.XTREAM
        } else {
            PlaylistAddMode.M3U
        }
        PlaylistFormDialog(
            initial = existing,
            initialMode = editMode,
            onSave = { name, m3uUrl, epgUrl, ua, offset ->
                onUpdatePlaylist(
                    existing.copy(
                        name = name,
                        m3uUrl = m3uUrl,
                        epgUrl = epgUrl,
                        userAgent = ua,
                        epgOffsetMinutes = offset
                    ),
                    true
                )
                editingPlaylist = null
            },
            onDismiss = { editingPlaylist = null }
        )
    }

    if (showCuratedAccountDialog) {
        val effectiveCreds = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = settings.customStreamHost,
            customUsername = settings.customStreamUsername,
            customPassword = settings.customStreamPassword,
            buildHost = BuildConfig.DEFAULT_STREAM_HOST,
            buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
            buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
        )
        CuratedAccountDialog(
            initialHost = effectiveCreds.host,
            initialUsername = if (effectiveCreds.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE) {
                effectiveCreds.username
            } else {
                ""
            },
            hasCustomOverride = effectiveCreds.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE,
            onSave = { h, u, p ->
                onUpdateCuratedStreamAccount(h, u, p)
                showCuratedAccountDialog = false
            },
            onReset = {
                onClearCuratedStreamAccount()
                showCuratedAccountDialog = false
            },
            onDismiss = { showCuratedAccountDialog = false },
            onOpenPhoneQr = {
                showCuratedAccountDialog = false
                onOpenQrSetup()
            }
        )
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        color = WaveColors.TextPrimary,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp)
    )
}

@Composable
private fun ActionButtonPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        normalColor = WaveColors.BgCard,
        focusedColor = Color.White,
        focusScale = 1.04f
    ) { isFocused ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ActionIconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = WaveColors.TextPrimary,
    onClick: () -> Unit
) {
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        normalColor = WaveColors.BgCard,
        focusedColor = Color.White,
        focusScale = 1.05f
    ) { isFocused ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isFocused) WaveColors.BgPrimary else tint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = if (isFocused) WaveColors.BgPrimary else tint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    TvFocusableSurface(
        onClick = onToggle,
        shape = RoundedCornerShape(14.dp),
        normalColor = WaveColors.BgElevated,
        focusedColor = WaveColors.BgFocus,
        focusScale = 1.015f,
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
                    text = title,
                    color = if (isFocused) Color.White else WaveColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = WaveColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = WaveColors.AccentRed,
                    uncheckedThumbColor = WaveColors.TextSecondary,
                    uncheckedTrackColor = WaveColors.BgCard
                )
            )
        }
    }
}

@Composable
private fun PlaylistFormDialog(
    initial: PlaylistEntity?,
    initialMode: PlaylistAddMode,
    onSave: (name: String, m3uUrl: String, epgUrl: String, userAgent: String, epgOffsetMinutes: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val parsedXtream = remember(initial?.m3uUrl) {
        initial?.m3uUrl?.let { XtreamUrlBuilder.parseXtreamM3uUrl(it) }
    }
    var mode by remember(initial?.id, initialMode) { mutableStateOf(initialMode) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var m3uUrl by remember { mutableStateOf(initial?.m3uUrl ?: "") }
    var serverUrl by remember { mutableStateOf(parsedXtream?.serverUrl ?: "") }
    var username by remember { mutableStateOf(parsedXtream?.username ?: "") }
    var password by remember { mutableStateOf(parsedXtream?.password ?: "") }
    var outputFormat by remember { mutableStateOf(parsedXtream?.outputFormat ?: "ts") }
    var epgUrl by remember { mutableStateOf(initial?.epgUrl ?: "") }
    var userAgent by remember { mutableStateOf(initial?.userAgent ?: "") }
    var offsetStr by remember { mutableStateOf((initial?.epgOffsetMinutes ?: 0).toString()) }
    var formError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 540.dp)
        ) {
            com.wavetv.iptv.ui.components.DialogInitialFocus()
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = when {
                        initial != null -> "Edit Playlist"
                        mode == PlaylistAddMode.XTREAM -> "Add Xtream Codes Playlist"
                        else -> "Add M3U Playlist"
                    },
                    color = WaveColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                if (initial?.localFilePath.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        listOf(
                            PlaylistAddMode.XTREAM to "Xtream Codes (User / Pass)",
                            PlaylistAddMode.M3U to "M3U URL"
                        ).forEach { (tabMode, label) ->
                            val selected = mode == tabMode
                            TvFocusableSurface(
                                onClick = {
                                    mode = tabMode
                                    formError = null
                                },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White,
                                modifier = Modifier.weight(1f)
                            ) { isFocused ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = when {
                                            selected -> WaveColors.BgPrimary
                                            isFocused -> Color.White
                                            else -> WaveColors.TextPrimary
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                val tfColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.White,
                    unfocusedBorderColor = WaveColors.BorderSubtle,
                    focusedTextColor = WaveColors.TextPrimary,
                    unfocusedTextColor = WaveColors.TextPrimary,
                    focusedContainerColor = WaveColors.BgCard,
                    unfocusedContainerColor = WaveColors.BgCard
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )

                if (mode == PlaylistAddMode.XTREAM) {
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it; formError = null },
                        label = { Text("Server URL * (e.g. http://server.example:8080)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false
                        ),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; formError = null },
                        label = { Text("Username *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false
                        ),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; formError = null },
                        label = { Text("Password *") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false
                        ),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Stream Format:",
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        listOf("ts" to "MPEG-TS (.ts)", "m3u8" to "HLS (.m3u8)").forEach { (fmt, lbl) ->
                            val selected = outputFormat == fmt
                            TvFocusableSurface(
                                onClick = { outputFormat = fmt },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = lbl,
                                    color = when {
                                        selected -> WaveColors.BgPrimary
                                        isFocused -> Color.White
                                        else -> WaveColors.TextPrimary
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = m3uUrl,
                        onValueChange = { m3uUrl = it; formError = null },
                        label = { Text("M3U / M3U8 URL *") },
                        singleLine = true,
                        enabled = initial?.localFilePath.isNullOrBlank(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false
                        ),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = epgUrl,
                    onValueChange = { epgUrl = it },
                    label = {
                        Text(
                            if (mode == PlaylistAddMode.XTREAM) {
                                "XMLTV EPG URL (optional — auto-uses server EPG if blank)"
                            } else {
                                "XMLTV EPG URL (optional)"
                            }
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                        autoCorrectEnabled = false
                    ),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = userAgent,
                    onValueChange = { userAgent = it },
                    label = { Text("Custom User-Agent (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                        autoCorrectEnabled = false
                    ),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = offsetStr,
                    onValueChange = { offsetStr = it },
                    label = { Text("EPG Time Offset (minutes, e.g. -60 or 60)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )

                formError?.let { err ->
                    Text(text = err, color = Color(0xFFFF8C94), fontSize = 13.sp)
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TvFocusableSurface(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(1f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cancel",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    TvFocusableSurface(
                        onClick = {
                            if (mode == PlaylistAddMode.XTREAM) {
                                val normalizedServer = XtreamUrlBuilder.normalizeServerUrl(serverUrl)
                                val cleanUser = username.trim()
                                val cleanPass = password.trim()
                                if (normalizedServer.isBlank() || cleanUser.isBlank() || cleanPass.isBlank()) {
                                    formError = "Please enter Server URL, Username, and Password"
                                } else {
                                    val builtM3u = XtreamUrlBuilder.buildM3uUrl(
                                        serverUrl = normalizedServer,
                                        username = cleanUser,
                                        password = cleanPass,
                                        outputFormat = outputFormat
                                    )
                                    val resolvedEpg = epgUrl.trim().ifBlank {
                                        XtreamUrlBuilder.buildEpgUrl(normalizedServer, cleanUser, cleanPass)
                                    }
                                    onSave(
                                        name.ifBlank { "My Xtream IPTV" },
                                        builtM3u,
                                        resolvedEpg,
                                        userAgent.trim(),
                                        offsetStr.trim().toIntOrNull() ?: 0
                                    )
                                }
                            } else {
                                if (m3uUrl.isBlank()) {
                                    formError = "Please enter a valid M3U URL"
                                } else {
                                    onSave(
                                        name.ifBlank { "My IPTV" },
                                        m3uUrl.trim(),
                                        epgUrl.trim(),
                                        userAgent.trim(),
                                        offsetStr.trim().toIntOrNull() ?: 0
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.AccentRed,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(1f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Save & Import",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
