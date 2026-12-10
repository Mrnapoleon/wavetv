package com.wavetv.iptv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wavetv.iptv.drive.DeviceCodeSession
import com.wavetv.iptv.drive.DevicePollResult
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.drive.GoogleDriveClient
import com.wavetv.iptv.network.QrCodeGenerator
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun DriveDeviceSignInDialog(
    googleDriveClient: GoogleDriveClient,
    driveState: DriveAccountState,
    onConnected: () -> Unit,
    onOpenPhoneQrFallback: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = WaveColors.BgCard,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .widthIn(max = 780.dp)
        ) {
            if (!driveState.hasTvDeviceClient) {
                MissingTvClientContent(
                    onOpenPhoneQrFallback = onOpenPhoneQrFallback,
                    onDismiss = onDismiss
                )
            } else {
                DeviceCodeSignInContent(
                    googleDriveClient = googleDriveClient,
                    onConnected = onConnected,
                    onOpenPhoneQrFallback = onOpenPhoneQrFallback,
                    onDismiss = onDismiss
                )
            }
        }
    }
}

@Composable
private fun MissingTvClientContent(
    onOpenPhoneQrFallback: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier.padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.QrCode2,
                contentDescription = null,
                tint = WaveColors.AccentRed,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = "Google Drive Quick TV Sign-In",
                color = WaveColors.TextPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        Text(
            text = "1-click TV sign-in needs a Google TV Device OAuth Client ID (baked into the APK or saved once via Phone QR). Open Phone QR Setup to save a TV Device Client ID, or use the manual Desktop OAuth / Refresh Token fallback there.",
            color = WaveColors.TextSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvFocusableSurface(
                onClick = onOpenPhoneQrFallback,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.AccentRed,
                focusedColor = Color.White
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = null,
                        tint = if (isFocused) WaveColors.BgPrimary else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Open Phone QR Setup",
                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            TvFocusableSurface(
                onClick = onDismiss,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.BgElevated,
                focusedColor = Color.White
            ) { isFocused ->
                Text(
                    text = "Close",
                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun DeviceCodeSignInContent(
    googleDriveClient: GoogleDriveClient,
    onConnected: () -> Unit,
    onOpenPhoneQrFallback: () -> Unit,
    onDismiss: () -> Unit
) {
    var retryKey by remember { mutableIntStateOf(0) }
    var session by remember { mutableStateOf<DeviceCodeSession?>(null) }
    var isRequesting by remember { mutableStateOf(true) }
    var isError by remember { mutableStateOf(false) }
    var isApproved by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Requesting TV sign-in code from Google...") }
    var remainingSec by remember { mutableIntStateOf(0) }

    LaunchedEffect(retryKey) {
        session = null
        isRequesting = true
        isError = false
        isApproved = false
        statusText = "Requesting TV sign-in code from Google..."
        remainingSec = 0

        val res = googleDriveClient.requestDeviceCode()
        if (res.isFailure) {
            isRequesting = false
            isError = true
            statusText = res.exceptionOrNull()?.message ?: "Could not start Google TV sign-in"
            return@LaunchedEffect
        }

        val sess = res.getOrThrow()
        session = sess
        isRequesting = false
        statusText = "Waiting for you to sign in and approve on your phone..."

        var pollIntervalMs = sess.intervalSec.coerceAtLeast(5) * 1000L
        var elapsedSincePoll = 0L

        while (currentCoroutineContext().isActive) {
            val leftSec = ((sess.expiresAtMs - System.currentTimeMillis()) / 1000L)
                .toInt()
                .coerceAtLeast(0)
            remainingSec = leftSec
            if (leftSec <= 0) {
                isError = true
                statusText = "Sign-in code expired. Select 'Get New Code' to try again."
                break
            }

            if (elapsedSincePoll >= pollIntervalMs) {
                elapsedSincePoll = 0L
                when (val poll = googleDriveClient.pollDeviceToken(sess)) {
                    is DevicePollResult.Approved -> {
                        isApproved = true
                        isError = false
                        val label = poll.state.accountEmail.ifBlank { "Google Drive Linked" }
                        statusText = "Connected: $label"
                        onConnected()
                        delay(1200L)
                        onDismiss()
                        break
                    }
                    DevicePollResult.Pending -> Unit
                    DevicePollResult.SlowDown -> {
                        pollIntervalMs += 5000L
                    }
                    is DevicePollResult.Denied -> {
                        isError = true
                        statusText = poll.message
                        break
                    }
                    is DevicePollResult.Expired -> {
                        isError = true
                        statusText = poll.message
                        break
                    }
                    is DevicePollResult.Error -> {
                        isError = true
                        statusText = poll.message
                        break
                    }
                }
            }

            delay(1000L)
            elapsedSincePoll += 1000L
        }
    }

    val qrBitmap = remember(session?.verificationUrl) {
        session?.verificationUrl?.let { QrCodeGenerator.generateBitmap(it, 420) }?.asImageBitmap()
    }

    Column(
        modifier = Modifier.padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (isApproved) Icons.Rounded.CloudDone else Icons.Rounded.QrCode2,
                contentDescription = null,
                tint = if (isApproved) WaveColors.SuccessGreen else WaveColors.AccentRed,
                modifier = Modifier.size(30.dp)
            )
            Column {
                Text(
                    text = "Sign in to Google Drive",
                    color = WaveColors.TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Scan with any phone — recordings upload directly to your WaveTV Recordings folder",
                    color = WaveColors.TextSecondary,
                    fontSize = 13.sp
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // QR box
            Box(
                modifier = Modifier
                    .size(210.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isRequesting -> CircularProgressIndicator(color = WaveColors.AccentRed)
                    qrBitmap != null -> Image(
                        bitmap = qrBitmap,
                        contentDescription = "Google Device Sign-In QR Code",
                        modifier = Modifier.size(188.dp)
                    )
                    else -> Text(
                        text = "No QR",
                        color = Color.DarkGray,
                        fontSize = 13.sp
                    )
                }
            }

            // Instructions + code
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val activeSession = session
                if (activeSession != null) {
                    Text(
                        text = "1. Scan the QR code or visit:",
                        color = WaveColors.TextSecondary,
                        fontSize = 14.sp
                    )
                    Text(
                        text = activeSession.verificationUrl
                            .removePrefix("https://")
                            .removePrefix("http://"),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "2. Enter this code on your phone:",
                        color = WaveColors.TextSecondary,
                        fontSize = 14.sp
                    )
                    Surface(
                        color = WaveColors.BgElevated,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = activeSession.userCode,
                            color = Color.White,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 3.sp,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                    }
                }

                val bannerBg = when {
                    isApproved -> Color(0xFF163322)
                    isError -> Color(0xFF3A181D)
                    else -> Color(0xFF1A2838)
                }
                Surface(
                    color = bannerBg,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isApproved) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = WaveColors.SuccessGreen
                            )
                        }
                        val mins = remainingSec / 60
                        val secs = remainingSec % 60
                        val countdown = if (!isApproved && !isError && remainingSec > 0) {
                            " (${mins}:${secs.toString().padStart(2, '0')})"
                        } else ""
                        Text(
                            text = statusText + countdown,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvFocusableSurface(
                onClick = { retryKey++ },
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.AccentRed,
                focusedColor = Color.White
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = if (isFocused) WaveColors.BgPrimary else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Get New Code",
                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            TvFocusableSurface(
                onClick = onOpenPhoneQrFallback,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.BgElevated,
                focusedColor = Color.White
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = null,
                        tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Phone QR / Manual Fallback",
                        color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            TvFocusableSurface(
                onClick = onDismiss,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.BgElevated,
                focusedColor = Color.White
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Close",
                        color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
