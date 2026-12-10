package com.wavetv.iptv

import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.recommendation.HomeRecommendationEngine
import com.wavetv.iptv.sports.FixtureStatus
import com.wavetv.iptv.sports.SportsChannelMatcher
import com.wavetv.iptv.sports.SportsFixture
import com.wavetv.iptv.sports.SportsLeague
import com.wavetv.iptv.sports.SportsScheduleRepository
import com.wavetv.iptv.sports.SportsTeam
import com.wavetv.iptv.ui.screens.buildSportsSections
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsChannelMatcherTest {

    private fun ch(
        id: Long,
        num: Int,
        name: String,
        tvgId: String,
        group: String
    ) = ChannelEntity(
        id = id,
        playlistId = 1L,
        channelNumber = num,
        name = name,
        tvgId = tvgId,
        groupTitle = group,
        streamUrl = "http://example.com/$id.ts"
    )

    private fun epg(
        tvgId: String,
        title: String,
        nowMs: Long,
        description: String = "",
        category: String = "Sports"
    ) = EpgProgramEntity(
        id = (tvgId + title).hashCode().toLong(),
        playlistId = 1L,
        channelTvgId = tvgId,
        title = title,
        description = description,
        category = category,
        startTimeMs = nowMs - 30 * 60_000L,
        endTimeMs = nowMs + 90 * 60_000L
    )

    @Test
    fun nflCbsAndFoxMatchHomeAndAwayCityAffiliatesAndRedZone() {
        val channels = listOf(
            ch(1, 1, "FOX (New Orleans)", "wvue.us", "NFL Sunday Ticket"),
            ch(2, 2, "CBS (Cincinnati)", "wkrcdt.us", "NFL Sunday Ticket"),
            ch(3, 3, "CBS (New Orleans)", "wwl.us", "NFL Sunday Ticket"),
            ch(4, 4, "CBS (Green Bay)", "wfrv.us", "NFL Sunday Ticket"),
            ch(5, 5, "NFL Redzone", "NFLRedZone.us", "US Sports")
        )
        val fixture = SportsFixture(
            id = "NFL_1",
            league = SportsLeague.NFL,
            leagueLogoUrl = SportsLeague.NFL.defaultLogoUrl,
            title = "New Orleans Saints vs Cincinnati Bengals",
            shortTitle = "NO @ CIN",
            subtitle = "CBS",
            startTimeMs = 1_795_975_200_000L, // Sunday
            localDateKey = "2026-11-29",
            status = FixtureStatus.LIVE,
            statusDetail = "Q3 4:10",
            awayTeam = SportsTeam("New Orleans Saints", "Saints", "NO", "", "d3bc8d"),
            homeTeam = SportsTeam("Cincinnati Bengals", "Bengals", "CIN", "", "fb4f14"),
            broadcasts = listOf("CBS")
        )

        val feeds = SportsChannelMatcher.matchChannels(
            fixture = fixture,
            channels = channels,
            programsByTvgLower = emptyMap(),
            homeMarket = HomeRecommendationEngine.MARKET_BAY_AREA
        )
        assertTrue(feeds.any { it.channel.id == 2L })
        assertTrue(feeds.any { it.channel.id == 3L })
        assertTrue(feeds.any { it.channel.id == 5L })
        assertEquals(2L, feeds.first().channel.id)
        assertFalse(feeds.any { it.channel.id == 4L || it.channel.id == 1L })
    }

    @Test
    fun sundayNightFootballOnNbcPrefersBayAreaLocalNbcAndSkyBackup() {
        val channels = listOf(
            ch(11, 11, "NBC 11 (KNTV) Bay Area HD", "kntv.us", "Bay Area Locals"),
            ch(375, 375, "Sunday Night Football [NBC]", "wnbcdt.us", "NFL Sunday Ticket"),
            ch(87, 87, "Sky Sports Main Event UHD", "skysportsmainevent.uk", "UK & International Sports")
        )
        val fixture = SportsFixture(
            id = "NFL_2",
            league = SportsLeague.NFL,
            leagueLogoUrl = SportsLeague.NFL.defaultLogoUrl,
            title = "Las Vegas Raiders vs Cleveland Browns",
            shortTitle = "LV @ CLE",
            subtitle = "NBC",
            startTimeMs = 1_796_001_600_000L,
            localDateKey = "2026-11-29",
            status = FixtureStatus.LIVE,
            statusDetail = "Halftime",
            awayTeam = SportsTeam("Las Vegas Raiders", "Raiders", "LV", "", "000000", "a5acaf"),
            homeTeam = SportsTeam("Cleveland Browns", "Browns", "CLE", "", "472a08"),
            broadcasts = listOf("NBC")
        )

        val feeds = SportsChannelMatcher.matchChannels(
            fixture = fixture,
            channels = channels,
            programsByTvgLower = emptyMap(),
            homeMarket = HomeRecommendationEngine.MARKET_BAY_AREA
        )
        assertEquals(listOf(11L, 87L, 375L), feeds.map { it.channel.id })
    }

    @Test
    fun nbaMlbAndTennisResolvePrimaryNetworksFirst() {
        val channels = listOf(
            ch(51, 51, "Sportsnet LA Lakers", "spectrumsportsnetlakers.us", "US Sports"),
            ch(474, 474, "Los Angeles Lakers", "LosAngelesLakers.nba", "NBA League Pass"),
            ch(60, 60, "NBC Sports Bay Area", "nbcsportsbayarea.us", "US Sports"),
            ch(470, 470, "Golden State Warriors", "GoldenStateWarriors.nba", "NBA League Pass"),
            ch(701, 701, "San Diego Padres", "SanDiegoPadres.mlb", "MLB.tv"),
            ch(702, 702, "New York Yankees", "NewYorkYankees.mlb", "MLB.tv"),
            ch(801, 801, "Tennis Channel HD", "tennischannel.us", "US Sports"),
            ch(802, 802, "Sky Sports Tennis UHD", "skysportstennis.uk", "UK & International Sports")
        )

        val nbaEpg = mapOf(
            "spectrumsportsnetlakers.us" to listOf(
                epg("spectrumsportsnetlakers.us", "Los Angeles Lakers vs Memphis Grizzlies", 1_795_986_000_000L)
            ),
            "nbcsportsbayarea.us" to listOf(
                epg("nbcsportsbayarea.us", "LA Clippers vs Golden State Warriors", 1_795_986_000_000L)
            )
        )

        val lakersFx = SportsFixture(
            id = "NBA_LAL",
            league = SportsLeague.NBA,
            leagueLogoUrl = SportsLeague.NBA.defaultLogoUrl,
            title = "Los Angeles Lakers vs Memphis Grizzlies",
            shortTitle = "LAL @ MEM",
            subtitle = "Spectrum Sports Net",
            startTimeMs = 1_795_986_000_000L,
            localDateKey = "2026-11-29",
            status = FixtureStatus.UPCOMING,
            statusDetail = "",
            awayTeam = SportsTeam("Los Angeles Lakers", "Lakers", "LAL", "", "552583"),
            homeTeam = SportsTeam("Memphis Grizzlies", "Grizzlies", "MEM", "", "5d76a9"),
            broadcasts = listOf("Spectrum Sports Net")
        )
        val lalFeeds = SportsChannelMatcher.matchChannels(lakersFx, channels, nbaEpg, HomeRecommendationEngine.MARKET_ALL)
        assertEquals(51L, lalFeeds.first().channel.id)
        assertTrue(lalFeeds.any { it.channel.id == 474L })

        val warriorsFx = SportsFixture(
            id = "NBA_GSW",
            league = SportsLeague.NBA,
            leagueLogoUrl = SportsLeague.NBA.defaultLogoUrl,
            title = "LA Clippers vs Golden State Warriors",
            shortTitle = "LAC @ GS",
            subtitle = "NBCSBA",
            startTimeMs = 1_795_986_000_000L,
            localDateKey = "2026-11-29",
            status = FixtureStatus.LIVE,
            statusDetail = "Q4 2:10",
            awayTeam = SportsTeam("LA Clippers", "Clippers", "LAC", "", "1d428a"),
            homeTeam = SportsTeam("Golden State Warriors", "Warriors", "GS", "", "1d428a"),
            broadcasts = listOf("NBCSBA")
        )
        val gswFeeds = SportsChannelMatcher.matchChannels(warriorsFx, channels, nbaEpg, HomeRecommendationEngine.MARKET_ALL)
        assertEquals(60L, gswFeeds.first().channel.id)
        assertTrue(gswFeeds.any { it.channel.id == 470L })

        val mlbFx = SportsFixture(
            id = "MLB_1",
            league = SportsLeague.MLB,
            leagueLogoUrl = SportsLeague.MLB.defaultLogoUrl,
            title = "Los Angeles Dodgers vs San Diego Padres",
            shortTitle = "LAD @ SD",
            subtitle = "Padres.TV",
            startTimeMs = 1_795_986_000_000L,
            localDateKey = "2026-11-29",
            status = FixtureStatus.LIVE,
            statusDetail = "Bot 7th",
            awayTeam = SportsTeam("Los Angeles Dodgers", "Dodgers", "LAD", "", "005a9c"),
            homeTeam = SportsTeam("San Diego Padres", "Padres", "SD", "", "2f241d"),
            broadcasts = listOf("SDPA")
        )
        val mlbFeeds = SportsChannelMatcher.matchChannels(mlbFx, channels, emptyMap(), HomeRecommendationEngine.MARKET_ALL)
        assertEquals(listOf(701L), mlbFeeds.map { it.channel.id })

        val tennisFx = SportsFixture(
            id = "TENNIS_1",
            league = SportsLeague.TENNIS,
            leagueLogoUrl = SportsLeague.TENNIS.defaultLogoUrl,
            title = "Carlos Alcaraz vs Jannik Sinner",
            shortTitle = "C. Alcaraz vs J. Sinner",
            subtitle = "ATP • Tennis Channel",
            startTimeMs = 1_795_986_000_000L,
            localDateKey = "2026-11-29",
            status = FixtureStatus.LIVE,
            statusDetail = "Set 2",
            awayTeam = SportsTeam("Carlos Alcaraz", "C. Alcaraz", "ALC", "", "1e3a5f"),
            homeTeam = SportsTeam("Jannik Sinner", "J. Sinner", "SIN", "", "243b55"),
            broadcasts = listOf("Tennis Channel")
        )
        val tennisFeeds = SportsChannelMatcher.matchChannels(tennisFx, channels, emptyMap(), HomeRecommendationEngine.MARKET_BAY_AREA)
        assertEquals(listOf(801L, 802L), tennisFeeds.map { it.channel.id })
    }

    @Test
    fun wholeWordAndLeagueScopePreventNetsHornetsAndMlbFalsePositives() {
        val channels = listOf(
            ch(1, 1, "Brooklyn Nets", "BrooklynNets.nba", "NBA League Pass"),
            ch(2, 2, "Charlotte Hornets", "CharlotteHornets.nba", "NBA League Pass"),
            ch(3, 3, "Pistons @ Magic", "teamarr-event-1", "NBA League Pass"),
            ch(4, 4, "Detroit Pistons", "DetroitPistons.nba", "NBA League Pass"),
            ch(5, 5, "New York Rangers", "NewYorkRangers.nhl", "NHL Center Ice"),
            ch(6, 6, "Texas Rangers", "TexasRangers.mlb", "MLB.tv")
        )
        val netsGame = SportsFixture(
            id = "NBA_BKN",
            league = SportsLeague.NBA,
            leagueLogoUrl = SportsLeague.NBA.defaultLogoUrl,
            title = "Oklahoma City Thunder vs Brooklyn Nets",
            shortTitle = "OKC @ BKN",
            subtitle = "NBA",
            startTimeMs = 1_796_085_000_000L,
            localDateKey = "2026-11-30",
            status = FixtureStatus.UPCOMING,
            statusDetail = "",
            awayTeam = SportsTeam("Oklahoma City Thunder", "Thunder", "OKC", "", "007ac1"),
            homeTeam = SportsTeam("Brooklyn Nets", "Nets", "BKN", "", "000000")
        )
        val netsFeeds = SportsChannelMatcher.matchChannels(netsGame, channels, emptyMap(), HomeRecommendationEngine.MARKET_BAY_AREA)
        assertEquals(listOf(1L), netsFeeds.map { it.channel.id })

        val pistonsGame = SportsFixture(
            id = "NBA_DET",
            league = SportsLeague.NBA,
            leagueLogoUrl = SportsLeague.NBA.defaultLogoUrl,
            title = "Denver Nuggets vs Detroit Pistons",
            shortTitle = "DEN @ DET",
            subtitle = "NBA",
            startTimeMs = 1_796_083_200_000L,
            localDateKey = "2026-11-30",
            status = FixtureStatus.UPCOMING,
            statusDetail = "",
            awayTeam = SportsTeam("Denver Nuggets", "Nuggets", "DEN", "", "0e2240"),
            homeTeam = SportsTeam("Detroit Pistons", "Pistons", "DET", "", "c8102e")
        )
        val pistonsFeeds = SportsChannelMatcher.matchChannels(pistonsGame, channels, emptyMap(), HomeRecommendationEngine.MARKET_BAY_AREA)
        assertEquals(listOf(4L), pistonsFeeds.map { it.channel.id })
    }

    @Test
    fun scoreboardParserReturnsAllMlbAndAfcAndFiltersEuroAmericasFriendlies() {
        val repo = SportsScheduleRepository(OkHttpClient())

        // 1. MLB scoreboard: keep all MLB games (no single-team filter)
        val mlbJson = """
            {
              "events": [
                {
                  "id": "401",
                  "date": "2026-07-04T23:10Z",
                  "competitions": [{
                    "date": "2026-07-04T23:10Z",
                    "status": {"type": {"state": "in", "shortDetail": "Top 5th"}},
                    "competitors": [
                      {"homeAway": "away", "score": "2", "team": {"displayName": "New York Yankees", "shortDisplayName": "Yankees", "abbreviation": "NYY"}},
                      {"homeAway": "home", "score": "1", "team": {"displayName": "Boston Red Sox", "shortDisplayName": "Red Sox", "abbreviation": "BOS"}}
                    ]
                  }]
                },
                {
                  "id": "402",
                  "date": "2026-07-05T01:40Z",
                  "competitions": [{
                    "date": "2026-07-05T01:40Z",
                    "status": {"type": {"state": "in", "shortDetail": "Bot 8th"}},
                    "competitors": [
                      {"homeAway": "away", "score": "3", "team": {"displayName": "San Francisco Giants", "shortDisplayName": "Giants", "abbreviation": "SF"}},
                      {"homeAway": "home", "score": "5", "team": {"displayName": "San Diego Padres", "shortDisplayName": "Padres", "abbreviation": "SD"}}
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()
        val mlbFixtures = repo.parseScoreboardJson(SportsLeague.MLB, mlbJson, "baseball/mlb")
        assertEquals(2, mlbFixtures.size)
        assertEquals(listOf("MLB_401", "MLB_402"), mlbFixtures.map { it.id })

        // 2. AFC Qualifiers: generic build returns all fixtures
        val afcJson = """
            {
              "leagues": [{"shortName": "World Cup Qualifiers - AFC"}],
              "events": [
                {
                  "id": "501",
                  "date": "2026-11-15T10:00Z",
                  "competitions": [{
                    "date": "2026-11-15T10:00Z",
                    "status": {"type": {"state": "pre", "shortDetail": "10:00 AM"}},
                    "competitors": [
                      {"homeAway": "home", "team": {"displayName": "Japan", "shortDisplayName": "Japan", "abbreviation": "JPN"}},
                      {"homeAway": "away", "team": {"displayName": "Australia", "shortDisplayName": "Australia", "abbreviation": "AUS"}}
                    ]
                  }]
                },
                {
                  "id": "502",
                  "date": "2026-11-15T16:00Z",
                  "competitions": [{
                    "date": "2026-11-15T16:00Z",
                    "status": {"type": {"state": "in", "shortDetail": "67'"}},
                    "competitors": [
                      {"homeAway": "home", "score": "2", "team": {"displayName": "Iran", "shortDisplayName": "Iran", "abbreviation": "IRN"}},
                      {"homeAway": "away", "score": "0", "team": {"displayName": "Qatar", "shortDisplayName": "Qatar", "abbreviation": "QAT"}}
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()
        val afcFixtures = repo.parseScoreboardJson(SportsLeague.INTL_SOCCER, afcJson, "soccer/fifa.worldq.afc")
        assertEquals(2, afcFixtures.size)
        assertEquals(listOf("INTL_SOCCER_501", "INTL_SOCCER_502"), afcFixtures.map { it.id })

        // 3. International Friendly: keep Brazil vs Argentina (CONMEBOL), drop Japan vs South Korea (AFC only)
        val friendlyJson = """
            {
              "leagues": [{"shortName": "International Friendly"}],
              "events": [
                {
                  "id": "601",
                  "date": "2026-11-18T11:00Z",
                  "competitions": [{
                    "date": "2026-11-18T11:00Z",
                    "status": {"type": {"state": "pre", "shortDetail": "11:00 AM"}},
                    "competitors": [
                      {"homeAway": "home", "team": {"displayName": "South Korea", "shortDisplayName": "South Korea", "abbreviation": "KOR"}},
                      {"homeAway": "away", "team": {"displayName": "Japan", "shortDisplayName": "Japan", "abbreviation": "JPN"}}
                    ]
                  }]
                },
                {
                  "id": "602",
                  "date": "2026-11-18T23:30Z",
                  "competitions": [{
                    "date": "2026-11-18T23:30Z",
                    "status": {"type": {"state": "pre", "shortDetail": "7:30 PM"}},
                    "competitors": [
                      {"homeAway": "home", "team": {"displayName": "Brazil", "shortDisplayName": "Brazil", "abbreviation": "BRA"}},
                      {"homeAway": "away", "team": {"displayName": "Argentina", "shortDisplayName": "Argentina", "abbreviation": "ARG"}}
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()
        val friendlyFixtures = repo.parseScoreboardJson(SportsLeague.INTL_SOCCER, friendlyJson, "soccer/fifa.friendly")
        assertEquals(1, friendlyFixtures.size)
        assertEquals("INTL_SOCCER_602", friendlyFixtures.first().id)

        // 4. Tennis ATP singles groupings: parse real match, skip TBD (-4) placeholder
        val tennisJson = """
            {
              "events": [{
                "id": "700",
                "shortName": "Indian Wells",
                "groupings": [{
                  "grouping": {"slug": "mens-singles"},
                  "competitions": [
                    {
                      "id": "701",
                      "date": "2026-03-15T20:00Z",
                      "status": {"type": {"state": "in", "shortDetail": "2nd Set"}},
                      "competitors": [
                        {"id": "101", "athlete": {"displayName": "Novak Djokovic", "shortName": "N. Djokovic", "flag": {"href": "https://flag/srb.png"}}, "linescores": [{"winner": true}, {"winner": false}]},
                        {"id": "102", "athlete": {"displayName": "Taylor Fritz", "shortName": "T. Fritz", "flag": {"href": "https://flag/usa.png"}}, "linescores": [{"winner": false}, {"winner": false}]}
                      ]
                    },
                    {
                      "id": "702",
                      "date": "2026-03-16T20:00Z",
                      "status": {"type": {"state": "pre", "shortDetail": "TBD"}},
                      "competitors": [
                        {"id": "-4", "athlete": {"displayName": "TBD"}},
                        {"id": "-4", "athlete": {"displayName": "TBD"}}
                      ]
                    }
                  ]
                }]
              }]
            }
        """.trimIndent()
        val tennisFixtures = repo.parseScoreboardJson(SportsLeague.TENNIS, tennisJson, "tennis/atp")
        assertEquals(1, tennisFixtures.size)
        assertEquals("Novak Djokovic vs Taylor Fritz", tennisFixtures.first().title)
        assertEquals("1", tennisFixtures.first().awayTeam?.score)
    }

    @Test
    fun parsesF1QualSprintRaceGolfMajorsOnlyAndNumberedUfcPpvOnly() {
        val repo = SportsScheduleRepository(OkHttpClient())

        // 1. F1: keep SQ/Qual/SR/Race, skip FP1/FP2/FP3; match Sky Sports F1 UHD > HD and skip dsx-dummy-f1
        val f1Json = """
            {
              "leagues": [{"logos": [{"href": "https://f1/logo.png"}]}],
              "events": [{
                "id": "600057450",
                "shortName": "Qatar GP",
                "date": "2026-11-27T13:30Z",
                "competitions": [
                  {"id": "1", "date": "2026-11-27T13:30Z", "type": {"abbreviation": "FP1"}, "status": {"type": {"state": "post", "shortDetail": "Final"}}},
                  {"id": "2", "date": "2026-11-28T18:00Z", "type": {"abbreviation": "Qual"}, "status": {"type": {"state": "post", "shortDetail": "Final"}}, "broadcasts": [{"names": ["ESPN2"]}]},
                  {"id": "3", "date": "2026-11-29T16:00Z", "type": {"abbreviation": "Race"}, "status": {"type": {"state": "in", "shortDetail": "Lap 32/57"}}, "broadcasts": [{"names": ["ESPN", "Apple TV"]}]}
                ]
              }]
            }
        """.trimIndent()
        val f1Fixtures = repo.parseScoreboardJson(SportsLeague.F1, f1Json, "racing/f1")
        assertEquals(2, f1Fixtures.size)
        assertEquals("Qatar GP • Qualifying", f1Fixtures[0].title)
        assertEquals("Qatar GP • Grand Prix Race", f1Fixtures[1].title)
        assertTrue(f1Fixtures[1].isMotorsport && f1Fixtures[1].isEventBanner)

        val f1Channels = listOf(
            ch(901, 901, "Next Race: Qatar (Nov 29)", "dsx-dummy-f1", "Live PPV & Events"),
            ch(902, 902, "Sky Sports F1 HD", "skysportsf1.uk", "UK & International Sports"),
            ch(903, 903, "Sky Sports F1 UHD HDR", "skysportsf1.uk", "UK & International Sports")
        )
        val f1Feeds = SportsChannelMatcher.matchChannels(f1Fixtures[1], f1Channels, emptyMap(), HomeRecommendationEngine.MARKET_BAY_AREA)
        assertEquals(listOf(903L, 902L), f1Feeds.map { it.channel.id })

        // 2. Golf Majors: keep Masters Tournament with weekend Today resolution, drop Hero World Challenge & RSM Classic
        val golfJson = """
            {
              "leagues": [{"logos": [{"href": "https://pga/logo.png"}]}],
              "events": [
                {
                  "id": "401850982",
                  "name": "Hero World Challenge",
                  "shortName": "Hero World Challenge",
                  "date": "2026-12-03T05:00Z",
                  "endDate": "2026-12-06T05:00Z",
                  "competitions": [{"date": "2026-12-03T05:00Z", "status": {"period": 1, "type": {"state": "pre"}}, "broadcasts": [{"names": ["Golf Chnl"]}]}]
                },
                {
                  "id": "401811941",
                  "name": "Masters Tournament",
                  "shortName": "Masters Tournament",
                  "date": "2026-04-09T04:00Z",
                  "endDate": "2026-04-12T04:00Z",
                  "competitions": [{
                    "date": "2026-04-09T04:00Z",
                    "status": {"period": 4, "type": {"state": "in", "shortDetail": "Round 4"}},
                    "broadcasts": [{"names": ["CBS", "ESPN"]}],
                    "competitors": [
                      {"athlete": {"shortName": "R. McIlroy"}, "score": "-12"},
                      {"athlete": {"shortName": "S. Scheffler"}, "score": "-11"}
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()
        val sundayMastersMs = 1_775_995_200_000L // 2026-04-12T12:00:00Z (between start and endDate + 24h)
        val golfFixtures = repo.parseScoreboardJson(SportsLeague.GOLF_MAJORS, golfJson, "golf/pga", nowMs = sundayMastersMs)
        assertEquals(1, golfFixtures.size)
        val masters = golfFixtures.first()
        assertEquals("GOLF_401811941", masters.id)
        assertTrue(masters.isEventBanner)
        assertTrue(masters.subtitle.contains("R. McIlroy (-12)"))
        assertEquals(SportsScheduleRepository.formatLocalDateKey(sundayMastersMs), masters.localDateKey)

        val golfChannels = listOf(
            ch(910, 910, "CBS 5 (KPIX) San Francisco HD", "kpix.us", "Bay Area Locals"),
            ch(911, 911, "ESPN", "espn.us", "US Sports"),
            ch(912, 912, "Golf Channel", "golfchannel.us", "US Sports"),
            ch(913, 913, "Sky Sports Golf", "skysportsgolf.uk", "UK & International Sports")
        )
        val golfFeeds = SportsChannelMatcher.matchChannels(masters, golfChannels, emptyMap(), HomeRecommendationEngine.MARKET_BAY_AREA)
        assertEquals(910L, golfFeeds.first().channel.id)
        assertEquals(101, golfFeeds.first().score)
        assertTrue(golfFeeds.any { it.channel.id == 911L } && golfFeeds.any { it.channel.id == 912L } && golfFeeds.any { it.channel.id == 913L })

        // 3. UFC PPV: keep UFC 334, drop UFC Fight Night; match US: BOX OFFICE 4K (dummy-2440) + TNT Sports 1
        val ufcJson = """
            {
              "leagues": [{"logos": [{"href": "https://ufc/logo.png"}]}],
              "events": [
                {
                  "id": "600062700",
                  "name": "UFC Fight Night: Adesanya vs Magomedov",
                  "shortName": "UFC Fight Night",
                  "date": "2026-12-05T15:00Z",
                  "competitions": [{
                    "id": "1",
                    "type": {"abbreviation": "Middleweight"},
                    "status": {"type": {"state": "pre", "shortDetail": "12/5"}},
                    "competitors": [
                      {"athlete": {"displayName": "Israel Adesanya", "shortName": "I. Adesanya"}},
                      {"athlete": {"displayName": "Nassourdine Imavov", "shortName": "N. Imavov"}}
                    ]
                  }]
                },
                {
                  "id": "600061400",
                  "name": "UFC 334: Gane vs. Hokit",
                  "shortName": "UFC 334",
                  "date": "2026-11-14T22:00Z",
                  "competitions": [{
                    "id": "401913646",
                    "type": {"abbreviation": "Heavyweight"},
                    "status": {"type": {"state": "in", "shortDetail": "Main Card"}},
                    "broadcasts": [{"names": ["PPV"]}],
                    "competitors": [
                      {"athlete": {"displayName": "Josh Hokit", "shortName": "J. Hokit"}},
                      {"athlete": {"displayName": "Ciryl Gane", "shortName": "C. Gane"}}
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()
        val ufcFixtures = repo.parseScoreboardJson(SportsLeague.COMBAT_PPV, ufcJson, "mma/ufc")
        assertEquals(1, ufcFixtures.size)
        val ufc334 = ufcFixtures.first()
        assertEquals("UFC_600061400", ufc334.id)
        assertTrue(ufc334.title.contains("UFC 334"))

        val combatChannels = listOf(
            ch(920, 920, "US: BOX OFFICE HD", "dummy-2437", "Live PPV & Events"),
            ch(921, 921, "US: BOX OFFICE 4K", "dummy-2440", "Live PPV & Events"),
            ch(922, 922, "TNT Sports 1", "tntsports1.uk", "UK & International Sports"),
            ch(923, 923, "Boxing 3 | Canelo vs Mbilli     UK 2:00pm", "dummy-2447", "Live PPV & Events"),
            ch(924, 924, "Boxing 4  | Canelo vs Mbilli UK 2:00pm", "dummy-2448", "Live PPV & Events"),
            ch(925, 925, "Boxing 7: Jake Paul vs Anthony Joshua", "dummy-2451", "Live PPV & Events"),
            ch(926, 926, "LIVE EVENT 26 - MAIN STAGE Live From Coachella 2026", "dummy-2478", "Live PPV & Events"),
            ch(927, 927, "Golf 11 :", "dummy-1139879", "Live PPV & Events"),
            ch(928, 928, "UFC Network 24/7", "UFC24_7.us", "US Sports"),
            ch(929, 929, "CBS Sports Network", "cbssportsnetwork.us", "US Sports"),
            ch(930, 930, "NBC Sports California", "nbcsportscalifornia.us", "US Sports"),
            ch(931, 931, "TNT Sports Box Office HD", "tntsportsboxoffice.uk", "Live PPV & Events")
        )
        val ufcFeeds = SportsChannelMatcher.matchChannels(ufc334, combatChannels, emptyMap(), HomeRecommendationEngine.MARKET_SAN_DIEGO)
        assertEquals(921L, ufcFeeds.first().channel.id)
        assertTrue(ufcFeeds.any { it.channel.id == 922L })
        assertFalse(ufcFeeds.any { it.channel.id == 928L })

        val synthNowMs = 1_796_050_000_000L
        // 4a. Stale `dummy-*` PPV channel names with empty EPG MUST return nothing
        assertTrue(SportsChannelMatcher.synthesizePpvFixtures(combatChannels, emptyMap(), synthNowMs, ufcFixtures).isEmpty())

        // 4b. Auto-generated echo EPG & archival combat replays MUST return nothing
        val fakeOrReplayEpg = mapOf(
            "dummy-2447" to listOf(epg("dummy-2447", "Boxing 3 | Canelo vs Mbilli     UK 2:00pm", synthNowMs)),
            "dummy-2448" to listOf(
                epg(
                    "dummy-2448",
                    "Boxing 4  | Canelo vs Mbilli UK 2:00pm",
                    synthNowMs,
                    "Provider channel listing. Event duration and live status are not verified by this listing."
                )
            ),
            "dummy-2451" to listOf(epg("dummy-2451", "Boxing 7: Jake Paul vs Anthony Joshua", synthNowMs)),
            "ufc24_7.us" to listOf(epg("UFC24_7.us", "UFC 269: Oliveira vs Poirier", synthNowMs)),
            "cbssportsnetwork.us" to listOf(epg("cbssportsnetwork.us", "UFC Reloaded - UFC 323: Dvalishvili vs Yan 2", synthNowMs)),
            "nbcsportscalifornia.us" to listOf(epg("nbcsportscalifornia.us", "Fight Sports: In 60 - Tyson Fury vs. Vladimir Klitschko", synthNowMs))
        )
        assertTrue(SportsChannelMatcher.synthesizePpvFixtures(combatChannels, fakeOrReplayEpg, synthNowMs, ufcFixtures).isEmpty())

        // 4c. Verified, distinct, live marquee boxing EPG synthesizes 1 LIVE fixture and matches Box Office feeds
        val liveBoxingEpg = fakeOrReplayEpg + mapOf(
            "tntsportsboxoffice.uk" to listOf(
                epg(
                    "tntsportsboxoffice.uk",
                    "Boxing PPV: Tyson Fury vs Oleksandr Usyk ᴸᶦᵛᵉ",
                    synthNowMs,
                    "Undisputed Heavyweight Championship"
                )
            ),
            "dummy-2440" to listOf(
                epg(
                    "dummy-2440",
                    "Boxing PPV: Tyson Fury vs Oleksandr Usyk ᴸᶦᵛᵉ",
                    synthNowMs,
                    "Undisputed Heavyweight Championship"
                )
            )
        )
        val synth = SportsChannelMatcher.synthesizePpvFixtures(combatChannels, liveBoxingEpg, synthNowMs, ufcFixtures)
        assertEquals(1, synth.size)
        val furyUsyk = synth.first()
        assertEquals("Tyson Fury vs Oleksandr Usyk", furyUsyk.title)
        assertEquals(FixtureStatus.LIVE, furyUsyk.status)
        val furyFeeds = SportsChannelMatcher.matchChannels(furyUsyk, combatChannels, liveBoxingEpg, HomeRecommendationEngine.MARKET_SAN_DIEGO)
        assertTrue(furyFeeds.any { it.channel.id == 931L })
        assertTrue(furyFeeds.any { it.channel.id == 921L })
        assertFalse(furyFeeds.any { it.channel.id == 923L || it.channel.id == 925L || it.channel.id == 928L })
    }

    @Test
    fun sportsSectionsSortByPriorityScoreInsideNbaAndOmitLegacyFeaturedRow() {
        val marqueeNba = SportsFixture(
            id = "NBA_MARQUEE",
            league = SportsLeague.NBA,
            leagueLogoUrl = SportsLeague.NBA.defaultLogoUrl,
            title = "Los Angeles Lakers vs Suns",
            shortTitle = "LAL @ PHX",
            subtitle = "NBA",
            startTimeMs = 1_796_090_000_000L,
            localDateKey = "2026-11-30",
            status = FixtureStatus.UPCOMING,
            statusDetail = "",
            awayTeam = SportsTeam("Los Angeles Lakers", "Lakers", "LAL", "", "552583"),
            homeTeam = SportsTeam("Phoenix Suns", "Suns", "PHX", "", "e56020"),
            priorityScore = 250,
            priorityTag = "NBA"
        )
        val otherNba = SportsFixture(
            id = "NBA_BOS",
            league = SportsLeague.NBA,
            leagueLogoUrl = SportsLeague.NBA.defaultLogoUrl,
            title = "Celtics vs Magic",
            shortTitle = "BOS @ ORL",
            subtitle = "NBA",
            startTimeMs = 1_796_080_000_000L,
            localDateKey = "2026-11-30",
            status = FixtureStatus.UPCOMING,
            statusDetail = "",
            awayTeam = SportsTeam("Boston Celtics", "Celtics", "BOS", "", "007a33"),
            homeTeam = SportsTeam("Orlando Magic", "Magic", "ORL", "", "0077c0"),
            priorityScore = 105,
            priorityTag = "NBA"
        )
        val sections = buildSportsSections(listOf(otherNba, marqueeNba))
        assertFalse(sections.any { it.key == "sports_featured" || it.title.contains("Formula 1") })
        assertEquals(1, sections.size)
        assertEquals("sports_row_NBA", sections.first().key)
        assertEquals("NBA_MARQUEE", sections.first().fixtures.first().id)
    }

    @Test
    fun uclBarcelonaVsManCityRanks8kExclusiveFirstExcludesNflAndGenericCityFalseMatches() {
        val nowMs = 1_796_763_600_000L
        val channels = listOf(
            ch(10, 10, "beIN Sports 1", "beINSPORTS.sg", "UK & International Sports"),
            ch(20, 20, "Manchester City", "ManchesterCity.epl", "UK & International Sports"),
            ch(21, 21, "Barcelona", "Barcelona.laliga", "UK & International Sports"),
            ch(30, 30, "CBS (Philadelphia)", "kyw.us", "NFL Sunday Ticket"),
            ch(40, 40, "UK: EPL LEICESTER CITY", "", "UK & International Sports"),
            ch(50, 50, "UEFA | 06 - Barcelona vs manchester City 20:00", "", "UK & International Sports"),
            ch(60, 60, "UEFA Champions League: Barcelona vs Man City @ Dec 8 2:00 PM :Paramount+ 03", "", "UK & International Sports"),
            ch(70, 70, "Live | Barcelona vs. Manchester City | all | 8K EXCLUSIVE | US: SOCCER PPV 10", "", "UK & International Sports"),
            ch(80, 80, "UK UEFA | 06 - Barcelona vs manchester City 20:00", "", "UK & International Sports")
        )
        val epgMap = mapOf(
            "beinsports.sg" to listOf(epg("beinsports.sg", "🔴 LIVE: UEFA Champions League 2026/27: Barcelona vs Man City - MD6", nowMs)),
            "manchestercity.epl" to listOf(epg("ManchesterCity.epl", "Manchester City @ FC Barcelona ᴸᶦᵛᵉ", nowMs)),
            "barcelona.laliga" to listOf(epg("Barcelona.laliga", "Barcelona vs Manchester City - Champions League", nowMs)),
            "kyw.us" to listOf(epg("kyw.us", "Fútbol UEFA Champions League - Barcelona vs. Manchester City", nowMs))
        )
        val fixture = SportsFixture(
            id = "UCL_BARCA_MCI",
            league = SportsLeague.UCL,
            leagueLogoUrl = SportsLeague.UCL.defaultLogoUrl,
            title = "Manchester City at Barcelona",
            shortTitle = "MC @ BAR",
            subtitle = "Paramount+",
            startTimeMs = nowMs - 15 * 60_000L,
            localDateKey = "2026-12-08",
            status = FixtureStatus.LIVE,
            statusDetail = "45'",
            awayTeam = SportsTeam("Manchester City", "Man City", "MC", "", "6cabdd"),
            homeTeam = SportsTeam("Barcelona", "Barcelona", "BAR", "", "a50044"),
            broadcasts = listOf("Paramount+")
        )

        val feeds = SportsChannelMatcher.matchChannels(
            fixture = fixture,
            channels = channels,
            programsByTvgLower = epgMap,
            homeMarket = HomeRecommendationEngine.MARKET_ALL
        )
        val ids = feeds.map { it.channel.id }

        assertTrue("8K EXCLUSIVE feed must rank #1", feeds.first().channel.name.contains("8K EXCLUSIVE"))
        assertTrue(70L in ids && 60L in ids && 50L in ids && 80L in ids && 10L in ids)
        assertFalse("NFL Sunday Ticket affiliate must be excluded from UCL", 30L in ids)
        assertFalse("Leicester City must not match Manchester City", 40L in ids)

        val idxParamount = ids.indexOf(60L)
        val idxUefa06 = ids.indexOf(50L)
        val idxUkUefa06 = ids.indexOf(80L)
        val idxBein1 = ids.indexOf(10L)
        val idxManCityClub = ids.indexOf(20L)
        val idxBarcaClub = ids.indexOf(21L)
        assertTrue(idxManCityClub > idxParamount && idxManCityClub > idxUefa06 && idxManCityClub > idxUkUefa06 && idxManCityClub > idxBein1)
        assertTrue(idxBarcaClub > idxParamount && idxBarcaClub > idxUefa06 && idxBarcaClub > idxUkUefa06 && idxBarcaClub > idxBein1)
    }

    @Test
    fun colorNormalizationAvoidsPitchBlackAndBlindingWhite() {
        assertEquals("#a5acaf", SportsChannelMatcher.normalizeDisplayColorHex("000000", "a5acaf", "1F2937"))
        assertEquals("#1d428a", SportsChannelMatcher.normalizeDisplayColorHex("ffffff", "1d428a", "1F2937"))
        assertEquals("#1f2937", SportsChannelMatcher.normalizeDisplayColorHex("", "", "1F2937"))
    }
}
