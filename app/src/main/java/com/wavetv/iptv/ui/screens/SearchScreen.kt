package com.wavetv.iptv.ui.screens

import androidx.compose.runtime.remember

import androidx.compose.runtime.LaunchedEffect

import androidx.compose.ui.focus.focusRequester

import androidx.compose.ui.focus.FocusRequester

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.SearchUiState
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.ui.components.ChannelCard
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun SearchScreen(
    searchState: SearchUiState,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    onQueryChange: (String) -> Unit,
    onWatchChannel: (ChannelEntity) -> Unit,
    onWatchChannelById: (Long) -> Unit,
    onBack: () -> Unit,
    hasBackgroundStream: Boolean = false
) {
    val focusManager = LocalFocusManager.current
    val layout = LocalWaveLayout.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (hasBackgroundStream) Color.Transparent else WaveColors.BgPrimary)
            .padding(
                horizontal = layout.horizontalPadding,
                vertical = if (layout.isCompactWidth) 12.dp else 18.dp
            ),
        verticalArrangement = Arrangement.spacedBy(if (layout.isCompactWidth) 12.dp else 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (layout.isCompactWidth) 8.dp else 14.dp)
        ) {
            TvFocusableSurface(
                onClick = onBack,
                shape = RoundedCornerShape(999.dp),
                normalColor = WaveColors.BgCard,
                focusedColor = Color.White
            ) { isFocused ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(
                        horizontal = if (layout.isCompactWidth) 12.dp else 16.dp,
                        vertical = 11.dp
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    if (!layout.isCompactWidth) {
                        Text(
                            text = "Back",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            val searchFieldFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(120L)
                runCatching { searchFieldFocus.requestFocus() }
            }
            OutlinedTextField(
                value = searchState.query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = "Search channels, groups, or live TV shows...",
                        color = WaveColors.TextMuted
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = WaveColors.TextSecondary
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.White,
                    unfocusedBorderColor = WaveColors.BorderSubtle,
                    focusedTextColor = WaveColors.TextPrimary,
                    unfocusedTextColor = WaveColors.TextPrimary,
                    focusedContainerColor = WaveColors.BgElevated,
                    unfocusedContainerColor = WaveColors.BgElevated
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFieldFocus)
            )

            if (searchState.query.isNotEmpty()) {
                TvFocusableSurface(
                    onClick = { onQueryChange("") },
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.BgCard,
                    focusedColor = Color.White
                ) { isFocused ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear",
                            tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Clear",
                            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        if (searchState.query.isBlank()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Type a channel name (e.g. ESPN, News, Sports) or show title to search.",
                    color = WaveColors.TextSecondary,
                    fontSize = 16.sp
                )
            }
            return@Column
        }

        if (searchState.channels.isEmpty() && searchState.programs.isEmpty() && !searchState.isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No channels or programs matched \"${searchState.query}\"",
                    color = WaveColors.TextSecondary,
                    fontSize = 16.sp
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            if (searchState.channels.isNotEmpty()) {
                item(key = "hdr_channels") {
                    Text(
                        text = "Live Channels (${searchState.channels.size})",
                        color = WaveColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                item(key = "row_channels") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(searchState.channels, key = { "sr_${it.id}" }) { ch ->
                            ChannelCard(
                                channel = ch,
                                nowNext = nowNextByTvgId[ch.tvgId],
                                nowMs = nowMs,
                                onClick = { onWatchChannel(ch) }
                            )
                        }
                    }
                }
            }

            if (searchState.programs.isNotEmpty()) {
                item(key = "hdr_programs") {
                    Text(
                        text = "On Now & Upcoming Shows (${searchState.programs.size})",
                        color = WaveColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(searchState.programs, key = { "pr_${it.programId}_${it.channelId}" }) { item ->
                    val isLive = nowMs in item.startTimeMs until item.endTimeMs
                    TvFocusableSurface(
                        onClick = { onWatchChannelById(item.channelId) },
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
                                channelName = item.channelName,
                                logoUrl = item.channelLogoUrl,
                                size = 44.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (isLive) LiveBadgePill()
                                    Text(
                                        text = item.title,
                                        color = if (isFocused) Color.White else WaveColors.TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${item.channelNumber} • ${item.channelName}  •  ${EpgTimeUtils.formatTimeRange(item.startTimeMs, item.endTimeMs)}",
                                    color = WaveColors.TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                                if (item.description.isNotBlank()) {
                                    Text(
                                        text = item.description,
                                        color = WaveColors.TextMuted,
                                        fontSize = 12.sp,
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
