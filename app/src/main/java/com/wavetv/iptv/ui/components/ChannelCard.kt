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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun ChannelCard(
    channel: ChannelEntity,
    nowNext: NowNextProgram?,
    nowMs: Long,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    badgeText: String? = null,
    reasonText: String? = null,
    width: Dp = 246.dp,
    modifier: Modifier = Modifier
) {
    val currentShow = nowNext?.now
    val progress = if (currentShow != null) {
        EpgTimeUtils.progressFraction(currentShow.startTimeMs, currentShow.endTimeMs, nowMs)
    } else {
        0f
    }

    TvFocusableSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.width(width),
        shape = RoundedCornerShape(12.dp),
        normalColor = WaveColors.BgElevated,
        focusedColor = WaveColors.BgFocus
    ) { isFocused ->
        Column(modifier = Modifier.fillMaxWidth()) {
            // 16:9 YouTube TV card artwork stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF1F2229), Color(0xFF131316))
                        )
                    )
            ) {
                ChannelLogoBox(
                    channelName = channel.name,
                    logoUrl = channel.logoUrl,
                    size = 56.dp,
                    cornerRadius = 12.dp,
                    modifier = Modifier.align(Alignment.Center)
                )

                // Top-left LIVE + channel number
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!badgeText.isNullOrBlank()) {
                        val isLiveBadge = badgeText.startsWith("LIVE", ignoreCase = true)
                        Surface(
                            color = if (isLiveBadge) WaveColors.AccentRed else Color(0xFF1F6FEB),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = badgeText,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        LiveBadgePill()
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "CH ${channel.channelNumber}",
                            color = WaveColors.TextPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                // Top-right favorite indicator
                if (channel.isFavorite) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = "Favorite",
                        tint = WaveColors.AccentRed,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .size(16.dp)
                    )
                }

                // Bottom EPG progress bar
                if (currentShow != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color.White.copy(alpha = 0.18f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .height(3.dp)
                                .background(WaveColors.AccentRed)
                        )
                    }
                }
            }

            // Metadata footer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = channel.name,
                    color = if (isFocused) Color.White else WaveColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = currentShow?.title ?: channel.groupTitle,
                    color = WaveColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subline = when {
                    !reasonText.isNullOrBlank() && currentShow != null ->
                        "$reasonText • ${EpgTimeUtils.formatRemaining(currentShow.endTimeMs, nowMs)}"
                    !reasonText.isNullOrBlank() -> reasonText
                    currentShow != null -> EpgTimeUtils.formatRemaining(currentShow.endTimeMs, nowMs)
                    else -> null
                }
                if (subline != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subline,
                        color = WaveColors.TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
