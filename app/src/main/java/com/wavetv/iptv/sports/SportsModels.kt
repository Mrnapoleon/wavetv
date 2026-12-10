package com.wavetv.iptv.sports

import com.wavetv.iptv.data.local.ChannelEntity

enum class SportsLeague(
    val id: String,
    val label: String,
    val espnPath: String,
    val defaultLogoUrl: String,
    val supportsDateParam: Boolean,
    val supportsRangeParam: Boolean = false
) {
    NBA(
        id = "NBA",
        label = "NBA",
        espnPath = "basketball/nba",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/nba.png",
        supportsDateParam = true
    ),
    NFL(
        id = "NFL",
        label = "NFL",
        espnPath = "football/nfl",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/nfl.png",
        supportsDateParam = false
    ),
    F1(
        id = "F1",
        label = "Formula 1",
        espnPath = "racing/f1",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/f1.png",
        supportsDateParam = false
    ),
    COMBAT_PPV(
        id = "COMBAT_PPV",
        label = "UFC & Boxing PPV",
        espnPath = "mma/ufc",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/ufc.png",
        supportsDateParam = false
    ),
    GOLF_MAJORS(
        id = "GOLF",
        label = "Golf Majors",
        espnPath = "golf/pga",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/pgatour.png",
        supportsDateParam = false
    ),
    EPL(
        id = "EPL",
        label = "Premier League",
        espnPath = "soccer/eng.1",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/23.png",
        supportsDateParam = true
    ),
    UCL(
        id = "UCL",
        label = "Champions League",
        espnPath = "soccer/uefa.champions",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/2.png",
        supportsDateParam = true
    ),
    LALIGA(
        id = "LALIGA",
        label = "LaLiga",
        espnPath = "soccer/esp.1",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/15.png",
        supportsDateParam = true
    ),
    SERIE_A(
        id = "SERIE_A",
        label = "Serie A",
        espnPath = "soccer/ita.1",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/12.png",
        supportsDateParam = true
    ),
    BUNDESLIGA(
        id = "BUNDESLIGA",
        label = "Bundesliga",
        espnPath = "soccer/ger.1",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/10.png",
        supportsDateParam = true
    ),
    MLS(
        id = "MLS",
        label = "MLS",
        espnPath = "soccer/usa.1",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/19.png",
        supportsDateParam = true
    ),
    INTL_SOCCER(
        id = "INTL_SOCCER",
        label = "International",
        espnPath = "soccer/fifa.world",
        defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/4.png",
        supportsDateParam = true
    ),
    TENNIS(
        id = "TENNIS",
        label = "Tennis",
        espnPath = "tennis/atp",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/atp.png",
        supportsDateParam = false
    ),
    MLB(
        id = "MLB",
        label = "MLB",
        espnPath = "baseball/mlb",
        defaultLogoUrl = "https://a.espncdn.com/i/teamlogos/leagues/500/mlb.png",
        supportsDateParam = true
    )
}

enum class FixtureStatus {
    LIVE,
    UPCOMING,
    FINAL
}

data class SportsTeam(
    val name: String,
    val shortName: String,
    val abbreviation: String,
    val logoUrl: String,
    val primaryColorHex: String,
    val alternateColorHex: String = "",
    val score: String = ""
)

data class MatchedChannelFeed(
    val channel: ChannelEntity,
    val feedLabel: String,
    val score: Int
)

data class SportsFixture(
    val id: String,
    val league: SportsLeague,
    val leagueLogoUrl: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
    val startTimeMs: Long,
    val localDateKey: String,
    val status: FixtureStatus,
    val statusDetail: String,
    val awayTeam: SportsTeam?,
    val homeTeam: SportsTeam?,
    val isMotorsport: Boolean = false,
    val isEventBanner: Boolean = false,
    val sessionLabel: String = "",
    val broadcasts: List<String> = emptyList(),
    val priorityTag: String? = null,
    val priorityScore: Int = 0,
    val matchedFeeds: List<MatchedChannelFeed> = emptyList()
)
