package com.wavetv.iptv.ui.components

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.layout.widthIn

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun RecordDurationDialog(
    channel: ChannelEntity,
    programTitle: String,
    currentShowEndMs: Long?,
    nowMs: Long,
    isDriveConnected: Boolean,
    driveEmail: String,
    onSelectDurationMinutes: (Int) -> Unit,
    onOpenQrSetup: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 460.dp)
        ) {
            DialogInitialFocus()
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (isDriveConnected) Icons.Rounded.FiberManualRecord else Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = WaveColors.AccentRed,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = if (isDriveConnected) (if (driveEmail.startsWith("Home Server DVR")) "Record on Home DVR" else "Record to Google Drive") else "Recording Not Set Up",
                            color = WaveColors.TextPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = if (isDriveConnected) {
                                "${channel.name} • $programTitle"
                            } else {
                                "Link Google Drive first so recordings stream straight to Drive"
                            },
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (!isDriveConnected) {
                    Spacer(modifier = Modifier.height(6.dp))
                    TvFocusableSurface(
                        onClick = {
                            onDismiss()
                            onOpenQrSetup()
                        },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.AccentRed,
                        focusedColor = Color.White,
                        modifier = Modifier.fillMaxWidth()
                    ) { isFocused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Open Phone QR Setup",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (driveEmail.startsWith("Home Server DVR")) "Destination: $driveEmail" else "Destination: ${driveEmail.ifBlank { "Google Drive" }} / WaveTV Recordings",
                        color = WaveColors.TextMuted,
                        fontSize = 12.sp
                    )

                    val endOfShowMin = if (currentShowEndMs != null && currentShowEndMs > nowMs) {
                        (((currentShowEndMs - nowMs) / 60_000L).toInt() + 2).coerceIn(5, 240)
                    } else {
                        null
                    }

                    val durations = buildList {
                        if (endOfShowMin != null) {
                            add(endOfShowMin to "Until End of Show (+2m pad, ~${endOfShowMin}m)")
                        }
                        add(30 to "30 Minutes")
                        add(60 to "1 Hour")
                        add(120 to "2 Hours")
                        add(180 to "3 Hours")
                        add(240 to "Manual (Stop Anytime — 4h max)")
                    }

                    durations.forEach { (mins, label) ->
                        TvFocusableSurface(
                            onClick = {
                                onSelectDurationMinutes(mins)
                                onDismiss()
                            },
                            shape = RoundedCornerShape(10.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color.White,
                            modifier = Modifier.fillMaxWidth()
                        ) { isFocused ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FiberManualRecord,
                                    contentDescription = null,
                                    tint = WaveColors.AccentRed,
                                    modifier = Modifier.size(14.dp)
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
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Cancel",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FutureProgramDialog(
    channel: ChannelEntity,
    program: EpgProgramEntity,
    isAlreadyScheduled: Boolean,
    isDriveConnected: Boolean,
    onScheduleRecording: () -> Unit,
    onCancelSchedule: () -> Unit,
    onWatchChannelNow: () -> Unit,
    onOpenQrSetup: () -> Unit,
    onDismiss: () -> Unit,
    isHomeDvr: Boolean = false
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 470.dp)
        ) {
            DialogInitialFocus()
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = program.title,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${channel.name}  •  ${EpgTimeUtils.formatTimeRange(program.startTimeMs, program.endTimeMs)}",
                    color = WaveColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (program.description.isNotBlank()) {
                    Text(
                        text = program.description,
                        color = WaveColors.TextSecondary,
                        fontSize = 13.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isAlreadyScheduled) {
                    TvFocusableSurface(
                        onClick = {
                            onCancelSchedule()
                            onDismiss()
                        },
                        shape = RoundedCornerShape(10.dp),
                        normalColor = Color(0xFF47161D),
                        focusedColor = Color.White,
                        modifier = Modifier.fillMaxWidth()
                    ) { isFocused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94)
                            )
                            Text(
                                text = "Cancel Scheduled Recording",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else if (isDriveConnected) {
                    TvFocusableSurface(
                        onClick = {
                            onScheduleRecording()
                            onDismiss()
                        },
                        shape = RoundedCornerShape(10.dp),
                        normalColor = WaveColors.AccentRed,
                        focusedColor = Color.White,
                        modifier = Modifier.fillMaxWidth()
                    ) { isFocused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FiberManualRecord,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else Color.White
                            )
                            Text(
                                text = if (isHomeDvr) "Schedule on Home DVR (+2m pad)" else "Schedule Recording to Google Drive (+2m pad)",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else {
                    TvFocusableSurface(
                        onClick = {
                            onDismiss()
                            onOpenQrSetup()
                        },
                        shape = RoundedCornerShape(10.dp),
                        normalColor = WaveColors.AccentRed,
                        focusedColor = Color.White,
                        modifier = Modifier.fillMaxWidth()
                    ) { isFocused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else Color.White
                            )
                            Text(
                                text = "Link Google Drive to Schedule DVR",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                TvFocusableSurface(
                    onClick = {
                        onDismiss()
                        onWatchChannelNow()
                    },
                    shape = RoundedCornerShape(10.dp),
                    normalColor = WaveColors.BgCard,
                    focusedColor = Color.White,
                    modifier = Modifier.fillMaxWidth()
                ) { isFocused ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary
                        )
                        Text(
                            text = "Watch ${channel.name} Live Now",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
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
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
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
}


/** Moves D-pad focus onto the first button when a dialog opens so OK works immediately. */
@Composable
internal fun DialogInitialFocus() {
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(80L)
        runCatching { focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Next) }
    }
}
