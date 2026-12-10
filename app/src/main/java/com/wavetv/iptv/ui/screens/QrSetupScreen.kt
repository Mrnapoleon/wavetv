package com.wavetv.iptv.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavetv.iptv.data.local.PlaylistEntity
import com.wavetv.iptv.data.repository.IptvRepository
import com.wavetv.iptv.data.repository.SyncStatus
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.drive.DriveAuthRepository
import com.wavetv.iptv.drive.GoogleDriveClient
import com.wavetv.iptv.network.LanSetupServer
import com.wavetv.iptv.network.NetworkUtils
import com.wavetv.iptv.network.QrCodeGenerator
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun QrSetupScreen(
    repository: IptvRepository,
    driveAuthRepository: DriveAuthRepository,
    googleDriveClient: GoogleDriveClient,
    driveState: DriveAccountState,
    playlists: List<PlaylistEntity>,
    syncStatus: SyncStatus,
    onDoneGoToGuide: () -> Unit,
    onOpenDriveSignIn: () -> Unit,
    onBack: () -> Unit
) {
    var activePort by remember { mutableIntStateOf(8787) }
    var serverError by remember { mutableStateOf<String?>(null) }
    val localIp = remember { NetworkUtils.getLocalIpv4Address() }

    DisposableEffect(repository, driveAuthRepository, googleDriveClient) {
        var server: LanSetupServer? = null
        var boundPort = 8787
        for (candidatePort in 8787..8795) {
            try {
                val instance = LanSetupServer(
                    repository = repository,
                    driveAuthRepository = driveAuthRepository,
                    googleDriveClient = googleDriveClient,
                    port = candidatePort
                )
                instance.start(5000, false)
                server = instance
                boundPort = candidatePort
                break
            } catch (_: Exception) {
                // try next port
            }
        }
        if (server == null) {
            serverError = "Could not start LAN setup server. Check Wi-Fi / Ethernet connection."
        } else {
            activePort = boundPort
            serverError = null
        }
        onDispose {
            server?.stopServer()
        }
    }

    val setupUrl = remember(localIp, activePort) {
        if (localIp != null) "http://$localIp:$activePort" else null
    }
    val qrBitmap = remember(setupUrl) {
        setupUrl?.let { QrCodeGenerator.generateBitmap(it, 512) }?.asImageBitmap()
    }

    val context = LocalContext.current
    val layout = LocalWaveLayout.current
    val compactPortrait = layout.isCompactPortrait
    val isHandset = !layout.isTv
    val localSetupUrl = "http://127.0.0.1:$activePort"

    if (compactPortrait) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(WaveColors.BgPrimary)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Playlist & Cloud DVR Setup",
                color = WaveColors.TextPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Surface(
                color = WaveColors.BgElevated,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (serverError == null) {
                        TvFocusableSurface(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(localSetupUrl)))
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            normalColor = WaveColors.AccentRed,
                            focusedColor = Color.White
                        ) { isFocused ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInBrowser,
                                    contentDescription = null,
                                    tint = if (isFocused) WaveColors.BgPrimary else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Open Setup Page on This Phone",
                                    color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    if (qrBitmap != null && setupUrl != null && serverError == null) {
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.size(180.dp)
                        ) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "Scan QR to Setup WaveTV",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp)
                            )
                        }
                        Text(
                            text = setupUrl,
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else if (serverError != null) {
                        Text(
                            text = serverError!!,
                            color = Color(0xFFFF8C94),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (syncStatus.isSyncing || syncStatus.error != null || syncStatus.message.isNotBlank()) {
                val isErr = syncStatus.error != null
                Surface(
                    color = if (isErr) Color(0xFF3A181D) else Color(0xFF1A2838),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (isErr) Color(0xFFFF8C94) else Color(0xFF8CC2FF)
                        )
                        Text(
                            text = syncStatus.error ?: syncStatus.message,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvFocusableSurface(
                    onClick = onBack,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.BgCard,
                    focusedColor = Color.White
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary
                        )
                        Text(
                            text = "Back",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
                if (playlists.any { it.channelCount > 0 }) {
                    TvFocusableSurface(
                        onClick = onDoneGoToGuide,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = Color(0xFFE6E6E6),
                        focusedColor = Color.White
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LiveTv,
                                contentDescription = null,
                                tint = WaveColors.BgPrimary
                            )
                            Text(
                                text = "Open Live Guide",
                                color = WaveColors.BgPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveColors.BgPrimary)
            .padding(horizontal = if (isHandset) 20.dp else 42.dp, vertical = if (isHandset) 14.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left QR Code Card
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .weight(0.9f)
                .fillMaxHeight()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (qrBitmap != null && setupUrl != null && serverError == null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.size(236.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "Scan QR to Setup WaveTV",
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "Scan with your Phone Camera",
                        color = WaveColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = WaveColors.BgCard,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = WaveColors.SuccessGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = setupUrl,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                } else {
                    Text(
                        text = serverError ?: "No local network IP detected.\nConnect your TV to Wi-Fi or Ethernet first.",
                        color = Color(0xFFFF8C94),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Right Instructions + Live Sync Status
        Column(
            modifier = Modifier
                .weight(1.1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Phone Playlist & Cloud DVR Setup",
                    color = WaveColors.TextPrimary,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "1. Keep your phone and TV on the same Wi-Fi network.\n" +
                        "2. Scan the QR code (or open the URL on your phone).\n" +
                        "3. Update your Curated Account login (username & password), add an Xtream/M3U playlist, or open 'Google Drive DVR'.",
                    color = WaveColors.TextSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )

                // Live Google Drive DVR Status Card
                Surface(
                    color = if (driveState.isConnected) Color(0xFF152D20) else WaveColors.BgElevated,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (driveState.isConnected) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = if (driveState.isConnected) WaveColors.SuccessGreen else WaveColors.TextSecondary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (driveState.isConnected) {
                                    "Google Drive DVR Connected: ${driveState.accountEmail.ifBlank { "Linked" }}"
                                } else {
                                    "Google Drive DVR: Not Connected"
                                },
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (driveState.isConnected) {
                                    "Recordings save to folder: ${driveState.folderName}"
                                } else if (driveState.hasTvDeviceClient) {
                                    "Use Quick TV Sign-In on the 'Google Drive DVR' tab OR tap Sign in with TV Code"
                                } else {
                                    "Open the 'Google Drive DVR' tab on your phone to link Google Drive"
                                },
                                color = WaveColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        if (!driveState.isConnected && driveState.hasTvDeviceClient) {
                            TvFocusableSurface(
                                onClick = onOpenDriveSignIn,
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.AccentRed,
                                focusedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = "Sign in with TV Code",
                                    color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                if (syncStatus.isSyncing || syncStatus.error != null || syncStatus.message.isNotBlank()) {
                    val isErr = syncStatus.error != null
                    Surface(
                        color = if (isErr) Color(0xFF3A181D) else Color(0xFF1A2838),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = if (isErr) Color(0xFFFF8C94) else Color(0xFF8CC2FF)
                            )
                            Text(
                                text = syncStatus.error ?: syncStatus.message,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Text(
                    text = "Playlists on this TV (${playlists.size})",
                    color = WaveColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp)
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(156.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(WaveColors.BgElevated)
                        .padding(14.dp)
                ) {
                    if (playlists.isEmpty()) {
                        Text(
                            text = "Waiting for a playlist from your phone...",
                            color = WaveColors.TextMuted,
                            fontSize = 14.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(playlists, key = { it.id }) { pl ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = pl.name,
                                        color = WaveColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${pl.channelCount} channels",
                                        color = WaveColors.SuccessGreen,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvFocusableSurface(
                    onClick = onBack,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.BgCard,
                    focusedColor = Color.White
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary
                        )
                        Text(
                            text = "Back",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }

                if (playlists.any { it.channelCount > 0 }) {
                    TvFocusableSurface(
                        onClick = onDoneGoToGuide,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = Color(0xFFE6E6E6),
                        focusedColor = Color.White,
                        focusScale = 1.05f
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LiveTv,
                                contentDescription = null,
                                tint = WaveColors.BgPrimary
                            )
                            Text(
                                text = "Open Live Guide",
                                color = WaveColors.BgPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
