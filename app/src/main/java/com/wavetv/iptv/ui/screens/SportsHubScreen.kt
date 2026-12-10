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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wavetv.iptv.sports.FixtureStatus
import com.wavetv.iptv.sports.SportsFixture
import com.wavetv.iptv.sports.SportsLeague
import com.wavetv.iptv.sports.SportsScheduleRepository
import com.wavetv.iptv.ui.components.FixtureCard
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private data class SportsDateChip(
    val dateKey: String,
    val label: String
)

/** A titled carousel on the Sports Hub; [key] is a stable LazyColumn key. */
internal data class SportsSection(
    val key: String,
    val title: String,
    val fixtures: List<SportsFixture>
)

/**
 * Splits fixtures into "Live Now" and per-league rows so that each fixture appears
 * exactly once: Live Now wins, then the remaining games fall into their league row
 * (with marquee events sorted first inside their league).
 */
internal fun buildSportsSections(
    fixtures: List<SportsFixture>
): List<SportsSection> {
    val used = HashSet<String>()
    val sections = ArrayList<SportsSection>()
    val live = fixtures.filter { it.status == FixtureStatus.LIVE && used.add(it.id) }
    if (live.isNotEmpty()) sections += SportsSection("sports_live_now", "Live Now", live)
    SportsLeague.entries.forEach { lg ->
        val list = fixtures
            .filter { it.league == lg && used.add(it.id) }
            .sortedWith(
                compareByDescending<SportsFixture> {
                    it.priorityTag in setOf("F1", "GOLF MAJOR", "PPV")
                }.thenByDescending { it.priorityScore }.thenBy { it.startTimeMs }
            )
        if (list.isNotEmpty()) sections += SportsSection("sports_row_${lg.id}", lg.label, list)
    }
    return sections
}

/** Fixtures that belong to [dateKey] (live games are always included on today). */
internal fun filterFixturesForDate(
    fixtures: List<SportsFixture>,
    dateKey: String,
    todayKey: String
): List<SportsFixture> = fixtures.filter { fx ->
    fx.localDateKey == dateKey || (dateKey == todayKey && fx.status == FixtureStatus.LIVE)
}

@Composable
fun SportsHubScreen(
    fixtures: List<SportsFixture>,
    isLoading: Boolean,
    nowMs: Long,
    hasBackgroundStream: Boolean,
    onSelectDate: (String) -> Unit,
    onRefresh: () -> Unit,
    onSelectFixture: (SportsFixture) -> Unit
) {
    val todayKey = remember(nowMs / 3_600_000L) {
        SportsScheduleRepository.formatLocalDateKey(nowMs)
    }
    // rememberSaveable so the league/date picks survive leaving and returning to the hub.
    var selectedLeague by rememberSaveable { mutableStateOf<SportsLeague?>(null) } // null = All Games
    var selectedDateKey by rememberSaveable { mutableStateOf(todayKey) }

    val dateChips = remember(todayKey) {
        val tz = TimeZone.getDefault()
        val fmtLabel = SimpleDateFormat("EEE d MMM", Locale.US).apply { timeZone = tz }
        val fmtKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
        buildList {
            for (delta in listOf(-1, 0, 1, 2, 3, 4)) {
                val cal = Calendar.getInstance(tz).apply {
                    timeInMillis = nowMs
                    add(Calendar.DAY_OF_YEAR, delta)
                }
                val key = fmtKey.format(cal.time)
                val label = when (delta) {
                    -1 -> "Yesterday"
                    0 -> "Today"
                    1 -> "Tomorrow"
                    else -> fmtLabel.format(cal.time)
                }
                add(SportsDateChip(key, label))
            }
        }
    }

    // A restored date that has rolled out of the chip range falls back to today.
    LaunchedEffect(dateChips) {
        if (dateChips.none { it.dateKey == selectedDateKey }) {
            selectedDateKey = todayKey
        } else if (selectedDateKey != todayKey) {
            // Restored a non-today pick: make sure that day's schedule is loaded.
            onSelectDate(selectedDateKey)
        }
    }

    // Fixtures for the selected date (all leagues) — drives league chip counts.
    val selectedDateFixtures = remember(fixtures, selectedDateKey, todayKey) {
        filterFixturesForDate(fixtures, selectedDateKey, todayKey)
    }
    val leagueCounts = remember(selectedDateFixtures) {
        selectedDateFixtures.groupingBy { it.league }.eachCount()
    }

    val dateFiltered = remember(selectedDateFixtures, selectedLeague) {
        val lg = selectedLeague
        if (lg == null) selectedDateFixtures else selectedDateFixtures.filter { it.league == lg }
    }

    val sections = remember(dateFiltered) { buildSportsSections(dateFiltered) }
    val selectDate: (String) -> Unit = { key ->
        selectedDateKey = key
        onSelectDate(key)
    }

    val layout = LocalWaveLayout.current
    val hPad = layout.horizontalPadding
    val activeLeagueLogo = selectedLeague?.let { lg ->
        fixtures.firstOrNull { it.league == lg }?.leagueLogoUrl ?: lg.defaultLogoUrl
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(if (hasBackgroundStream) Color.Transparent else WaveColors.BgPrimary),
        contentPadding = PaddingValues(top = 12.dp, bottom = if (layout.isCompactPortrait) 18.dp else 36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header + faded emblem (matching reference aesthetic)
        item(key = "sports_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = hPad),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Select a Game",
                            color = WaveColors.TextPrimary,
                            fontSize = if (layout.isCompactWidth) 20.sp else 24.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (isLoading) {
                            CircularProgressIndicator(
                                color = WaveColors.AccentRed,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        TvFocusableSurface(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(999.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color.White,
                            focusScale = 1.05f
                        ) { isFocused ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh Sports",
                                    tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Refresh",
                                    color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    Text(
                        text = "${dateFiltered.size} fixtures • Pick a matchup to launch its best channel",
                        color = WaveColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }

                if (activeLeagueLogo != null) {
                    AsyncImage(
                        model = activeLeagueLogo,
                        contentDescription = selectedLeague?.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(64.dp)
                            .alpha(0.35f)
                    )
                }
            }
        }

        // Dates Selector Row
        item(key = "sports_dates") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Dates",
                    color = WaveColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = hPad)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = hPad),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(dateChips, key = { "dt_${it.dateKey}" }) { chip ->
                        val isSel = selectedDateKey == chip.dateKey
                        TvFocusableSurface(
                            onClick = { selectDate(chip.dateKey) },
                            shape = RoundedCornerShape(999.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color(0xFF3E3E46),
                            selected = isSel,
                            selectedColor = Color.White,
                            focusScale = 1.04f
                        ) { isFocused ->
                            Text(
                                text = chip.label,
                                color = when {
                                    isSel -> WaveColors.BgPrimary
                                    isFocused -> Color.White
                                    else -> WaveColors.TextSecondary
                                },
                                fontSize = 12.sp,
                                fontWeight = if (isSel) FontWeight.ExtraBold else FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }

        // Leagues Selector Row
        item(key = "sports_leagues") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Leagues",
                    color = WaveColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = hPad)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = hPad),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "league_all") {
                        val isSel = selectedLeague == null
                        TvFocusableSurface(
                            onClick = { selectedLeague = null },
                            shape = RoundedCornerShape(10.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color(0xFF3A3A44),
                            selected = isSel,
                            selectedColor = Color.White,
                            focusScale = 1.04f
                        ) { isFocused ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "All Sports (${selectedDateFixtures.size})",
                                    color = when {
                                        isSel || isFocused -> if (isSel && !isFocused) WaveColors.BgPrimary else if (isFocused && isSel) WaveColors.BgPrimary else Color.White
                                        else -> WaveColors.TextPrimary
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    items(SportsLeague.entries, key = { "lg_${it.id}" }) { league ->
                        val isSel = selectedLeague == league
                        val cnt = leagueCounts[league] ?: 0
                        val logoUrl = fixtures.firstOrNull { it.league == league }?.leagueLogoUrl ?: league.defaultLogoUrl
                        TvFocusableSurface(
                            onClick = { selectedLeague = league },
                            shape = RoundedCornerShape(10.dp),
                            normalColor = WaveColors.BgCard,
                            focusedColor = Color(0xFF3A3A44),
                            selected = isSel,
                            selectedColor = Color.White,
                            focusScale = 1.04f
                        ) { isFocused ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                AsyncImage(
                                    model = logoUrl,
                                    contentDescription = league.label,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = if (cnt > 0) "${league.label} ($cnt)" else league.label,
                                    color = when {
                                        isSel -> WaveColors.BgPrimary
                                        isFocused -> Color.White
                                        else -> WaveColors.TextPrimary
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = if (isSel) FontWeight.ExtraBold else FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        if (dateFiltered.isEmpty()) {
            item(key = "sports_empty") {
                Surface(
                    color = WaveColors.BgElevated.copy(alpha = if (hasBackgroundStream) 0.78f else 1f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = hPad)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val leagueLabel = selectedLeague?.label
                        val dateLabel = dateChips.firstOrNull { it.dateKey == selectedDateKey }?.label ?: selectedDateKey
                        Text(
                            text = when {
                                isLoading -> "Loading games & schedules..."
                                leagueLabel != null -> "No $leagueLabel games found for $dateLabel."
                                else -> "No scheduled games found for $dateLabel."
                            },
                            color = WaveColors.TextSecondary,
                            fontSize = 14.sp
                        )
                        if (!isLoading) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (selectedLeague != null) {
                                    SportsEmptyAction(label = "All Leagues", onClick = { selectedLeague = null })
                                }
                                if (selectedDateKey != todayKey) {
                                    SportsEmptyAction(label = "Show Today", onClick = { selectDate(todayKey) })
                                }
                            }
                        }
                    }
                }
            }
        } else if (selectedLeague != null) {
            item(key = "sports_league_row") {
                FixtureCarouselRow(
                    title = "Fixtures",
                    fixtures = dateFiltered,
                    onSelectFixture = onSelectFixture
                )
            }
        } else {
            sections.forEach { section ->
                item(key = section.key) {
                    FixtureCarouselRow(
                        title = section.title,
                        fixtures = section.fixtures,
                        onSelectFixture = onSelectFixture
                    )
                }
            }
        }
    }
}

@Composable
private fun SportsEmptyAction(label: String, onClick: () -> Unit) {
    TvFocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        normalColor = WaveColors.BgCard,
        focusedColor = Color.White,
        focusScale = 1.05f
    ) { isFocused ->
        Text(
            text = label,
            color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun FixtureCarouselRow(
    title: String,
    fixtures: List<SportsFixture>,
    onSelectFixture: (SportsFixture) -> Unit
) {
    val hPad = LocalWaveLayout.current.horizontalPadding
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = WaveColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = hPad)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = hPad),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(fixtures, key = { "fxc_${title}_${it.id}" }) { fx ->
                FixtureCard(
                    fixture = fx,
                    onClick = { onSelectFixture(fx) }
                )
            }
        }
    }
}
