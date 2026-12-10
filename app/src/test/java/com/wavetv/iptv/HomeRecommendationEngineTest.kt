package com.wavetv.iptv

import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.local.WatchEvent
import com.wavetv.iptv.data.local.WatchHistoryRepository
import com.wavetv.iptv.recommendation.HomeRecommendationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class HomeRecommendationEngineTest {

    private val nyTz: TimeZone = TimeZone.getTimeZone("America/New_York")

    private fun makeChannel(
        id: Long,
        name: String,
        tvgId: String = "tvg_$id",
        groupTitle: String = "Entertainment",
        isFavorite: Boolean = false,
        lastWatchedMs: Long = 0L
    ): ChannelEntity = ChannelEntity(
        id = id,
        playlistId = 1L,
        channelNumber = id.toInt(),
        name = name,
        tvgId = tvgId,
        groupTitle = groupTitle,
        streamUrl = "http://example.com/$id.ts",
        isFavorite = isFavorite,
        lastWatchedMs = lastWatchedMs
    )

    private fun makeProgram(
        tvgId: String,
        title: String,
        category: String = "",
        description: String = "",
        nowMs: Long
    ): EpgProgramEntity = EpgProgramEntity(
        id = tvgId.hashCode().toLong(),
        playlistId = 1L,
        channelTvgId = tvgId,
        title = title,
        category = category,
        description = description,
        startTimeMs = nowMs - 30 * 60_000L,
        endTimeMs = nowMs + 90 * 60_000L
    )

    private fun calMs(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance(nyTz).apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun thursdayAndSundayNightFootballBoostsNflAboveGenericShows() {
        // 2026-11-19 is a Thursday at 20:30 ET
        val thuNightMs = calMs(2026, Calendar.NOVEMBER, 19, 20, 30)
        val subtitle = HomeRecommendationEngine.buildContextSubtitle(thuNightMs, nyTz)
        assertEquals("Thursday Night Picks", subtitle)

        val nflChannel = makeChannel(1L, "US | NBC KNSD 60fps", tvgId = "nbc_sd", groupTitle = "US Locals")
        val cookingChannel = makeChannel(2L, "US | Food Network HD", tvgId = "food_us", groupTitle = "Entertainment")
        val sitcomChannel = makeChannel(3L, "US | TBS HD", tvgId = "tbs_us", groupTitle = "Entertainment")

        val programs = mapOf(
            "nbc_sd" to makeProgram("nbc_sd", "Thursday Night Football: Ravens at Bengals", "Sports", "Live NFL matchup", thuNightMs),
            "food_us" to makeProgram("food_us", "Chopped Reruns", "Food", "Repeat episode", thuNightMs),
            "tbs_us" to makeProgram("tbs_us", "Big Bang Theory", "Comedy", "Syndicated comedy", thuNightMs)
        )

        val history = listOf(
            WatchEvent(
                channelId = 2L,
                channelName = "US | Food Network HD",
                groupTitle = "Entertainment",
                tvgId = "food_us",
                programTitle = "Barefoot Contessa",
                startedAtMs = thuNightMs - 2 * 24 * 60 * 60_000L,
                durationSec = 600L
            ),
            WatchEvent(
                channelId = 10L,
                channelName = "US | ESPN HD",
                groupTitle = "US Sports",
                tvgId = "espn_us",
                programTitle = "NFL Live",
                programCategory = "Sports",
                startedAtMs = thuNightMs - 7 * 24 * 60 * 60_000L,
                durationSec = 2400L
            )
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(cookingChannel, sitcomChannel, nflChannel),
            nowByTvgId = programs,
            watchHistory = history,
            favoriteChannels = emptyList(),
            recentChannels = listOf(cookingChannel),
            nowMs = thuNightMs,
            timeZone = nyTz
        )

        assertTrue(picks.isNotEmpty())
        assertEquals(nflChannel.id, picks.first().channel.id)
        assertEquals("LIVE NFL", picks.first().badgeText)
        assertEquals("Thursday Night Football", picks.first().reasonText)

        // Check Sunday night label
        val sunNightMs = calMs(2026, Calendar.NOVEMBER, 22, 20, 45)
        assertEquals("Sunday Night Picks", HomeRecommendationEngine.buildContextSubtitle(sunNightMs, nyTz))
    }

    @Test
    fun habitFrequencyDurationTimeSlotAndPremierLeagueAffinityRankAccurately() {
        // 2026-11-21 is Saturday 10:30 AM ET
        val satMorningMs = calMs(2026, Calendar.NOVEMBER, 21, 10, 30)

        val eplChannel = makeChannel(11L, "UK | Sky Sports Premier League", tvgId = "sky_epl", groupTitle = "UK & International Sports")
        val quickZapChannel = makeChannel(12L, "US | Random Travel TV", tvgId = "travel_us", groupTitle = "Entertainment")
        val hgtvChannel = makeChannel(13L, "US | HGTV East", tvgId = "hgtv_us", groupTitle = "Entertainment")

        val programs = mapOf(
            "sky_epl" to makeProgram("sky_epl", "Premier League: Arsenal vs Chelsea", "Soccer", "Live from Emirates Stadium", satMorningMs),
            "travel_us" to makeProgram("travel_us", "Hotel Impossible", "Reality", "", satMorningMs),
            "hgtv_us" to makeProgram("hgtv_us", "House Hunters International", "Home", "", satMorningMs)
        )

        val history = listOf(
            // Long weekend morning soccer sessions -> strong slot + duration + topic affinity
            WatchEvent(11L, eplChannel.name, eplChannel.groupTitle, "sky_epl", "Premier League Live", "Sports", satMorningMs - 7L * 86_400_000L, durationSec = 5400L),
            WatchEvent(11L, eplChannel.name, eplChannel.groupTitle, "sky_epl", "FA Cup Live", "Sports", satMorningMs - 14L * 86_400_000L, durationSec = 4200L),
            // Two moderate HGTV sessions in the evening -> lower morning affinity
            WatchEvent(13L, hgtvChannel.name, hgtvChannel.groupTitle, "hgtv_us", "Fixer Upper", "Home", calMs(2026, Calendar.NOVEMBER, 20, 21, 0), durationSec = 1800L),
            // Tiny 8-second channel zap -> should barely register
            WatchEvent(12L, quickZapChannel.name, quickZapChannel.groupTitle, "travel_us", "Hotel Impossible", "Reality", satMorningMs - 3_600_000L, durationSec = 8L)
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(quickZapChannel, hgtvChannel, eplChannel),
            nowByTvgId = programs,
            watchHistory = history,
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = satMorningMs,
            timeZone = nyTz
        )

        assertEquals(eplChannel.id, picks[0].channel.id)
        assertEquals("LIVE MATCH", picks[0].badgeText)
        assertEquals("Premier League Live", picks[0].reasonText)
        val hgtvIdx = picks.indexOfFirst { it.channel.id == hgtvChannel.id }
        val zapIdx = picks.indexOfFirst { it.channel.id == quickZapChannel.id }
        assertTrue(hgtvIdx >= 0)
        assertTrue(zapIdx == -1 || hgtvIdx < zapIdx)
    }

    @Test
    fun suppressesPaidProgrammingAndDeduplicatesSimulcastsAndCapsPerGroup() {
        val primeMs = calMs(2026, Calendar.NOVEMBER, 20, 20, 0)

        val chPaid = makeChannel(20L, "US | Favorite Morning Channel", tvgId = "paid_tv", groupTitle = "Entertainment", isFavorite = true)
        val chSimulcast1 = makeChannel(21L, "UK | Sky Sports Main Event HD", tvgId = "sky_hd", groupTitle = "UK & International Sports")
        val chSimulcast2 = makeChannel(22L, "UK | Sky Sports Main Event 4K", tvgId = "sky_4k", groupTitle = "UK & International Sports")

        val extraSports = (1..5).map { i ->
            makeChannel(
                id = 30L + i,
                name = "US | ESPN Sport $i",
                tvgId = "espn_$i",
                groupTitle = "US Sports",
                isFavorite = true
            )
        }
        val extraNews = makeChannel(40L, "US | CNN Live", tvgId = "cnn_us", groupTitle = "US News", isFavorite = true)
        val extraMovie = makeChannel(41L, "US | HBO HD", tvgId = "hbo_us", groupTitle = "Movies", isFavorite = true)

        val programs = buildMap {
            put("paid_tv", makeProgram("paid_tv", "Paid Programming: Kitchen Blender", "", "Infomercial presentation", primeMs))
            put("sky_hd", makeProgram("sky_hd", "UEFA Champions League: Real Madrid vs Liverpool", "Sports", "Same live feed", primeMs))
            put("sky_4k", makeProgram("sky_4k", "UEFA Champions League: Real Madrid vs Liverpool", "Sports", "Same live feed", primeMs))
            extraSports.forEach {
                put(it.tvgId, makeProgram(it.tvgId, "NBA Basketball Game ${it.id}", "Sports", "Game ${it.id}", primeMs))
            }
            put("cnn_us", makeProgram("cnn_us", "CNN Primetime News", "News", "Breaking news", primeMs))
            put("hbo_us", makeProgram("hbo_us", "Live Movie Premiere", "Movies", "Feature film", primeMs))
        }

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chPaid, chSimulcast1, chSimulcast2, extraNews, extraMovie) + extraSports,
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = extraSports + extraNews + extraMovie + chPaid,
            recentChannels = emptyList(),
            nowMs = primeMs,
            limit = 6,
            timeZone = nyTz
        )

        // Paid programming is suppressed completely despite being a favorite
        assertFalse(picks.any { it.channel.id == chPaid.id })
        // Duplicate HD/4K simulcasts collapse to a single pick
        val skyCount = picks.count { it.channel.tvgId == "sky_hd" || it.channel.tvgId == "sky_4k" }
        assertEquals(1, skyCount)
        // Diversity cap keeps US Sports <= 3 while CNN News still makes top 6
        assertTrue(picks.count { it.channel.groupTitle == "US Sports" } <= 3)
        assertTrue(picks.any { it.channel.id == extraNews.id })
    }

    @Test
    fun watchHistoryJsonSerializationAndRetentionPruningRoundTrip() {
        val nowMs = calMs(2026, Calendar.NOVEMBER, 26, 20, 0)
        val expiredEvent = WatchEvent(1L, "Old Ch", "News", "old", "Old Show", "News", nowMs - 50L * 86_400_000L, 120L)
        val recentEvent = WatchEvent(2L, "US | NBC", "Locals", "nbc", "Sunday Night Football", "Sports", nowMs - 3_600_000L, 1850L)

        val pruned = WatchHistoryRepository.pruneEvents(listOf(expiredEvent, recentEvent), referenceNowMs = nowMs)
        assertEquals(1, pruned.size)
        assertEquals(2L, pruned.first().channelId)

        val json = WatchHistoryRepository.encodeEvents(pruned)
        val decoded = WatchHistoryRepository.decodeEvents(json)
        assertEquals(pruned, decoded)
    }

    @Test
    fun excludesOutOfMarketNflAffiliatesAndNonLiveSportsShows() {
        // Tonight: Thursday 19:00 PT (22:00 ET) with Thanksgiving Chiefs @ Bills on NBC San Diego + college football on ESPN
        val thuNightMs = calMs(2026, Calendar.NOVEMBER, 26, 22, 0)

        val chNbcSd = makeChannel(1L, "NBC San Diego", tvgId = "knsd.us", groupTitle = "San Diego Locals")
        val chSnfAlias = makeChannel(2L, "Sunday Night Football [NBC]", tvgId = "wnbcdt.us", groupTitle = "NFL Sunday Ticket")
        val chFoxVegas = makeChannel(3L, "FOX (Las Vegas)", tvgId = "kvvudt.us", groupTitle = "NFL Sunday Ticket")
        val chCbsLa = makeChannel(4L, "CBS (Los Angeles)", tvgId = "kcbsdt.us", groupTitle = "NFL Sunday Ticket")
        val chCardinalsHeader = makeChannel(5L, "Arizona Cardinals", tvgId = "local.gr", groupTitle = "NFL Sunday Ticket")
        val chNflNet = makeChannel(6L, "NFL Network", tvgId = "nflnetwork.us", groupTitle = "US Sports")
        val chNbaTv = makeChannel(7L, "NBA TV", tvgId = "nbatv.us", groupTitle = "US Sports")
        val chSkyPl = makeChannel(8L, "Sky Sports Premier League", tvgId = "skysportspremierleague.uk", groupTitle = "UK & International Sports")
        val chEspn = makeChannel(9L, "ESPN", tvgId = "espn.us", groupTitle = "US Sports")
        val chCnn = makeChannel(10L, "CNN", tvgId = "cnn.us", groupTitle = "US News")

        val programs = mapOf(
            "knsd.us" to makeProgram("knsd.us", "NFL Football - Kansas City Chiefs at Buffalo Bills", "", "The Bills host the Chiefs", thuNightMs),
            "wnbcdt.us" to makeProgram("wnbcdt.us", "NFL Football - Kansas City Chiefs at Buffalo Bills", "", "National feed", thuNightMs),
            "kvvudt.us" to makeProgram("kvvudt.us", "FOX5 News at 6:00pm", "", "Las Vegas local news", thuNightMs),
            "kcbsdt.us" to makeProgram("kcbsdt.us", "CBS Evening News ᴺᵉʷ", "", "Los Angeles news broadcast", thuNightMs),
            "nflnetwork.us" to makeProgram("nflnetwork.us", "NFL GameDay Highlights", "", "Breaking down Sunday highlights", thuNightMs),
            "nbatv.us" to makeProgram("nbatv.us", "Coaches Corner", "", "S02 E03 Coaches talk", thuNightMs),
            "skysportspremierleague.uk" to makeProgram("skysportspremierleague.uk", "PL Retro: Fulham v Man Utd 2007", "", "Rewind classic match", thuNightMs),
            "espn.us" to makeProgram("espn.us", "Live: NBA Basketball - Celtics at Knicks ᴸᶦᵛᵉ", "", "From Madison Square Garden", thuNightMs),
            "cnn.us" to makeProgram("cnn.us", "Vegas: The Story of Sin City", "", "Documentary series", thuNightMs)
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chFoxVegas, chCbsLa, chCardinalsHeader, chSnfAlias, chNflNet, chNbaTv, chSkyPl, chCnn, chEspn, chNbcSd),
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = thuNightMs,
            timeZone = nyTz
        )

        // Real live games surface at the top, preferring local NBC San Diego over [NBC] duplicate
        assertTrue(picks.isNotEmpty())
        assertEquals(chNbcSd.id, picks.first().channel.id)
        assertEquals("LIVE NFL", picks.first().badgeText)
        assertTrue(picks.any { it.channel.id == chEspn.id && it.badgeText == "LIVE NBA" })

        // Out-of-market affiliates, local.gr headers, duplicate alias, and non-live sports studio/retro shows are excluded
        val returnedIds = picks.map { it.channel.id }.toSet()
        assertFalse(chFoxVegas.id in returnedIds)
        assertFalse(chCbsLa.id in returnedIds)
        assertFalse(chCardinalsHeader.id in returnedIds)
        assertFalse(chSnfAlias.id in returnedIds)
        assertFalse(chNflNet.id in returnedIds)
        assertFalse(chNbaTv.id in returnedIds)
        assertFalse(chSkyPl.id in returnedIds)
        assertFalse(chCnn.id in returnedIds)
    }

    @Test
    fun wordBoundariesPreventMsNowInflationAndGameCenterLiveFalsePositives() {
        val thuNightMs = calMs(2026, Calendar.NOVEMBER, 26, 22, 0)

        val chMsNow = makeChannel(100L, "MS Now", tvgId = "msnbc.us", groupTitle = "US News")
        val chNflChannel = makeChannel(101L, "NFL Channel", tvgId = "nflchannel.us", groupTitle = "US Sports")
        val chFoxSf = makeChannel(102L, "FOX (San Francisco)", tvgId = "ktvu.us", groupTitle = "NFL Sunday Ticket")
        val chNbcSd = makeChannel(103L, "NBC 7 San Diego", tvgId = "knsd.us", groupTitle = "San Diego Locals")

        val programs = mapOf(
            // Notice words containing substring "nfl": influence, inflation, conflict
            "msnbc.us" to makeProgram("msnbc.us", "Long Game: The Bernie Sanders Effect", "News", "Examines political influence, inflation, and conflict in policy.", thuNightMs),
            "nflchannel.us" to makeProgram("nflchannel.us", "NFL GameCenter Live - Thanksgiving", "Sports", "Highlights and panel reaction from around the league.", thuNightMs),
            "ktvu.us" to makeProgram("ktvu.us", "TMZ Live ᴺᵉʷ", "Entertainment", "Celebrity headlines and studio discussion.", thuNightMs),
            "knsd.us" to makeProgram("knsd.us", "NFL Football - Kansas City Chiefs at Buffalo Bills", "Sports", "Live AFC showdown.", thuNightMs)
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chMsNow, chNflChannel, chFoxSf, chNbcSd),
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = thuNightMs,
            timeZone = nyTz
        )

        assertEquals(listOf(chNbcSd.id), picks.map { it.channel.id })
        assertEquals("LIVE NFL", picks.first().badgeText)
    }

    @Test
    fun prioritizesLiveNbaGamesOnRegionalNetworksAndLeaguePass() {
        val gameNightMs = calMs(2026, Calendar.NOVEMBER, 25, 22, 30)

        val chRegionalNba = makeChannel(200L, "Spectrum SportsNet", tvgId = "spectrumsportsnet.us", groupTitle = "US Sports")
        val chLpNba = makeChannel(201L, "Celtics @ Suns", tvgId = "teamarr-event-401999999", groupTitle = "NBA League Pass")
        val chLpNbaBackup = makeChannel(202L, "Celtics @ Suns (Backup)", tvgId = "teamarr-event-401999999", groupTitle = "NBA League Pass")
        val chHgtv = makeChannel(203L, "HGTV East", tvgId = "hgtv.us", groupTitle = "US Entertainment", isFavorite = true)

        val programs = mapOf(
            "spectrumsportsnet.us" to makeProgram("spectrumsportsnet.us", "NBA Basketball: Boston Celtics at Phoenix Suns", "Sports", "Live coverage from Phoenix.", gameNightMs),
            "hgtv.us" to makeProgram("hgtv.us", "House Hunters", "Home", "Homebuyers tour three homes.", gameNightMs)
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chHgtv, chLpNbaBackup, chLpNba, chRegionalNba),
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = listOf(chHgtv),
            recentChannels = emptyList(),
            nowMs = gameNightMs,
            timeZone = nyTz,
            homeMarket = HomeRecommendationEngine.MARKET_ALL
        )

        assertTrue(picks.size >= 3)
        val nbaPicks = picks.filter { it.badgeText == "LIVE NBA" }
        assertEquals(listOf(chRegionalNba.id, chLpNba.id), nbaPicks.map { it.channel.id })
        assertEquals("Live NBA Basketball", nbaPicks[0].reasonText)
        assertEquals("Live NBA Game", nbaPicks[1].reasonText)
        assertTrue(picks.any { it.channel.id == chHgtv.id })

        assertFalse(picks.any { it.channel.id == chLpNbaBackup.id })

        // Non-game studio shows must NOT show LIVE NBA
        val offNightPicks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chRegionalNba),
            nowByTvgId = mapOf(
                "spectrumsportsnet.us" to makeProgram("spectrumsportsnet.us", "Backstage: Best of NBA Coaches", "Sports", "Behind the scenes.", gameNightMs)
            ),
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = gameNightMs,
            timeZone = nyTz,
            homeMarket = HomeRecommendationEngine.MARKET_ALL
        )
        assertFalse(offNightPicks.any { it.badgeText == "LIVE NBA" })
    }

    @Test
    fun recognizesBayAreaLocalsAsHomeMarketStations() {
        val thuNightMs = calMs(2026, Calendar.NOVEMBER, 26, 22, 0)
        val chKntv = makeChannel(300L, "NBC 11 (KNTV) Bay Area", tvgId = "kntv.us", groupTitle = "Bay Area Locals")
        val chVegas = makeChannel(301L, "FOX (Las Vegas)", tvgId = "kvvudt.us", groupTitle = "NFL Sunday Ticket")

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chVegas, chKntv),
            nowByTvgId = mapOf(
                "kntv.us" to makeProgram("kntv.us", "NFL Football - Kansas City Chiefs at Buffalo Bills", "Sports", "Live AFC showdown.", thuNightMs),
                "kvvudt.us" to makeProgram("kvvudt.us", "FOX5 News at 6:00pm", "News", "Local news.", thuNightMs)
            ),
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = thuNightMs,
            timeZone = nyTz
        )

        assertEquals(listOf(chKntv.id), picks.map { it.channel.id })
        assertEquals("LIVE NFL", picks.first().badgeText)
    }

    @Test
    fun matchupCueMatchesTeamMatchupsButNotNewsTimesOrSocialHandles() {
        val positives = listOf(
            "Lakers vs. Celtics",
            "Lakers vs Celtics",
            "Lakers VS Celtics",
            "Arsenal v. Chelsea",
            "Arsenal v Chelsea",
            "Sixers vs 76ers",
            "Chiefs at Bills",
            "NFL Football - Kansas City Chiefs at Buffalo Bills",
            "Live: College Football - TCU at Texas Tech",
            "Lakers @ Celtics",
            "Lakers @ Suns"
        )
        for (title in positives) {
            assertTrue("expected matchup cue in \"$title\"", HomeRecommendationEngine.hasMatchupCue(title, ""))
        }

        val negatives = listOf(
            "News at 11",
            "FOX5 News at 6:00pm",
            "Live at Five",
            "Follow @NFL",
            "@NFL",
            "At Home with Chef John",
            "Big Bang Theory",
            "Evening sports highlights."
        )
        for (title in negatives) {
            assertFalse("unexpected matchup cue in \"$title\"", HomeRecommendationEngine.hasMatchupCue(title, ""))
        }

        // Description is also checked
        assertTrue(HomeRecommendationEngine.hasMatchupCue("NBA Basketball", "Lakers vs. Celtics from TD Garden"))
    }

    @Test
    fun bayAreaHomeMarketKeepsSanFranciscoAffiliateButSanDiegoTreatsItAsOutOfMarket() {
        // Thursday 22:00 ET, not a Sunday afternoon -> out-of-market NFL feeds are not exempt
        val thuNightMs = calMs(2026, Calendar.NOVEMBER, 26, 22, 0)
        val chNbcSf = makeChannel(400L, "NBC (San Francisco)", tvgId = "kntvdt.us", groupTitle = "NFL Sunday Ticket")
        val chNbcSd = makeChannel(401L, "NBC (San Diego)", tvgId = "knsddt.us", groupTitle = "NFL Sunday Ticket")
        val game = "NFL Football - Kansas City Chiefs at Buffalo Bills"
        val programs = mapOf(
            "kntvdt.us" to makeProgram("kntvdt.us", game, "Sports", "Live AFC showdown.", thuNightMs),
            "knsddt.us" to makeProgram("knsddt.us", game, "Sports", "Live AFC showdown.", thuNightMs)
        )

        fun picksFor(market: String) = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chNbcSf, chNbcSd),
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = thuNightMs,
            timeZone = nyTz,
            homeMarket = market
        )

        val bayIds = picksFor(HomeRecommendationEngine.MARKET_BAY_AREA).map { it.channel.id }
        assertTrue(chNbcSf.id in bayIds)
        assertFalse(chNbcSd.id in bayIds)

        val sdPicks = picksFor(HomeRecommendationEngine.MARKET_SAN_DIEGO)
        val sdIds = sdPicks.map { it.channel.id }
        assertTrue(chNbcSd.id in sdIds)
        assertFalse(chNbcSf.id in sdIds)
        assertEquals("LIVE NFL", sdPicks.first { it.channel.id == chNbcSd.id }.badgeText)

        // Neutral ALL and unknown market codes do not filter out either regional affiliate
        val allIds = picksFor(HomeRecommendationEngine.MARKET_ALL).map { it.channel.id }
        assertEquals(1, allIds.size)
        assertTrue(allIds.single() == chNbcSf.id || allIds.single() == chNbcSd.id)
        assertEquals(allIds, picksFor("SOMEWHERE_ELSE").map { it.channel.id })

        val splitGames = mapOf(
            "kntvdt.us" to makeProgram("kntvdt.us", "NFL Football - Kansas City Chiefs at Buffalo Bills", "Sports", "Live AFC showdown.", thuNightMs),
            "knsddt.us" to makeProgram("knsddt.us", "NFL Football - Philadelphia Eagles at Dallas Cowboys", "Sports", "Live NFC showdown.", thuNightMs)
        )
        val bothInAll = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chNbcSf, chNbcSd),
            nowByTvgId = splitGames,
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = thuNightMs,
            timeZone = nyTz,
            homeMarket = HomeRecommendationEngine.MARKET_ALL
        ).map { it.channel.id }
        assertTrue(chNbcSf.id in bothInAll && chNbcSd.id in bothInAll)
    }

    @Test
    fun replayWordsInDescriptionDoNotKillLiveGameSignal() {
        val thuNightMs = calMs(2026, Calendar.NOVEMBER, 26, 22, 0)
        val chNbcSd = makeChannel(500L, "NBC San Diego", tvgId = "knsd.us", groupTitle = "San Diego Locals")
        val chEspn = makeChannel(501L, "ESPN", tvgId = "espn.us", groupTitle = "US Sports")

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(chEspn, chNbcSd),
            nowByTvgId = mapOf(
                "knsd.us" to makeProgram(
                    "knsd.us",
                    "NFL Football - Dallas Cowboys at New York Giants",
                    "Sports",
                    "A classic rivalry renewed; highlights of the Fall Classic era recap the stakes.",
                    thuNightMs
                ),
                // Replay word in the TITLE still suppresses the live signal
                "espn.us" to makeProgram("espn.us", "NFL Classics: Cowboys at Giants 1993", "Sports", "From the vault.", thuNightMs)
            ),
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = thuNightMs,
            timeZone = nyTz,
            homeMarket = HomeRecommendationEngine.MARKET_SAN_DIEGO
        )

        assertTrue(picks.isNotEmpty())
        assertEquals(chNbcSd.id, picks.first().channel.id)
        assertEquals("LIVE NFL", picks.first().badgeText)
        assertFalse(picks.any { it.channel.id == chEspn.id && it.badgeText == "LIVE NFL" })
    }

    @Test
    fun surfacesCuratedLiveSportsIncludingF1GolfMajorsAndMarqueePpv() {
        // Sunday afternoon at 13:15 PT (16:15 ET)
        val sunAfternoonMs = calMs(2026, Calendar.NOVEMBER, 29, 16, 15)

        val chWarriorsBayArea = makeChannel(601L, "NBC Sports Bay Area", tvgId = "nbcsba.us", groupTitle = "US Sports")
        val chDubsTalk = makeChannel(602L, "NBC Sports Bay Area Backup", tvgId = "nbcsbabu.us", groupTitle = "US Sports")
        val chSkyF1 = makeChannel(603L, "Sky Sports F1 UHD HDR", tvgId = "skysportsf1.uk", groupTitle = "UK & International Sports")
        val chRedzone = makeChannel(604L, "NFL Redzone", tvgId = "NFLRedZone.us", groupTitle = "US Sports")
        val chLpNba = makeChannel(605L, "Pistons @ Magic", tvgId = "teamarr-event-123", groupTitle = "NBA League Pass")
        val chFoxSf = makeChannel(606L, "FOX 2 (KTVU) Bay Area HD", tvgId = "ktvu.us", groupTitle = "Bay Area Locals")
        val chPadres = makeChannel(607L, "Padres.TV", tvgId = "padres.mlb", groupTitle = "MLB.tv")
        val chYankees = makeChannel(608L, "YES Network", tvgId = "yes.us", groupTitle = "MLB.tv")
        val chNhl = makeChannel(609L, "NHL Network", tvgId = "nhl.us", groupTitle = "NHL Center Ice")
        val chNcaa = makeChannel(610L, "SEC Network", tvgId = "sec.us", groupTitle = "US Sports")
        val chTennis = makeChannel(611L, "Tennis Channel HD", tvgId = "tennis.us", groupTitle = "US Sports")
        val chCbsMasters = makeChannel(612L, "CBS 5 (KPIX) Bay Area HD", tvgId = "kpix.us", groupTitle = "Bay Area Locals")
        val chGolfRegular = makeChannel(613L, "Golf Channel", tvgId = "golfchannel.us", groupTitle = "US Sports")
        val chUfcPpv = makeChannel(614L, "US: BOX OFFICE 4K", tvgId = "dummy-2440", groupTitle = "Live PPV & Events")
        val chBoxingPpv = makeChannel(615L, "Boxing 3 | Canelo vs Mbilli UK 2:00pm", tvgId = "dummy-2447", groupTitle = "Live PPV & Events")
        val chRealBoxingPpv = makeChannel(618L, "TNT Sports Box Office", tvgId = "tntboxoffice.uk", groupTitle = "Live PPV & Events")
        val chUfcFightNight = makeChannel(616L, "ESPN", tvgId = "espn.us", groupTitle = "US Sports")
        val chBkb = makeChannel(617L, "Boxing 1 | BKb 61 7PM", tvgId = "dummy-2445", groupTitle = "Live PPV & Events")

        val programs = mapOf(
            "nbcsba.us" to makeProgram("nbcsba.us", "NBA Basketball : LA Clippers at Golden State Warriors ᴸᶦᵛᵉ", "Sports", "Chase Center", sunAfternoonMs),
            "nbcsbabu.us" to makeProgram("nbcsbabu.us", "Dubs Talk Live ᴸᶦᵛᵉ", "Sports", "Postgame talk", sunAfternoonMs),
            "skysportsf1.uk" to makeProgram("skysportsf1.uk", "Formula 1 GP Qatar: Race", "Sports", "Lusail International Circuit", sunAfternoonMs),
            "nflredzone.us" to makeProgram("nflredzone.us", "Every Sunday Afternoon", "Sports", "7 hours of commercial free football", sunAfternoonMs),
            "ktvu.us" to makeProgram("ktvu.us", "NFL Football : San Francisco 49ers at Seattle Seahawks", "Sports", "NFC West clash", sunAfternoonMs),
            "padres.mlb" to makeProgram("padres.mlb", "MLB Baseball : Dodgers at San Diego Padres ᴸᶦᵛᵉ", "Sports", "Petco Park", sunAfternoonMs),
            "yes.us" to makeProgram("yes.us", "MLB Baseball : Boston Red Sox at New York Yankees ᴸᶦᵛᵉ", "Sports", "Yankee Stadium", sunAfternoonMs),
            "nhl.us" to makeProgram("nhl.us", "NHL Hockey : Rangers at Bruins ᴸᶦᵛᵉ", "Sports", "TD Garden", sunAfternoonMs),
            "sec.us" to makeProgram("sec.us", "College Football : Alabama at Auburn ᴸᶦᵛᵉ", "Sports", "Iron Bowl", sunAfternoonMs),
            "tennis.us" to makeProgram("tennis.us", "ATP Tennis : Alcaraz vs Sinner ᴸᶦᵛᵉ", "Sports", "Center Court", sunAfternoonMs),
            "kpix.us" to makeProgram("kpix.us", "Masters Tournament : Final Round ᴸᶦᵛᵉ", "Sports", "Augusta National", sunAfternoonMs),
            "golfchannel.us" to makeProgram("golfchannel.us", "PGA Tour Golf : The RSM Classic ᴸᶦᵛᵉ", "Sports", "Sea Island", sunAfternoonMs),
            "dummy-2440" to makeProgram("dummy-2440", "UFC 334: Gane vs Hokit ᴸᶦᵛᵉ", "Sports", "Heavyweight Main Event PPV", sunAfternoonMs),
            "tntboxoffice.uk" to makeProgram("tntboxoffice.uk", "Boxing PPV: Canelo Alvarez vs Terence Crawford ᴸᶦᵛᵉ", "Sports", "Undisputed Championship", sunAfternoonMs),
            "espn.us" to makeProgram("espn.us", "UFC Fight Night: Prelims ᴸᶦᵛᵉ", "Sports", "APEX Arena", sunAfternoonMs)
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(
                chWarriorsBayArea,
                chDubsTalk,
                chSkyF1,
                chRedzone,
                chLpNba,
                chFoxSf,
                chPadres,
                chYankees,
                chNhl,
                chNcaa,
                chTennis,
                chCbsMasters,
                chGolfRegular,
                chUfcPpv,
                chBoxingPpv,
                chRealBoxingPpv,
                chUfcFightNight,
                chBkb
            ),
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = sunAfternoonMs,
            limit = 16,
            timeZone = nyTz,
            homeMarket = HomeRecommendationEngine.MARKET_BAY_AREA
        )

        val byId = picks.associateBy { it.channel.id }
        assertEquals("LIVE NBA", byId[chWarriorsBayArea.id]?.badgeText)
        assertFalse(byId[chDubsTalk.id]?.badgeText == "LIVE NBA")
        assertEquals("LIVE F1", byId[chSkyF1.id]?.badgeText)
        assertEquals("LIVE MAJOR", byId[chCbsMasters.id]?.badgeText)
        assertEquals("LIVE PPV", byId[chUfcPpv.id]?.badgeText)
        assertEquals("LIVE PPV", byId[chRealBoxingPpv.id]?.badgeText)
        assertEquals("LIVE NFL", byId[chRedzone.id]?.badgeText)
        assertEquals("LIVE NFL", byId[chFoxSf.id]?.badgeText)
        assertEquals("LIVE MLB", byId[chPadres.id]?.badgeText)
        assertEquals("LIVE MLB", byId[chYankees.id]?.badgeText)
        assertEquals("LIVE TENNIS", byId[chTennis.id]?.badgeText)
        assertEquals("LIVE NBA", byId[chLpNba.id]?.badgeText)

        // Stale dummy PPV channel without EPG, non-major golf, non-PPV UFC Fight Night, BKb, NHL, and NCAA must NOT appear
        assertFalse(byId.containsKey(chBoxingPpv.id))
        assertFalse(byId.containsKey(chGolfRegular.id))
        assertFalse(byId.containsKey(chUfcFightNight.id))
        assertFalse(byId.containsKey(chBkb.id))
        assertFalse(byId.containsKey(chNhl.id))
        assertFalse(byId.containsKey(chNcaa.id))
    }

    @Test
    fun rejectsStaleDummyPpvChannelsAndCombatReplays() {
        val satNightMs = calMs(2026, Calendar.DECEMBER, 5, 22, 0)

        val chStaleCaneloNoEpg = makeChannel(701L, "Boxing 3 | Canelo vs Mbilli UK 2:00pm", tvgId = "dummy-2447", groupTitle = "Live PPV & Events")
        val chStaleCaneloEcho = makeChannel(702L, "Boxing 4 | Canelo vs Mbilli UK 2:00pm", tvgId = "dummy-2448", groupTitle = "Live PPV & Events")
        val chStaleJoshuaEcho = makeChannel(703L, "Boxing 7: Jake Paul vs Anthony Joshua", tvgId = "dummy-2451", groupTitle = "Live PPV & Events")
        val chUfc247 = makeChannel(704L, "UFC Network 24/7", tvgId = "UFC24_7.us", groupTitle = "US Sports")
        val chUfcReloaded = makeChannel(705L, "CBS Sports Network", tvgId = "cbssportsnetwork.us", groupTitle = "US Sports")
        val chBoxingIn60 = makeChannel(706L, "NBC Sports California", tvgId = "nbcsportscalifornia.us", groupTitle = "US Sports")
        val chRealUfcPpv = makeChannel(707L, "US: BOX OFFICE 4K", tvgId = "dummy-2440", groupTitle = "Live PPV & Events")
        val chRealBoxingPpv = makeChannel(708L, "TNT Sports Box Office", tvgId = "tntboxoffice.uk", groupTitle = "Live PPV & Events")

        val programs = mapOf(
            "dummy-2448" to makeProgram(
                "dummy-2448",
                "Boxing 4 | Canelo vs Mbilli UK 2:00pm",
                "Sports",
                "Provider channel listing. Event duration and live status are not verified by this listing.",
                satNightMs
            ),
            "dummy-2451" to makeProgram(
                "dummy-2451",
                "Boxing 7: Jake Paul vs Anthony Joshua",
                "Sports",
                "",
                satNightMs
            ),
            "ufc24_7.us" to makeProgram("UFC24_7.us", "UFC 269: Oliveira vs Poirier", "Sports", "UFC replay.", satNightMs),
            "cbssportsnetwork.us" to makeProgram(
                "cbssportsnetwork.us",
                "UFC Reloaded - UFC 323: Dvalishvili vs Yan 2",
                "Sports",
                "The replay of UFC pay-per-views.",
                satNightMs
            ),
            "nbcsportscalifornia.us" to makeProgram(
                "nbcsportscalifornia.us",
                "Fight Sports: In 60 - Tyson Fury vs. Vladimir Klitschko",
                "Sports",
                "Cut down versions of boxing matches.",
                satNightMs
            ),
            "dummy-2440" to makeProgram("dummy-2440", "UFC 334: Gane vs Hokit ᴸᶦᵛᵉ", "Sports", "Heavyweight Main Event PPV", satNightMs),
            "tntboxoffice.uk" to makeProgram(
                "tntboxoffice.uk",
                "Boxing PPV: Canelo Alvarez vs Terence Crawford ᴸᶦᵛᵉ",
                "Sports",
                "Undisputed World Championship",
                satNightMs
            )
        )

        val picks = HomeRecommendationEngine.buildTopPicks(
            channels = listOf(
                chStaleCaneloNoEpg,
                chStaleCaneloEcho,
                chStaleJoshuaEcho,
                chUfc247,
                chUfcReloaded,
                chBoxingIn60,
                chRealUfcPpv,
                chRealBoxingPpv
            ),
            nowByTvgId = programs,
            watchHistory = emptyList(),
            favoriteChannels = emptyList(),
            recentChannels = emptyList(),
            nowMs = satNightMs,
            limit = 12,
            timeZone = nyTz
        )

        val byId = picks.associateBy { it.channel.id }
        assertFalse(byId.containsKey(chStaleCaneloNoEpg.id))
        assertFalse(byId.containsKey(chStaleCaneloEcho.id))
        assertFalse(byId.containsKey(chStaleJoshuaEcho.id))
        assertFalse(byId.containsKey(chUfc247.id))
        assertFalse(byId.containsKey(chUfcReloaded.id))
        assertFalse(byId.containsKey(chBoxingIn60.id))
        assertEquals("LIVE PPV", byId[chRealUfcPpv.id]?.badgeText)
        assertEquals("LIVE PPV", byId[chRealBoxingPpv.id]?.badgeText)
    }
}
