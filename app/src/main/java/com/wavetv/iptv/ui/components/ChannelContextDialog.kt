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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun ChannelContextDialog(
    channel: ChannelEntity,
    isRecordingThisChannel: Boolean = false,
    onWatchFullscreen: () -> Unit,
    onRecordNow: (() -> Unit)? = null,
    onStopRecording: (() -> Unit)? = null,
    onToggleFavorite: () -> Unit,
    onHideChannel: () -> Unit,
    onHideGroup: () -> Unit,
    onDismiss: () -> Unit,
    recordLabel: String = "Record Now"
) {
    var confirmHideGroup by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(60L)
        runCatching { firstFocus.requestFocus() }
    }
    if (confirmHideGroup) {
        ConfirmDialog(
            title = "Hide group?",
            message = "All channels in \"${channel.groupTitle}\" will be hidden from Home and the Guide. You can show them again from Library → Groups.",
            confirmLabel = "Hide Group",
            onConfirm = onHideGroup,
            onDismiss = {
                confirmHideGroup = false
                onDismiss()
            },
            onCancel = {}
        )
        return
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 440.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(bottom = 6.dp)
                ) {
                    ChannelLogoBox(
                        channelName = channel.name,
                        logoUrl = channel.logoUrl,
                        size = 52.dp
                    )
                    Column {
                        Text(
                            text = "${channel.channelNumber} • ${channel.name}",
                            color = WaveColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = channel.groupTitle,
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(WaveColors.BorderSubtle)
                )

                ContextMenuRow(
                    icon = Icons.Rounded.PlayArrow,
                    label = "Watch Fullscreen",
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = {
                        onDismiss()
                        onWatchFullscreen()
                    }
                )
                if (isRecordingThisChannel && onStopRecording != null) {
                    ContextMenuRow(
                        icon = Icons.Rounded.Stop,
                        label = "Stop Recording",
                        tint = WaveColors.AccentRed,
                        onClick = {
                            onDismiss()
                            onStopRecording()
                        }
                    )
                } else if (onRecordNow != null) {
                    ContextMenuRow(
                        icon = Icons.Rounded.FiberManualRecord,
                        label = recordLabel,
                        tint = WaveColors.AccentRed,
                        onClick = {
                            onDismiss()
                            onRecordNow()
                        }
                    )
                }
                ContextMenuRow(
                    icon = if (channel.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    label = if (channel.isFavorite) "Remove from Favorites" else "Add to Favorites",
                    tint = if (channel.isFavorite) WaveColors.AccentRed else WaveColors.TextPrimary,
                    onClick = {
                        onToggleFavorite()
                        onDismiss()
                    }
                )
                ContextMenuRow(
                    icon = Icons.Rounded.VisibilityOff,
                    label = "Hide Channel",
                    onClick = {
                        onHideChannel()
                        onDismiss()
                    }
                )
                ContextMenuRow(
                    icon = Icons.Rounded.Block,
                    label = "Hide Group \"${channel.groupTitle}\"",
                    onClick = { confirmHideGroup = true }
                )

                Spacer(modifier = Modifier.height(4.dp))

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
                            text = "Cancel",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuRow(
    icon: ImageVector,
    label: String,
    tint: Color = WaveColors.TextPrimary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        normalColor = WaveColors.BgCard,
        focusedColor = Color.White,
        modifier = modifier.fillMaxWidth()
    ) { isFocused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isFocused) WaveColors.BgPrimary else tint
            )
            Text(
                text = label,
                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
