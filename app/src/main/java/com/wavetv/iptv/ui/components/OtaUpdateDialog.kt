package com.wavetv.iptv.ui.components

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wavetv.iptv.BuildConfig
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors
import com.wavetv.iptv.update.OtaManifest
import com.wavetv.iptv.update.OtaUpdatePolicy
import com.wavetv.iptv.update.OtaUpdateState
import java.io.File

/**
 * TV remote + Pixel touch friendly Over-The-Air update dialog.
 */
@Composable
fun OtaUpdateDialog(
    otaState: OtaUpdateState,
    onCheckAgain: () -> Unit,
    onStartDownload: (OtaManifest) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallNow: (File) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = {
            if (otaState !is OtaUpdateState.Downloading) {
                onDismiss()
            }
        }
    ) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 540.dp)
        ) {
            DialogInitialFocus()
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (otaState) {
                    OtaUpdateState.Idle,
                    OtaUpdateState.Checking -> {
                        HeaderRow(
                            icon = Icons.Rounded.SystemUpdate,
                            tint = Color(0xFF8CC2FF),
                            title = "Checking for WaveTV Updates..."
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(
                                color = WaveColors.AccentRed,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(26.dp)
                            )
                            Text(
                                text = "Contacting WaveTV update server (${BuildConfig.OTA_TRACK})...",
                                color = WaveColors.TextSecondary,
                                fontSize = 14.sp
                            )
                        }
                        ActionRow(
                            secondaryLabel = "Close",
                            onSecondary = onDismiss,
                            primaryLabel = null,
                            onPrimary = {}
                        )
                    }

                    is OtaUpdateState.UpToDate -> {
                        HeaderRow(
                            icon = Icons.Rounded.CheckCircle,
                            tint = WaveColors.SuccessGreen,
                            title = "WaveTV Is Up to Date"
                        )
                        Text(
                            text = "You are running the latest version: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}, ${BuildConfig.OTA_TRACK}).",
                            color = WaveColors.TextSecondary,
                            fontSize = 14.sp
                        )
                        ActionRow(
                            secondaryLabel = "Check Again",
                            onSecondary = onCheckAgain,
                            primaryLabel = "OK",
                            onPrimary = onDismiss
                        )
                    }

                    is OtaUpdateState.Available -> {
                        val m = otaState.manifest
                        HeaderRow(
                            icon = Icons.Rounded.SystemUpdate,
                            tint = WaveColors.SuccessGreen,
                            title = "WaveTV v${m.versionName} Available"
                        )
                        Text(
                            text = "Installed: v${BuildConfig.VERSION_NAME}  →  New: v${m.versionName} (${OtaUpdatePolicy.formatBytes(m.sizeBytes)})",
                            color = Color(0xFF8CC2FF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (m.releaseNotes.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(WaveColors.BgCard)
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = m.releaseNotes,
                                    color = WaveColors.TextPrimary,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp
                                )
                            }
                        }
                        Text(
                            text = "Your saved IPTV login, favorites, and settings stay intact after updating.",
                            color = WaveColors.TextSecondary,
                            fontSize = 12.sp
                        )
                        ActionRow(
                            secondaryLabel = "Later",
                            onSecondary = onDismiss,
                            primaryLabel = "Download & Install",
                            onPrimary = { onStartDownload(m) }
                        )
                    }

                    is OtaUpdateState.Downloading -> {
                        val m = otaState.manifest
                        val total = otaState.totalBytes.coerceAtLeast(1L)
                        val progress = (otaState.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        val pct = (progress * 100f).toInt()
                        HeaderRow(
                            icon = Icons.Rounded.SystemUpdate,
                            tint = Color(0xFF8CC2FF),
                            title = "Downloading WaveTV v${m.versionName}..."
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            color = WaveColors.AccentRed,
                            trackColor = WaveColors.BgCard,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                        Text(
                            text = "${OtaUpdatePolicy.formatBytes(otaState.downloadedBytes)} / ${OtaUpdatePolicy.formatBytes(otaState.totalBytes)} ($pct%)",
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        ActionRow(
                            secondaryLabel = "Cancel",
                            onSecondary = onCancelDownload,
                            primaryLabel = null,
                            onPrimary = {}
                        )
                    }

                    is OtaUpdateState.ReadyToInstall -> {
                        val m = otaState.manifest
                        HeaderRow(
                            icon = Icons.Rounded.CheckCircle,
                            tint = WaveColors.SuccessGreen,
                            title = "WaveTV v${m.versionName} Ready to Install"
                        )
                        Text(
                            text = "SHA-256 verified (${OtaUpdatePolicy.formatBytes(m.sizeBytes)}). Your saved IPTV username, password, favorites, and settings will be preserved.",
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                        if (otaState.needsUnknownSourcesPermission) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF282012))
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = "First-time setup: Tap \"Allow & Install\" to enable \"Install unknown apps\" for WaveTV (on Fire TV: Settings → My Fire TV → Developer Options → Install unknown apps → WaveTV).",
                                    color = Color(0xFFFFD584),
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                        ActionRow(
                            secondaryLabel = "Later",
                            onSecondary = onDismiss,
                            primaryLabel = if (otaState.needsUnknownSourcesPermission) {
                                "Allow & Install"
                            } else {
                                "Install Now"
                            },
                            onPrimary = { onInstallNow(otaState.apkFile) }
                        )
                    }

                    is OtaUpdateState.Error -> {
                        HeaderRow(
                            icon = Icons.Rounded.ErrorOutline,
                            tint = Color(0xFFFF8C94),
                            title = "Update Failed"
                        )
                        Text(
                            text = otaState.message,
                            color = WaveColors.TextSecondary,
                            fontSize = 14.sp
                        )
                        val m = otaState.manifest
                        ActionRow(
                            secondaryLabel = "Close",
                            onSecondary = onDismiss,
                            primaryLabel = "Try Again",
                            onPrimary = {
                                if (m != null) onStartDownload(m) else onCheckAgain()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(26.dp)
        )
        Text(
            text = title,
            color = WaveColors.TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun ActionRow(
    secondaryLabel: String,
    onSecondary: () -> Unit,
    primaryLabel: String?,
    onPrimary: () -> Unit
) {
    Spacer(modifier = Modifier.height(4.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TvFocusableSurface(
            onClick = onSecondary,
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
                    text = secondaryLabel,
                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (primaryLabel != null) {
            TvFocusableSurface(
                onClick = onPrimary,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.AccentRed,
                focusedColor = Color.White,
                modifier = Modifier.weight(1.3f)
            ) { isFocused ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = primaryLabel,
                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
