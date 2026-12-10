package com.wavetv.iptv.ui.components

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsMotorsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.sports.FixtureStatus
import com.wavetv.iptv.sports.SportsChannelMatcher
import com.wavetv.iptv.sports.SportsFixture
import com.wavetv.iptv.sports.SportsLeague
import com.wavetv.iptv.ui.theme.ChannelLogoBox
import com.wavetv.iptv.ui.theme.LiveBadgePill
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val kickoffTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val kickoffDayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/**
 * Friendly kickoff label: "Today 5:30 PM", "Tomorrow 1:00 PM", "Yesterday 7:00 PM"
 * or "Sat, Dec 6 · 10:00 AM".
 */
internal fun formatFriendlyKickoff(
    startMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    val start = Instant.ofEpochMilli(startMs).atZone(zoneId)
    val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val day: LocalDate = start.toLocalDate()
    val time = start.format(kickoffTimeFormatter)
    return when (day) {
        today -> "Today $time"
        today.plusDays(1) -> "Tomorrow $time"
        today.minusDays(1) -> "Yesterday $time"
        else -> "${start.format(kickoffDayFormatter)} · $time"
    }
}

/**
 * Search terms offered when no channel feed matched a fixture: each known broadcaster, then the
 * home team name (falls back to the fixture title). Distinct, non-blank.
 */
internal fun fixtureSearchTerms(fixture: SportsFixture): List<String> {
    val home = fixture.homeTeam?.name?.takeIf { it.isNotBlank() }
        ?: fixture.homeTeam?.shortName?.takeIf { it.isNotBlank() }
        ?: fixture.title.takeIf { it.isNotBlank() }
    return (fixture.broadcasts.map { it.trim() } + listOfNotNull(home))
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }
}

private fun parseColorHex(hex: String, fallback: Color): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}

@Composable
fun FixtureCard(
    fixture: SportsFixture,
    onClick: () -> Unit,
    width: Dp = 268.dp,
    modifier: Modifier = Modifier
) {
    val isBannerCard = fixture.isMotorsport || fixture.isEventBanner
    val leftHex = remember(
        fixture.awayTeam?.primaryColorHex,
        fixture.awayTeam?.alternateColorHex,
        fixture.isMotorsport,
        fixture.league
    ) {
        when {
            fixture.league == SportsLeague.F1 || fixture.isMotorsport -> "#C8001A"
            fixture.league == SportsLeague.GOLF_MAJORS -> "#0B5D3B"
            else -> SportsChannelMatcher.normalizeDisplayColorHex(
                fixture.awayTeam?.primaryColorHex,
                fixture.awayTeam?.alternateColorHex,
                "1E3A5F"
            )
        }
    }
    val rightHex = remember(
        fixture.homeTeam?.primaryColorHex,
        fixture.homeTeam?.alternateColorHex,
        fixture.isMotorsport,
        fixture.league
    ) {
        when {
            fixture.league == SportsLeague.F1 || fixture.isMotorsport -> "#1A1B22"
            fixture.league == SportsLeague.GOLF_MAJORS -> "#132A1E"
            else -> SportsChannelMatcher.normalizeDisplayColorHex(
                fixture.homeTeam?.primaryColorHex,
                fixture.homeTeam?.alternateColorHex,
                "3A1F2B"
            )
        }
    }
    val leftColor = remember(leftHex) { parseColorHex(leftHex, Color(0xFF1E3A5F)) }
    val rightColor = remember(rightHex) { parseColorHex(rightHex, Color(0xFF3A1F2B)) }

    val statusBadgeText = when (fixture.status) {
        FixtureStatus.LIVE -> {
            val s1 = fixture.awayTeam?.score.orEmpty()
            val s2 = fixture.homeTeam?.score.orEmpty()
            val scoreStr = if (s1.isNotBlank() && s2.isNotBlank()) " $s1-$s2" else ""
            val clk = fixture.statusDetail.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            "LIVE$scoreStr$clk"
        }
        FixtureStatus.UPCOMING -> {
            if (fixture.startTimeMs > 0L) formatFriendlyKickoff(fixture.startTimeMs) else "UPCOMING"
        }
        FixtureStatus.FINAL -> {
            val s1 = fixture.awayTeam?.score.orEmpty()
            val s2 = fixture.homeTeam?.score.orEmpty()
            if (s1.isNotBlank() && s2.isNotBlank()) "FINAL • $s1-$s2" else "FINAL"
        }
    }

    val primaryFeed = fixture.matchedFeeds.firstOrNull()
    val feedSummary = when {
        primaryFeed != null && fixture.matchedFeeds.size > 1 ->
            "${primaryFeed.channel.name} • +${fixture.matchedFeeds.size - 1} feeds"
        primaryFeed != null -> primaryFeed.channel.name
        fixture.broadcasts.isNotEmpty() -> fixture.broadcasts.joinToString(" / ")
        else -> fixture.league.label
    }

    TvFocusableSurface(
        onClick = onClick,
        modifier = modifier.width(width),
        shape = RoundedCornerShape(12.dp),
        normalColor = Color(0xFF151519),
        focusedColor = Color(0xFF23232B)
    ) { isFocused ->
        Column(modifier = Modifier.fillMaxWidth()) {
            // Split two-tone team color stage matching modern sports TV UI
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(leftColor)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(rightColor)
                    )
                }

                // Subtle vertical vignette for depth & crisp text contrast
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.22f),
                                0.55f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.55f)
                            )
                        )
                )

                // Centered Team + League emblems
                if (isBannerCard) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(top = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AsyncImage(
                            model = fixture.leagueLogoUrl,
                            contentDescription = fixture.league.label,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(width = 84.dp, height = 40.dp)
                        )
                        Surface(
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = fixture.sessionLabel.uppercase().ifBlank {
                                    if (fixture.league == SportsLeague.GOLF_MAJORS) "GOLF MAJOR" else "GRAND PRIX"
                                },
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(top = 12.dp, start = 14.dp, end = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TeamCrest(logoUrl = fixture.awayTeam?.logoUrl.orEmpty(), abbr = fixture.awayTeam?.abbreviation.orEmpty(), size = 48.dp)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = fixture.leagueLogoUrl,
                                contentDescription = fixture.league.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(28.dp)
                                    .padding(2.dp)
                            )
                        }
                        TeamCrest(logoUrl = fixture.homeTeam?.logoUrl.orEmpty(), abbr = fixture.homeTeam?.abbreviation.orEmpty(), size = 48.dp)
                    }
                }

                // Top-left Live / Upcoming badge
                Surface(
                    color = when (fixture.status) {
                        FixtureStatus.LIVE -> WaveColors.LiveRed
                        FixtureStatus.UPCOMING -> Color(0xCC111318)
                        FixtureStatus.FINAL -> Color(0xB31B1B20)
                    },
                    shape = RoundedCornerShape(5.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = statusBadgeText,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }

                // Top-right priority tag for marquee events
                val tag = fixture.priorityTag
                if (tag in setOf("F1", "GOLF MAJOR", "PPV")) {
                    val tagDisplay = if (tag == "GOLF MAJOR") "MAJOR" else tag
                    Surface(
                        color = Color(0xD90E1117),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "★ $tagDisplay",
                            color = Color(0xFFFFD166),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            // Bottom matchup caption footer (focus on game first, channel discreetly underneath)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isFocused) Color(0xFF25252D) else Color(0xFF141418))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = fixture.title,
                    color = if (isFocused) Color.White else WaveColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (primaryFeed != null) {
                        Icon(
                            imageVector = if (fixture.isMotorsport) Icons.Rounded.SportsMotorsports else Icons.Rounded.Tv,
                            contentDescription = null,
                            tint = WaveColors.SuccessGreen,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Text(
                        text = feedSummary,
                        color = if (primaryFeed != null) WaveColors.TextSecondary else WaveColors.TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TeamCrest(logoUrl: String, abbr: String, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        if (logoUrl.isNotBlank()) {
            AsyncImage(
                model = logoUrl,
                contentDescription = abbr,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(size)
                    .padding(4.dp)
            )
        } else {
            Text(
                text = abbr.ifBlank { "?" },
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
fun FixtureActionDialog(
    fixture: SportsFixture,
    onWatchChannel: (ChannelEntity) -> Unit,
    onRecordOrSchedule: (SportsFixture, ChannelEntity) -> Unit,
    onDismiss: () -> Unit,
    onSearchBroadcaster: (String) -> Unit = {},
    isHomeDvr: Boolean = false
) {
    val bestFeed = fixture.matchedFeeds.firstOrNull()
    val timeLabel = when (fixture.status) {
        FixtureStatus.LIVE -> "LIVE NOW • ${fixture.statusDetail}".trimEnd(' ', '•')
        FixtureStatus.UPCOMING -> formatFriendlyKickoff(fixture.startTimeMs)
        FixtureStatus.FINAL -> "FINAL • ${fixture.awayTeam?.score.orEmpty()}-${fixture.homeTeam?.score.orEmpty()}"
    }
    val searchTerms = remember(fixture) { fixtureSearchTerms(fixture) }
    val recordTarget = if (isHomeDvr) "Home DVR" else "Google Drive"

    // Initial D-pad focus on the first actionable button (first feed, else first search, else Close).
    val firstActionFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { firstActionFocus.requestFocus() }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 500.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (fixture.status == FixtureStatus.LIVE) {
                        LiveBadgePill()
                    }
                    Text(
                        text = "${fixture.league.label} • $timeLabel",
                        color = WaveColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = fixture.title,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                if (fixture.broadcasts.isNotEmpty()) {
                    Text(
                        text = "TV Broadcast: ${fixture.broadcasts.joinToString(" / ")}",
                        color = WaveColors.TextMuted,
                        fontSize = 12.sp
                    )
                }

                if (fixture.matchedFeeds.isEmpty()) {
                    Surface(
                        color = WaveColors.BgCard,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (searchTerms.isNotEmpty()) {
                                "No channel matched this game automatically. Search your channels for the broadcaster or team:"
                            } else {
                                "No direct channel feed matched yet for this game. Check the Live TV Guide closer to kickoff."
                            },
                            color = WaveColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                    searchTerms.forEachIndexed { idx, term ->
                        DialogActionButton(
                            label = "Search $term",
                            onClick = {
                                onDismiss()
                                onSearchBroadcaster(term)
                            },
                            modifier = if (idx == 0) Modifier.focusRequester(firstActionFocus) else Modifier
                        )
                    }
                } else {
                    Text(
                        text = "Available Feeds (${fixture.matchedFeeds.size})",
                        color = WaveColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    fixture.matchedFeeds.forEachIndexed { idx, feed ->
                        TvFocusableSurface(
                            onClick = {
                                onDismiss()
                                onWatchChannel(feed.channel)
                            },
                            shape = RoundedCornerShape(10.dp),
                            normalColor = if (idx == 0) Color(0xFF282026) else WaveColors.BgCard,
                            focusedColor = Color.White,
                            modifier = (if (idx == 0) Modifier.focusRequester(firstActionFocus) else Modifier)
                                .fillMaxWidth()
                        ) { isFocused ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ChannelLogoBox(
                                    channelName = feed.channel.name,
                                    logoUrl = feed.channel.logoUrl,
                                    size = 34.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = feed.channel.name,
                                        color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${feed.feedLabel} • CH ${feed.channel.channelNumber}",
                                        color = if (isFocused) Color(0xFF444444) else WaveColors.TextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Watch",
                                    tint = if (isFocused) WaveColors.BgPrimary else WaveColors.AccentRed,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    if (bestFeed != null && fixture.status != FixtureStatus.FINAL) {
                        TvFocusableSurface(
                            onClick = {
                                onDismiss()
                                onRecordOrSchedule(fixture, bestFeed.channel)
                            },
                            shape = RoundedCornerShape(10.dp),
                            normalColor = Color(0xFF3A151D),
                            focusedColor = Color.White,
                            modifier = Modifier.fillMaxWidth()
                        ) { isFocused ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FiberManualRecord,
                                    contentDescription = null,
                                    tint = if (isFocused) WaveColors.BgPrimary else WaveColors.AccentRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (fixture.status == FixtureStatus.LIVE) {
                                        "${if (isHomeDvr) "Record on Home DVR" else "Record to Google Drive"} (${bestFeed.channel.name})"
                                    } else {
                                        "Schedule Recording to $recordTarget (${bestFeed.channel.name})"
                                    },
                                    color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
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
                    modifier = (
                        if (fixture.matchedFeeds.isEmpty() && searchTerms.isEmpty()) {
                            Modifier.focusRequester(firstActionFocus)
                        } else {
                            Modifier
                        }
                        ).fillMaxWidth()
                ) { isFocused ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 38.dp)
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Close",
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
private fun DialogActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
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
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextSecondary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
