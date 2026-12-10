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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.wavetv.iptv.NowNextProgram
import com.wavetv.iptv.data.local.AppSettings
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.data.repository.SyncStatus
import com.wavetv.iptv.player.PlayerController
import com.wavetv.iptv.player.PlayerUiState
import com.wavetv.iptv.sports.SportsFixture
import com.wavetv.iptv.ui.components.ChannelCard
import com.wavetv.iptv.ui.components.ChannelContextDialog
import com.wavetv.iptv.ui.components.FixtureCard
import com.wavetv.iptv.ui.components.SharedPlayerSurface
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

@Composable
fun HomeScreen(
    visibleChannels: List<ChannelEntity>,
    favoriteChannels: List<ChannelEntity>,
    recentChannels: List<ChannelEntity>,
    visibleGroups: List<GroupCount>,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    settings: AppSettings,
    syncStatus: SyncStatus,
    playerController: PlayerController,
    playerState: PlayerUiState,
    onWatchChannel: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onHideChannel: (Long) -> Unit,
    onHideGroup: (String) -> Unit,
    onOpenQrSetup: () -> Unit,
    onOpenSettings: () -> Unit,
    onTrySampleStreams: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    rowStates: MutableMap<String, LazyListState> = remember { mutableMapOf() },
    pendingFocusTarget: Pair<String, Long>? = null,
    onFocusRestored: () -> Unit = {},
    topPicks: List<com.wavetv.iptv.recommendation.RecommendedPick> = emptyList(),
    featuredFixtures: List<SportsFixture> = emptyList(),
    onSelectFixture: (SportsFixture) -> Unit = {},
    onOpenSportsHub: () -> Unit = {},
    onWatchChannelFromRow: (String, ChannelEntity) -> Unit = { _, ch -> onWatchChannel(ch) },
    onResumeFullscreen: () -> Unit = {},
    onStopBackgroundStream: () -> Unit = {},
    needsCuratedAccountLogin: Boolean = false,
    onOpenCuratedAccountDialog: () -> Unit = {}
) {
    var contextChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var hasClaimedInitialHeroFocus by remember { mutableStateOf(false) }

    if (visibleChannels.isEmpty()) {
        if (syncStatus.isSyncing) {
            HomeInitialSyncCard(syncStatus = syncStatus)
        } else {
            HomeEmptyOnboarding(
                onOpenQrSetup = onOpenQrSetup,
                onOpenSettings = onOpenSettings,
                onTrySampleStreams = onTrySampleStreams
            )
        }
        return
    }

    val resumeLastChannel = remember(settings.lastPlayedChannelId, visibleChannels, recentChannels) {
        settings.lastPlayedChannelId?.let { id -> visibleChannels.firstOrNull { it.id == id } }
            ?: recentChannels.firstOrNull()
    }
    val smartTopHero = if (playerState.currentChannel == null) {
        topPicks.firstOrNull { it.score >= 12.0 }
    } else {
        null
    }
    val rawHero = playerState.currentChannel?.let { cur ->
        visibleChannels.firstOrNull { it.id == cur.id }
    } ?: smartTopHero?.channel
        ?: resumeLastChannel
        ?: favoriteChannels.firstOrNull()
        ?: visibleChannels.first()

    val activeHeroPick = if (playerState.currentChannel == null) {
        topPicks.firstOrNull { it.channel.id == rawHero.id }
    } else {
        null
    }
    val heroNowNext = nowNextByTvgId[rawHero.tvgId]
        ?: activeHeroPick?.program?.let { NowNextProgram(now = it, next = null) }
    val heroShow = heroNowNext?.now

    val channelsByGroup = remember(visibleChannels, visibleGroups) {
        val targetGroups = visibleGroups.filter { it.count >= 5 }.ifEmpty { visibleGroups }.take(6)
        val targetTitles = targetGroups.map { it.groupTitle }.toSet()
        val map = LinkedHashMap<String, MutableList<ChannelEntity>>(targetGroups.size)
        for (gc in targetGroups) {
            map[gc.groupTitle] = ArrayList(15)
        }
        for (ch in visibleChannels) {
            if (ch.groupTitle in targetTitles) {
                val bucket = map[ch.groupTitle] ?: continue
                if (bucket.size < 15) {
                    bucket.add(ch)
                }
            }
            if (map.values.all { it.size >= 15 }) break
        }
        map.entries.mapNotNull { (k, v) -> if (v.isNotEmpty()) k to v else null }
    }

    val orderedRowKeys = remember(
        needsCuratedAccountLogin,
        featuredFixtures.isNotEmpty(),
        topPicks.isNotEmpty(),
        recentChannels.isNotEmpty(),
        favoriteChannels.isNotEmpty(),
        channelsByGroup
    ) {
        buildList {
            if (needsCuratedAccountLogin) add("account_required_banner")
            add("hero_banner")
            if (featuredFixtures.isNotEmpty()) add("row_live_games")
            if (topPicks.isNotEmpty()) add("row_top_picks")
            if (recentChannels.isNotEmpty()) add("row_recents")
            if (favoriteChannels.isNotEmpty()) add("row_favorites")
            channelsByGroup.forEach { add("group_${it.first}") }
        }
    }

    LaunchedEffect(pendingFocusTarget, orderedRowKeys) {
        val target = pendingFocusTarget ?: return@LaunchedEffect
        hasClaimedInitialHeroFocus = true
        val rowIndex = orderedRowKeys.indexOf(target.first)
        if (rowIndex < 0) {
            onFocusRestored()
            return@LaunchedEffect
        }
        delay(32L)
        val visibleRows = listState.layoutInfo.visibleItemsInfo.map { it.index }
        if (visibleRows.isEmpty() || rowIndex !in visibleRows) {
            listState.scrollToItem(rowIndex)
        }
    }

    val layout = LocalWaveLayout.current
    val hPad = layout.horizontalPadding
    val compactPortrait = layout.isCompactPortrait
    val hasBackgroundStream = playerState.hasActiveLiveStream && !compactPortrait
    val isHeroPlayingInBg = playerState.hasActiveLiveStream && playerState.currentChannel?.id == rawHero.id

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(if (hasBackgroundStream) Color.Transparent else WaveColors.BgPrimary),
        contentPadding = PaddingValues(bottom = if (compactPortrait) 18.dp else 36.dp),
        verticalArrangement = Arrangement.spacedBy(if (compactPortrait) 14.dp else 16.dp)
    ) {
        if (needsCuratedAccountLogin) {
            item(key = "account_required_banner") {
                CuratedLoginRequiredBanner(
                    onEnterLogin = onOpenCuratedAccountDialog,
                    onOpenQrSetup = onOpenQrSetup
                )
            }
        }

        // Hero Live Banner
        item(key = "hero_banner") {
            val heroCardBg = if (hasBackgroundStream) WaveColors.BgElevated.copy(alpha = 0.72f) else WaveColors.BgElevated
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = hPad, vertical = 4.dp)
                    .height(if (compactPortrait) 196.dp else 240.dp)
                    .clip(RoundedCornerShape(if (compactPortrait) 14.dp else 18.dp))
                    .background(heroCardBg)
            ) {
                // Right 62% stage: transparent window onto the full-bleed background stream when active,
                // or radial emblem stage when idle (never mounts a second SurfaceView).
                if (!compactPortrait) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxWidth(0.62f)
                            .fillMaxHeight()
                            .background(if (isHeroPlayingInBg && hasBackgroundStream) Color.Transparent else Color(0xFF0A0A0C))
                    ) {
                        if (!isHeroPlayingInBg) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.radialGradient(
                                            colors = listOf(Color(0xFF2B1C22), Color(0xFF121216))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                ChannelLogoBox(
                                    channelName = rawHero.name,
                                    logoUrl = rawHero.logoUrl,
                                    size = 88.dp,
                                    cornerRadius = 18.dp
                                )
                            }
                        }
                    }

                    // YouTube TV horizontal gradient scrim
                    val scrimColor = if (hasBackgroundStream) Color(0xD9121216) else WaveColors.BgElevated
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    0.0f to scrimColor,
                                    0.44f to scrimColor.copy(alpha = 0.94f),
                                    0.70f to scrimColor.copy(alpha = 0.35f),
                                    1.0f to Color.Transparent
                                )
                            )
                    )
                }

                // Hero text & controls
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(if (compactPortrait) 1f else 0.58f)
                        .padding(
                            horizontal = if (compactPortrait) 16.dp else 24.dp,
                            vertical = if (compactPortrait) 12.dp else 14.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ChannelLogoBox(
                            channelName = rawHero.name,
                            logoUrl = rawHero.logoUrl,
                            size = 28.dp,
                            cornerRadius = 6.dp
                        )
                        LiveBadgePill()
                        if (activeHeroPick != null) {
                            ContextBadgePill(
                                text = activeHeroPick.badgeText,
                                alpha = 0.25f,
                                textColor = WaveColors.TextPrimary,
                                fontSize = 11.sp
                            )
                        }
                        Text(
                            text = "${rawHero.channelNumber} • ${rawHero.name}",
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Text(
                        text = heroShow?.title ?: rawHero.name,
                        color = WaveColors.TextPrimary,
                        fontSize = if (compactPortrait) 18.sp else 22.sp,
                        lineHeight = if (compactPortrait) 22.sp else 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (heroShow != null) {
                        Text(
                            text = "${EpgTimeUtils.formatTimeRange(heroShow.startTimeMs, heroShow.endTimeMs)} • ${EpgTimeUtils.formatRemaining(heroShow.endTimeMs, nowMs)}",
                            color = WaveColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                        val progress = EpgTimeUtils.progressFraction(heroShow.startTimeMs, heroShow.endTimeMs, nowMs)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(alpha = 0.16f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progress)
                                    .fillMaxHeight()
                                    .background(WaveColors.AccentRed)
                            )
                        }
                        if (heroShow.description.isNotBlank() && !compactPortrait) {
                            Text(
                                text = heroShow.description,
                                color = WaveColors.TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = "${rawHero.groupTitle} • Live Stream Ready",
                            color = WaveColors.TextSecondary,
                            fontSize = 14.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val heroFocusRequester = remember { FocusRequester() }
                        val shouldFocusHero = pendingFocusTarget?.first == "hero_banner"
                        LaunchedEffect(shouldFocusHero) {
                            if (shouldFocusHero) {
                                delay(65L)
                                runCatching { heroFocusRequester.requestFocus() }
                                onFocusRestored()
                            }
                        }
                        // Initial screen entry only: land focus on the hero once without stealing focus when scrolling back up
                        val latestPendingFocus by rememberUpdatedState(pendingFocusTarget)
                        LaunchedEffect(Unit) {
                            if (!hasClaimedInitialHeroFocus && latestPendingFocus == null) {
                                hasClaimedInitialHeroFocus = true
                                delay(120L)
                                if (latestPendingFocus == null) {
                                    runCatching { heroFocusRequester.requestFocus() }
                                }
                            }
                        }
                        TvFocusableSurface(
                            onClick = {
                                if (isHeroPlayingInBg) {
                                    onResumeFullscreen()
                                } else {
                                    onWatchChannelFromRow("hero_banner", rawHero)
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            normalColor = Color(0xFFE6E6E6),
                            focusedColor = Color.White,
                            focusScale = 1.05f,
                            modifier = Modifier.focusRequester(heroFocusRequester)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 34.dp)
                                    .padding(horizontal = 18.dp, vertical = 7.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHeroPlayingInBg) Icons.Rounded.Fullscreen else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = WaveColors.BgPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = when {
                                        isHeroPlayingInBg -> "Fullscreen"
                                        rawHero.id == settings.lastPlayedChannelId -> "Continue Live"
                                        else -> "Watch Live"
                                    },
                                    color = WaveColors.BgPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }

                        if (!hasBackgroundStream && !compactPortrait && resumeLastChannel != null && resumeLastChannel.id != rawHero.id) {
                            TvFocusableSurface(
                                onClick = { onWatchChannelFromRow("hero_banner", resumeLastChannel) },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color.White,
                                focusScale = 1.05f
                            ) { isFocused ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .heightIn(min = 34.dp)
                                        .padding(horizontal = 16.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = if (isFocused) WaveColors.BgPrimary else WaveColors.AccentRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Continue: ${resumeLastChannel.name}",
                                        color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.width(150.dp)
                                    )
                                }
                            }
                        }

                        TvFocusableSurface(
                            onClick = { onToggleFavorite(rawHero) },
                            shape = RoundedCornerShape(999.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color.White,
                            focusScale = 1.05f
                        ) { isFocused ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 34.dp)
                                    .padding(horizontal = 18.dp, vertical = 7.dp)
                            ) {
                                Icon(
                                    imageVector = if (rawHero.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    contentDescription = null,
                                    tint = when {
                                        rawHero.isFavorite -> WaveColors.AccentRed
                                        isFocused -> WaveColors.BgPrimary
                                        else -> WaveColors.TextPrimary
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (rawHero.isFavorite) "Favorited" else "Favorite",
                                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }

                        if (hasBackgroundStream) {
                            TvFocusableSurface(
                                onClick = onStopBackgroundStream,
                                shape = RoundedCornerShape(999.dp),
                                normalColor = Color(0xFF3B171C),
                                focusedColor = Color.White,
                                focusScale = 1.05f
                            ) { isFocused ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .heightIn(min = 34.dp)
                                        .padding(horizontal = 16.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop Stream",
                                        tint = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = "Stop",
                                        color = if (isFocused) WaveColors.BgPrimary else Color(0xFFFFB3B8),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (featuredFixtures.isNotEmpty()) {
            item(key = "row_live_games") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = hPad),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Live & Today's Games",
                            color = WaveColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        TvFocusableSurface(
                            onClick = onOpenSportsHub,
                            shape = RoundedCornerShape(999.dp),
                            normalColor = Color(0xFF1F6FEB).copy(alpha = 0.25f),
                            focusedColor = Color.White,
                            focusScale = 1.05f
                        ) { isFocused ->
                            Text(
                                text = "All Sports →",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = hPad),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(featuredFixtures, key = { "home_fx_${it.id}" }) { fx ->
                            FixtureCard(
                                fixture = fx,
                                onClick = { onSelectFixture(fx) }
                            )
                        }
                    }
                }
            }
        }

        if (topPicks.isNotEmpty()) {
            item(key = "row_top_picks") {
                val topPicksRowState = remember { rowStates.getOrPut("row_top_picks") { LazyListState() } }
                val contextSubtitle = remember(nowMs / 300_000L) {
                    com.wavetv.iptv.recommendation.HomeRecommendationEngine.buildContextSubtitle(nowMs)
                }
                val topPickChannels = remember(topPicks) { topPicks.map { it.channel } }
                val badgeById = remember(topPicks) {
                    topPicks.associate { it.channel.id to it.badgeText }
                }
                val reasonById = remember(topPicks) {
                    topPicks.associate { it.channel.id to it.reasonText }
                }
                val effectiveTopPickNowNext = remember(nowNextByTvgId, topPicks) {
                    buildMap {
                        putAll(nowNextByTvgId)
                        for (pick in topPicks) {
                            val tvg = pick.channel.tvgId
                            val prog = pick.program
                            if (tvg.isNotBlank() && prog != null && !containsKey(tvg)) {
                                put(tvg, NowNextProgram(now = prog, next = null))
                            }
                        }
                    }
                }
                ChannelCarouselRow(
                    rowKey = "row_top_picks",
                    title = "Top Picks for You",
                    subtitle = contextSubtitle,
                    channels = topPickChannels,
                    rowListState = topPicksRowState,
                    targetFocusChannelId = if (pendingFocusTarget?.first == "row_top_picks") pendingFocusTarget.second else null,
                    onFocusRestored = onFocusRestored,
                    nowNextByTvgId = effectiveTopPickNowNext,
                    nowMs = nowMs,
                    badgeOverridesByChannelId = badgeById,
                    reasonOverridesByChannelId = reasonById,
                    onWatchChannel = { onWatchChannelFromRow("row_top_picks", it) },
                    onLongClickChannel = { contextChannel = it }
                )
            }
        }

        if (recentChannels.isNotEmpty()) {
            item(key = "row_recents") {
                val recentsRowState = remember { rowStates.getOrPut("row_recents") { LazyListState() } }
                ChannelCarouselRow(
                    rowKey = "row_recents",
                    title = "Recently Watched",
                    channels = recentChannels,
                    rowListState = recentsRowState,
                    targetFocusChannelId = if (pendingFocusTarget?.first == "row_recents") pendingFocusTarget.second else null,
                    onFocusRestored = onFocusRestored,
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    onWatchChannel = { onWatchChannelFromRow("row_recents", it) },
                    onLongClickChannel = { contextChannel = it }
                )
            }
        }

        if (favoriteChannels.isNotEmpty()) {
            item(key = "row_favorites") {
                val favRowState = remember { rowStates.getOrPut("row_favorites") { LazyListState() } }
                ChannelCarouselRow(
                    rowKey = "row_favorites",
                    title = "Favorites",
                    channels = favoriteChannels,
                    rowListState = favRowState,
                    targetFocusChannelId = if (pendingFocusTarget?.first == "row_favorites") pendingFocusTarget.second else null,
                    onFocusRestored = onFocusRestored,
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    onWatchChannel = { onWatchChannelFromRow("row_favorites", it) },
                    onLongClickChannel = { contextChannel = it }
                )
            }
        }

        items(channelsByGroup, key = { "group_${it.first}" }) { (groupTitle, list) ->
            val gKey = "group_$groupTitle"
            val groupRowState = remember(gKey) { rowStates.getOrPut(gKey) { LazyListState() } }
            ChannelCarouselRow(
                rowKey = gKey,
                title = groupTitle,
                channels = list,
                rowListState = groupRowState,
                targetFocusChannelId = if (pendingFocusTarget?.first == gKey) pendingFocusTarget.second else null,
                onFocusRestored = onFocusRestored,
                nowNextByTvgId = nowNextByTvgId,
                nowMs = nowMs,
                onWatchChannel = { onWatchChannelFromRow(gKey, it) },
                onLongClickChannel = { contextChannel = it }
            )
        }
    }

    contextChannel?.let { ch ->
        ChannelContextDialog(
            channel = ch,
            onWatchFullscreen = { onWatchChannel(ch) },
            onToggleFavorite = { onToggleFavorite(ch) },
            onHideChannel = { onHideChannel(ch.id) },
            onHideGroup = { onHideGroup(ch.groupTitle) },
            onDismiss = { contextChannel = null }
        )
    }
}

@Composable
private fun ContextBadgePill(
    text: String,
    alpha: Float,
    textColor: Color,
    fontSize: androidx.compose.ui.unit.TextUnit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF1F6FEB).copy(alpha = alpha))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ChannelCarouselRow(
    rowKey: String,
    title: String,
    subtitle: String? = null,
    channels: List<ChannelEntity>,
    rowListState: LazyListState,
    targetFocusChannelId: Long?,
    onFocusRestored: () -> Unit,
    nowNextByTvgId: Map<String, NowNextProgram>,
    nowMs: Long,
    badgeOverridesByChannelId: Map<Long, String> = emptyMap(),
    reasonOverridesByChannelId: Map<Long, String> = emptyMap(),
    onWatchChannel: (ChannelEntity) -> Unit,
    onLongClickChannel: (ChannelEntity) -> Unit
) {
    LaunchedEffect(targetFocusChannelId, channels) {
        val targetId = targetFocusChannelId ?: return@LaunchedEffect
        if (channels.isEmpty()) return@LaunchedEffect
        val idx = channels.indexOfFirst { it.id == targetId }
        if (idx < 0) {
            onFocusRestored()
            return@LaunchedEffect
        }
        delay(32L)
        val visibleIndices = rowListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (visibleIndices.isEmpty() || idx !in visibleIndices) {
            rowListState.scrollToItem((idx - 1).coerceAtLeast(0))
        }
    }

    val layout = LocalWaveLayout.current
    val hPad = layout.horizontalPadding
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = hPad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = WaveColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            if (!subtitle.isNullOrBlank() && !layout.isCompactPortrait) {
                ContextBadgePill(
                    text = subtitle,
                    alpha = 0.22f,
                    textColor = WaveColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }
        LazyRow(
            state = rowListState,
            contentPadding = PaddingValues(horizontal = hPad),
            horizontalArrangement = Arrangement.spacedBy(if (layout.isCompactWidth) 12.dp else 16.dp)
        ) {
            items(channels, key = { "${rowKey}_${it.id}" }) { channel ->
                val cardFocusRequester = remember { FocusRequester() }
                val shouldFocusThis = targetFocusChannelId == channel.id
                LaunchedEffect(shouldFocusThis) {
                    if (shouldFocusThis) {
                        delay(65L)
                        runCatching { cardFocusRequester.requestFocus() }
                        onFocusRestored()
                    }
                }
                ChannelCard(
                    channel = channel,
                    nowNext = nowNextByTvgId[channel.tvgId],
                    nowMs = nowMs,
                    onClick = { onWatchChannel(channel) },
                    onLongClick = { onLongClickChannel(channel) },
                    badgeText = badgeOverridesByChannelId[channel.id],
                    reasonText = reasonOverridesByChannelId[channel.id],
                    modifier = Modifier.focusRequester(cardFocusRequester)
                )
            }
        }
    }
}

@Composable
private fun HomeEmptyOnboarding(
    onOpenQrSetup: () -> Unit,
    onOpenSettings: () -> Unit,
    onTrySampleStreams: () -> Unit
) {
    val compact = LocalWaveLayout.current.isCompactWidth
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveColors.BgPrimary)
            .padding(horizontal = if (compact) 16.dp else 56.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(if (compact) 1f else 0.84f)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF1D1D22), WaveColors.BgElevated)
                    )
                )
                .padding(if (compact) 20.dp else 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(WaveColors.AccentRed),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Column {
                    Text(
                        text = "Welcome to WaveTV",
                        color = WaveColors.TextPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "YouTube TV clarity with TiviMate live guide & fast channel zapping",
                        color = WaveColors.TextSecondary,
                        fontSize = 15.sp
                    )
                }
            }

            Text(
                text = "Add your M3U / M3U8 playlist and optional XMLTV guide in seconds by scanning a QR code with your phone — no typing URLs on the TV remote.",
                color = WaveColors.TextSecondary,
                fontSize = 15.sp,
                lineHeight = 22.sp
            )

            Spacer(modifier = Modifier.height(6.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    TvFocusableSurface(
                        onClick = onOpenQrSetup,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = Color(0xFFE6E6E6),
                        focusedColor = Color.White,
                        focusScale = 1.05f
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = WaveColors.BgPrimary
                            )
                            Text(
                                text = "Setup via Phone QR Code",
                                color = WaveColors.BgPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                item {
                    TvFocusableSurface(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        focusScale = 1.05f
                    ) { isFocused ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddLink,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary
                            )
                            Text(
                                text = "Add Playlist Manually",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                item {
                    TvFocusableSurface(
                        onClick = onTrySampleStreams,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        focusScale = 1.05f
                    ) { isFocused ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.AccentRed
                            )
                            Text(
                                text = "Try Free Sample Streams",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeInitialSyncCard(syncStatus: SyncStatus) {
    val compact = LocalWaveLayout.current.isCompactWidth
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveColors.BgPrimary)
            .padding(horizontal = if (compact) 16.dp else 56.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(if (compact) 1f else 0.75f)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF1D1D22), WaveColors.BgElevated)
                    )
                )
                .padding(if (compact) 20.dp else 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                CircularProgressIndicator(
                    color = WaveColors.AccentRed,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(34.dp)
                )
                Column {
                    Text(
                        text = "Loading Your Live TV Lineup...",
                        color = WaveColors.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = syncStatus.message.ifBlank { "Downloading playlist & TV guide..." },
                        color = WaveColors.TextSecondary,
                        fontSize = 15.sp
                    )
                }
            }
            Text(
                text = "Your channels will appear automatically as soon as the playlist import completes.",
                color = WaveColors.TextMuted,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun CuratedLoginRequiredBanner(
    onEnterLogin: () -> Unit,
    onOpenQrSetup: () -> Unit
) {
    val layout = LocalWaveLayout.current
    if (layout.isCompactPortrait) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = layout.horizontalPadding)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF231B12))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.VpnKey,
                    contentDescription = null,
                    tint = Color(0xFFFFB74D),
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "IPTV Login Required to Stream",
                        color = WaveColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Enter your personal username & password to watch Live TV.",
                        color = WaveColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvFocusableSurface(
                    onClick = onEnterLogin,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.AccentRed,
                    focusedColor = Color.White,
                    focusScale = 1.04f
                ) { isFocused ->
                    Text(
                        text = "Enter Login",
                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                TvFocusableSurface(
                    onClick = onOpenQrSetup,
                    shape = RoundedCornerShape(999.dp),
                    normalColor = WaveColors.BgCard,
                    focusedColor = Color.White,
                    focusScale = 1.04f
                ) { isFocused ->
                    Text(
                        text = "LAN Setup",
                        color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = layout.horizontalPadding)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF231B12))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.VpnKey,
            contentDescription = null,
            tint = Color(0xFFFFB74D),
            modifier = Modifier.size(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "IPTV Login Required to Stream",
                color = WaveColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Enter your IPTV provider host, username & password to start streaming.",
                color = WaveColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TvFocusableSurface(
            onClick = onEnterLogin,
            shape = RoundedCornerShape(999.dp),
            normalColor = WaveColors.AccentRed,
            focusedColor = Color.White,
            focusScale = 1.04f
        ) { isFocused ->
            Text(
                text = "Enter Login",
                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }
        TvFocusableSurface(
            onClick = onOpenQrSetup,
            shape = RoundedCornerShape(999.dp),
            normalColor = WaveColors.BgCard,
            focusedColor = Color.White,
            focusScale = 1.04f
        ) { isFocused ->
            Text(
                text = "Phone QR",
                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
            )
        }
    }
}
