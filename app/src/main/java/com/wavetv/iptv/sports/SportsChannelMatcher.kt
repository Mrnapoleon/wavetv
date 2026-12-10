package com.wavetv.iptv.sports

import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.recommendation.HomeRecommendationEngine
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

object SportsChannelMatcher {

    private val NFL_TEAM_CITY_HINTS: Map<String, String> = mapOf(
        "ARI" to "phoenix",
        "ATL" to "atlanta",
        "BAL" to "baltimore",
        "BUF" to "buffalo",
        "CAR" to "charlotte",
        "CHI" to "chicago",
        "CIN" to "cincinnati",
        "CLE" to "cleveland",
        "DAL" to "dallas",
        "DEN" to "denver",
        "DET" to "detroit",
        "GB" to "green bay",
        "HOU" to "houston",
        "IND" to "indianapolis",
        "JAX" to "jacksonville",
        "KC" to "kansas city",
        "LV" to "las vegas",
        "LAR" to "los angeles",
        "LA" to "los angeles",
        "LAC" to "los angeles",
        "MIA" to "miami",
        "MIN" to "minneapolis",
        "NE" to "boston",
        "NO" to "new orleans",
        "NYG" to "new york",
        "NYJ" to "new york",
        "PHI" to "philadelphia",
        "PIT" to "pittsburgh",
        "SF" to "san francisco",
        "SEA" to "seattle",
        "TB" to "tampa",
        "TEN" to "nashville",
        "WSH" to "washington",
        "WAS" to "washington"
    )

    private val SOCCER_LEAGUES = setOf(
        SportsLeague.EPL,
        SportsLeague.UCL,
        SportsLeague.LALIGA,
        SportsLeague.SERIE_A,
        SportsLeague.BUNDESLIGA,
        SportsLeague.MLS,
        SportsLeague.INTL_SOCCER
    )

    private val PLACEHOLDER_PREFIXES = listOf("no game", "no match", "no event", "dummy")
    private val GENERIC_TEAM_TAIL_WORDS = setOf(
        "city", "united", "fc", "sc", "cf", "ac",
        "athletic", "atletico", "sporting", "real", "inter",
        "club", "town", "county", "rovers", "wanderers", "albion"
    )
    private val EMPTY_SLOT_REGEX = Regex(".*[-:|]\\s*$")
    private val EVENT_CHANNEL_CUE_REGEX = Regex(
        "\\b(?:vs|v)\\.?\\s+[a-z0-9]|\\s+@\\s+[a-z0-9]",
        RegexOption.IGNORE_CASE
    )
    private val UFC_TAG_REGEX = Regex("\\bUFC\\s+\\d{2,4}\\b", RegexOption.IGNORE_CASE)

    private val PPV_EXCLUDED_KEYWORDS = listOf(
        "coachella",
        "tomorrowland",
        "thor mini",
        "usac",
        "golf",
        "wwe",
        "aew",
        "bkb",
        "bkfc",
        "bare knuckle",
        "power slap",
        "next race"
    )
    private val PPV_PREFIX_REGEX = Regex(
        "^(?:us:\\s*)?(?:(?:live\\s+)?(?:boxing|ufc|ppv|box office|live event)(?:\\s+(?:ppv|live))?)\\s*\\d*\\s*[:|\\-]\\s*",
        RegexOption.IGNORE_CASE
    )
    private val PPV_TIME_HINT_REGEX = Regex(
        "(?:\\b(?:uk|us|et|pt|est|pst)\\s+)?\\b\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)(?:\\s*(?:uk|us|et|pt|est|pst|gmt))?",
        RegexOption.IGNORE_CASE
    )
    private val PPV_TRAILING_NOISE_REGEX = Regex(
        "\\b(?:4k|uhd|hd|sd|hevc|60fps|hdr|backup|live|ppv)\\b.*$",
        RegexOption.IGNORE_CASE
    )
    private val VS_SPLIT_REGEX = Regex("\\s+(?:vs\\.?|v\\.?)\\s+", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_RUN_REGEX = Regex("[^a-z0-9]+")
    private val PROGRAM_LIVE_PREFIX_REGEX = Regex("^(?:new|live)[:\\s-]+")

    private val COMBAT_REPLAY_OR_ARCHIVE_REGEX = Regex(
        "\\b(ufc reloaded|ufc main events?|ufc unleashed|ufc ultimate insider|ufc connected|ufc embedded|" +
            "ufc countdown|dana white'?s contender|dwcs|the ultimate fighter|\\btuf\\b|pride\\s+\\d+|" +
            "fight sports:\\s*in 60|\\bin 60\\b|in this corner|united fight alliance|\\bufa\\s+\\d+|" +
            "legacy fighting alliance|\\blfa\\b|shamrock fc|dynamite fighting|dream boxing|" +
            "classic sport event|cut down versions|replay of ufc|revisit the main event|look back at|" +
            "best fights from recent|from the vault|weigh-in|press conference|prelims|early prelims|" +
            "post-fight|pre-fight|replay|repeat|rebroadcast|re-air|encore|archive|classic|highlights)\\b",
        RegexOption.IGNORE_CASE
    )

    private val BOXING_CONTEXT_REGEX = Regex(
        "\\b(boxing|box office|wbc|wba|ibf|wbo|ring magazine|undisputed|" +
            "heavyweight\\s+(?:world\\s+)?(?:title|championship)|title\\s+(?:fight|bout)|championship\\s+bout)\\b",
        RegexOption.IGNORE_CASE
    )

    private val MARQUEE_BOXING_HEADLINER_REGEX = Regex(
        "\\b(canelo(?:\\s+alvarez)?|terence\\s+crawford|oleksandr\\s+usyk|usyk|tyson\\s+fury|" +
            "anthony\\s+joshua|naoya\\s+inoue|inoue|dmitry\\s+bivol|bivol|artur\\s+beterbiev|beterbiev|" +
            "gervonta(?:\\s+davis)?|tank\\s+davis|shakur\\s+stevenson|devin\\s+haney|ryan\\s+garcia|" +
            "teofimo\\s+lopez|david\\s+benavidez|junto\\s+nakatani|jesse\\s+rodriguez|bam\\s+rodriguez)\\b",
        RegexOption.IGNORE_CASE
    )

    private val LIVE_EPG_MARKER_REGEX = Regex("\\b(live|ppv\\s+live)\\b", RegexOption.IGNORE_CASE)

    private fun normalizeCombatComparisonText(raw: String): String {
        return raw
            .replace("ᴸᶦᵛᵉ", "")
            .replace("ᴺᵉʷ", "")
            .lowercase(Locale.US)
            .replace(PROGRAM_LIVE_PREFIX_REGEX, "")
            .replace(NON_ALNUM_RUN_REGEX, " ")
            .trim()
    }

    internal fun isEchoOrUnverifiedDummyEpg(channel: ChannelEntity, program: EpgProgramEntity): Boolean {
        val descLower = program.description.lowercase(Locale.US)
        if (descLower.contains("provider channel listing") ||
            descLower.contains("live status are not verified")
        ) {
            return true
        }
        val tvgLower = channel.tvgId.trim().lowercase(Locale.US)
        if (tvgLower.startsWith("dummy-") || tvgLower.startsWith("dsx-dummy")) {
            val normTitle = normalizeCombatComparisonText(program.title)
            val normChannel = normalizeCombatComparisonText(channel.name)
            if (normTitle.isBlank() || normTitle == normChannel) {
                return true
            }
        }
        return false
    }

    internal fun isCombatReplayOrArchiveChannelOrProgram(
        channel: ChannelEntity,
        program: EpgProgramEntity? = null
    ): Boolean {
        val tvgLower = channel.tvgId.trim().lowercase(Locale.US)
        val chLower = channel.name.trim().lowercase(Locale.US)
        if (tvgLower == "ufc24_7.us" ||
            chLower.startsWith("ufc network") ||
            chLower.contains("24/7")
        ) {
            return true
        }
        if (program != null) {
            val progText = "${program.title} ${program.description}"
            if (COMBAT_REPLAY_OR_ARCHIVE_REGEX.containsMatchIn(progText)) {
                return true
            }
        }
        return false
    }

    private fun hasWholeToken(textLower: String, tokens: List<String>): Boolean {
        for (tok in tokens) {
            if (tok.length >= 4) {
                val pat = Regex("\\b" + Regex.escape(tok) + "\\b")
                if (pat.containsMatchIn(textLower)) return true
            }
        }
        return false
    }

    fun normalizeDisplayColorHex(
        primary: String?,
        alternate: String?,
        fallback: String
    ): String {
        fun cleanHex(raw: String?): String? {
            val s = raw.orEmpty().trim().removePrefix("#").lowercase()
            if (s.length != 6 || !s.all { it in '0'..'9' || it in 'a'..'f' }) return null
            return s
        }

        fun isTooExtreme(hex6: String): Boolean {
            val r = hex6.substring(0, 2).toInt(16)
            val g = hex6.substring(2, 4).toInt(16)
            val b = hex6.substring(4, 6).toInt(16)
            val lum = (0.299 * r + 0.587 * g + 0.114 * b)
            return lum < 22.0 || lum > 228.0
        }

        val p = cleanHex(primary)
        val a = cleanHex(alternate)
        val fb = cleanHex(fallback) ?: "1F2937"
        return when {
            p != null && !isTooExtreme(p) -> "#$p"
            a != null && !isTooExtreme(a) -> "#$a"
            p != null -> "#$p"
            else -> "#$fb"
        }
    }

    fun matchChannels(
        fixture: SportsFixture,
        channels: List<ChannelEntity>,
        programsByTvgLower: Map<String, List<EpgProgramEntity>>,
        homeMarket: String,
        maxFeeds: Int = 10
    ): List<MatchedChannelFeed> {
        if (channels.isEmpty()) return emptyList()

        val matches = LinkedHashMap<Long, MatchedChannelFeed>()
        val marketTrimmed = homeMarket.trim()
        val isBayArea = marketTrimmed.equals(HomeRecommendationEngine.MARKET_BAY_AREA, ignoreCase = true)
        val isSanDiego = marketTrimmed.equals(HomeRecommendationEngine.MARKET_SAN_DIEGO, ignoreCase = true)
        val homeLocalsGroup = when {
            isBayArea -> "bay area locals"
            isSanDiego -> "san diego locals"
            else -> "us locals"
        }
        val away = fixture.awayTeam
        val home = fixture.homeTeam
        val awayHints = teamSearchTokens(away)
        val homeHints = teamSearchTokens(home)
        val winStart = fixture.startTimeMs - 45 * 60_000L
        val winEnd = fixture.startTimeMs + 210 * 60_000L
        val ufcTagLower = UFC_TAG_REGEX.find(fixture.title)?.value?.lowercase(Locale.US)

        fun recordCandidate(ch: ChannelEntity, label: String, baseScore: Int) {
            val chLow = ch.name.lowercase()
            var adjusted = baseScore
            if (chLow.contains("(backup)") || chLow.contains("[backup]")) {
                adjusted -= 6
            }
            if (chLow.contains("san francisco hd") ||
                chLow.contains("bay area hd") ||
                chLow.contains("san diego hd") ||
                chLow.contains("8k") ||
                chLow.contains("4k") ||
                chLow.contains("uhd") ||
                chLow.contains("ᵁᴴᴰ")
            ) {
                adjusted += 3
            } else if (chLow.contains("60fps")) {
                adjusted += 2
            } else if (chLow.contains("hd") || chLow.contains("ᴴᴰ")) {
                adjusted += 1
            }
            if (chLow.contains("8k exclusive")) {
                adjusted += 2
            }
            val existing = matches[ch.id]
            if (existing == null || adjusted > existing.score) {
                matches[ch.id] = MatchedChannelFeed(
                    channel = ch,
                    feedLabel = label,
                    score = adjusted
                )
            }
        }

        for (ch in channels) {
            if (ch.isHidden) continue
            val chName = ch.name.trim()
            val chLow = chName.lowercase()
            val grpLow = ch.groupTitle.lowercase()
            val tvgLow = ch.tvgId.trim().lowercase()
            if (chName.startsWith("#") || chName.startsWith(":")) continue
            if (tvgLow == "local.gr" || tvgLow.startsWith("dsx-dummy")) continue
            if (tvgLow.startsWith("dummy-") && grpLow != "live ppv & events") continue
            if (grpLow == "live ppv & events" && (EMPTY_SLOT_REGEX.matches(chName) || chLow.startsWith("next race"))) continue
            if (PLACEHOLDER_PREFIXES.any { chLow.contains(it) }) continue
            if (chLow.contains("replay") && grpLow == "nfl sunday ticket") continue
            if (grpLow == "nfl sunday ticket" && fixture.league != SportsLeague.NFL) continue

            val isHomeLocal = grpLow == homeLocalsGroup

            // 1. Exact overlapping EPG program check
            val progs = programsByTvgLower[tvgLow].orEmpty()
            val epgHit = if (progs.isNotEmpty() && fixture.startTimeMs > 0L) {
                progs.any { p ->
                    p.endTimeMs >= winStart && p.startTimeMs <= winEnd &&
                        !isEchoOrUnverifiedDummyEpg(ch, p) &&
                        (fixture.league != SportsLeague.COMBAT_PPV || !isCombatReplayOrArchiveChannelOrProgram(ch, p)) &&
                        epgMatchesFixture(p, fixture, awayHints, homeHints, ufcTagLower)
                }
            } else {
                false
            }
            if (epgHit) {
                val isUclClubSlot = fixture.league == SportsLeague.UCL &&
                    (tvgLow.endsWith(".epl") || tvgLow.endsWith(".laliga"))
                val lbl = when {
                    isHomeLocal -> "Local TV • EPG Match"
                    isUclClubSlot -> "${ch.groupTitle} • Club Slot"
                    else -> "${ch.groupTitle} • EPG Match"
                }
                val baseScore = if (isUclClubSlot) 94 else 100
                recordCandidate(ch, lbl, baseScore)
            }

            val isEventNamedCh = EVENT_CHANNEL_CUE_REGEX.containsMatchIn(chName)
            val bcastsLower = fixture.broadcasts.map { it.lowercase() }

            // 2. League-specific deterministic channel mapping
            when (fixture.league) {
                SportsLeague.NBA -> {
                    if (grpLow == "nba league pass") {
                        val awayHit = hasWholeToken(chLow, awayHints)
                        val homeHit = hasWholeToken(chLow, homeHints)
                        if (awayHit && homeHit) {
                            recordCandidate(ch, "NBA League Pass Live", 96)
                        } else if (!isEventNamedCh) {
                            if (homeHit) recordCandidate(ch, "Home Feed • League Pass", 90)
                            else if (awayHit) recordCandidate(ch, "Away Feed • League Pass", 88)
                        }
                    }
                }

                SportsLeague.F1 -> {
                    if (tvgLow == "skysportsf1.uk" || chLow.contains("sky sports f1")) {
                        recordCandidate(ch, "Sky Sports F1", 98)
                    } else if ((chLow.contains("formula 1") || chLow.contains("f1 ") || chLow.startsWith("f1")) &&
                        !chLow.startsWith("next race")
                    ) {
                        recordCandidate(ch, "Formula 1 Feed", 94)
                    } else if (bcastsLower.any { it == "espn" } && (chLow == "espn" || chLow == "espn (backup)")) {
                        recordCandidate(ch, "ESPN", 93)
                    } else if (bcastsLower.any { it.contains("espn2") || it.contains("espn 2") } &&
                        (chLow == "espn 2" || chLow == "espn2")
                    ) {
                        recordCandidate(ch, "ESPN 2", 91)
                    } else if (bcastsLower.any { it.contains("abc") } && isHomeLocal && chLow.contains("abc")) {
                        recordCandidate(ch, "Local ABC", 90)
                    }
                }

                SportsLeague.GOLF_MAJORS -> {
                    val tourneyKeyword = golfMajorKeyword(fixture.title)
                    when {
                        grpLow == "live ppv & events" && chLow.contains("golf") &&
                            tourneyKeyword != null && chLow.contains(tourneyKeyword) ->
                            recordCandidate(ch, "Featured Groups", 96)
                        bcastsLower.any { it.contains("cbs") } && isHomeLocal && chLow.contains("cbs") ->
                            recordCandidate(ch, "Local CBS", 98)
                        bcastsLower.any { it.contains("nbc") } && isHomeLocal && chLow.contains("nbc") ->
                            recordCandidate(ch, "Local NBC", 98)
                        bcastsLower.any { it == "espn" || it.contains("espn+") } && (chLow == "espn" || chLow == "espn (backup)") ->
                            recordCandidate(ch, "ESPN", 96)
                        tvgLow == "golfchannel.us" || chLow == "golf channel" ->
                            recordCandidate(ch, "Golf Channel", 95)
                        tvgLow == "skysportsgolf.uk" || chLow.contains("sky sports golf") ->
                            recordCandidate(ch, "Sky Sports Golf", 94)
                        bcastsLower.any { it == "usa" || it.contains("usa net") } &&
                            (chLow == "usa" || chLow.contains("usa network")) ->
                            recordCandidate(ch, "USA Network", 93)
                        chLow.contains("sky sports main event") ->
                            recordCandidate(ch, "Sky Sports Main Event", 90)
                    }
                }

                SportsLeague.COMBAT_PPV -> {
                    if (isCombatReplayOrArchiveChannelOrProgram(ch)) {
                        // Never map archival 24/7 UFC/combat replay channels to live PPV fixtures
                    } else {
                        val awayHit = hasWholeToken(chLow, awayHints)
                        val homeHit = hasWholeToken(chLow, homeHints)
                        val isUfc = fixture.id.startsWith("UFC_") || ufcTagLower != null ||
                            fixture.title.contains("ufc", ignoreCase = true)
                        when {
                            (awayHit && homeHit) || (ufcTagLower != null && chLow.contains(ufcTagLower)) ->
                                recordCandidate(ch, "Live PPV Feed", 99)
                            !isEventNamedCh &&
                                (grpLow == "live ppv & events" || chLow.contains("boxing") || chLow.contains("ufc") || chLow.contains("ppv")) &&
                                (awayHit || homeHit) ->
                                recordCandidate(ch, "Live PPV Feed", 95)
                            chLow.contains("box office") ->
                                recordCandidate(ch, "PPV Box Office", 93)
                            isUfc && (tvgLow == "tntultimate.uk" || chLow.contains("tnt sports ultimate")) ->
                                recordCandidate(ch, "TNT Sports Ultimate", 91)
                            isUfc && (tvgLow == "tntsports1.uk" || chLow == "tnt sports 1") ->
                                recordCandidate(ch, "TNT Sports 1", 89)
                            isUfc && bcastsLower.any { it.contains("espn") } && (chLow == "espn" || chLow == "espn (backup)") ->
                                recordCandidate(ch, "ESPN", 88)
                        }
                    }
                }

                SportsLeague.MLB -> {
                    val awayHit = hasWholeToken(chLow, awayHints)
                    val homeHit = hasWholeToken(chLow, homeHints)
                    if (grpLow == "mlb.tv" && awayHit && homeHit) {
                        recordCandidate(ch, "MLB.tv Live", 96)
                    } else if (grpLow == "mlb.tv" && !isEventNamedCh && (homeHit || awayHit)) {
                        recordCandidate(ch, "MLB.tv Feed", 89)
                    }
                }

                SportsLeague.TENNIS -> {
                    if (tvgLow.contains("tennischannel") || chLow.contains("tennis channel")) {
                        recordCandidate(ch, "Tennis Channel", 98)
                    } else if (tvgLow.contains("skysportstennis") || chLow.contains("sky sports tennis")) {
                        recordCandidate(ch, "Sky Sports Tennis", 93)
                    }
                }

                SportsLeague.NFL -> {
                    val awayCity = NFL_TEAM_CITY_HINTS[away?.abbreviation.orEmpty()]
                    val homeCity = NFL_TEAM_CITY_HINTS[home?.abbreviation.orEmpty()]
                    val homeTeamInMarket = when {
                        isBayArea -> away?.abbreviation == "SF" || home?.abbreviation == "SF"
                        isSanDiego -> away?.abbreviation in setOf("LAC", "LAR", "LA") || home?.abbreviation in setOf("LAC", "LAR", "LA")
                        else -> false
                    }

                    val isNbcGame = bcastsLower.any { it == "nbc" || it.contains("peacock") }
                    val isFoxGame = bcastsLower.any { it.contains("fox") }
                    val isCbsGame = bcastsLower.any { it.contains("cbs") }
                    val isEspnGame = bcastsLower.any { it.contains("espn") }
                    val isAbcGame = bcastsLower.any { it.contains("abc") }
                    val isNflNet = bcastsLower.any { it.contains("nfl") }
                    val isPrime = bcastsLower.any { it.contains("prime") || it.contains("amazon") }

                    if (isNbcGame) {
                        if (isHomeLocal && chLow.contains("nbc")) {
                            recordCandidate(ch, "Local NBC", 97)
                        } else if (chLow.startsWith("sunday night football")) {
                            recordCandidate(ch, "SNF National Feed", 91)
                        } else if (chLow.contains("sky sports main event")) {
                            recordCandidate(ch, "Sky Sports Main Event", 89)
                        } else if (chLow == "sky sports nfl") {
                            recordCandidate(ch, "Sky Sports NFL", 87)
                        }
                    }

                    if (isEspnGame || isAbcGame) {
                        if (chLow == "espn" || chLow == "espn (backup)") {
                            recordCandidate(ch, "ESPN", if (isEspnGame) 97 else 93)
                        } else if (isHomeLocal && chLow.contains("abc")) {
                            recordCandidate(ch, "Local ABC", if (isAbcGame) 95 else 86)
                        } else if (chLow == "sky sports nfl") {
                            recordCandidate(ch, "Sky Sports NFL", 87)
                        }
                    }

                    if (isNflNet && chLow.startsWith("nfl network")) {
                        recordCandidate(ch, "NFL Network", 96)
                    }

                    if (isPrime && (chLow.contains("thursday night") || chLow == "sky sports nfl" || chLow.contains("sky sports main event"))) {
                        recordCandidate(ch, "Prime / Sky NFL", 91)
                    }

                    if (isFoxGame || isCbsGame) {
                        val prefix = if (isFoxGame && !isCbsGame) "fox" else if (isCbsGame && !isFoxGame) "cbs" else ""
                        if (homeTeamInMarket && isHomeLocal && (prefix.isEmpty() || chLow.contains(prefix))) {
                            recordCandidate(ch, "Local Market Broadcast", 97)
                        }
                        if (grpLow == "nfl sunday ticket") {
                            val prefixMatches = prefix.isEmpty() || chLow.startsWith(prefix)
                            if (prefixMatches && homeCity != null && chLow.contains(homeCity)) {
                                recordCandidate(ch, "${home?.abbreviation ?: "Home"} Market Affiliate", 93)
                            } else if (prefixMatches && awayCity != null && chLow.contains(awayCity)) {
                                recordCandidate(ch, "${away?.abbreviation ?: "Away"} Market Affiliate", 91)
                            }
                        }
                    }

                    if (tvgLow == "nflredzone.us" && (isFoxGame || isCbsGame || isSundayLocal(fixture.startTimeMs))) {
                        recordCandidate(ch, "NFL RedZone", 78)
                    }
                }

                in SOCCER_LEAGUES -> {
                    val awayHit = hasWholeToken(chLow, awayHints)
                    val homeHit = hasWholeToken(chLow, homeHints)
                    if (awayHit && homeHit) {
                        val (lbl, score) = when {
                            chLow.contains("8k exclusive") -> "8K Exclusive Live" to 104
                            chLow.startsWith("live |") -> "Live Match Feed" to 103
                            chLow.contains("paramount+") -> "Paramount+ Live" to 102
                            else -> ch.groupTitle to 102
                        }
                        recordCandidate(ch, lbl, score)
                    } else if (!isEventNamedCh &&
                        (grpLow.contains("international") || grpLow.contains("ppv") || grpLow.contains("soccer") || grpLow.contains("mls")) &&
                        (awayHit || homeHit)
                    ) {
                        recordCandidate(ch, ch.groupTitle, 91)
                    }
                }

                else -> Unit
            }

            // 3. National Broadcast string fallback
            if (fixture.broadcasts.isNotEmpty() && !epgHit) {
                for (bcast in fixture.broadcasts) {
                    val bl = bcast.lowercase().trim()
                    when {
                        bl == "espn" && chLow == "espn" -> recordCandidate(ch, "ESPN Broadcast", 84)
                        bl == "espn2" && (chLow == "espn 2" || chLow == "espn2") -> recordCandidate(ch, "ESPN 2", 84)
                        bl.contains("espn deportes") && chLow.contains("espn deportes") -> recordCandidate(ch, "ESPN Deportes", 85)
                        bl.contains("bein") && chLow.contains("bein") -> recordCandidate(ch, "beIN Sports", 85)
                        bl.contains("cbs sports") && chLow.contains("cbs sports") -> recordCandidate(ch, "CBS Sports Network", 85)
                        bl == "nba tv" && chLow == "nba tv" -> recordCandidate(ch, "NBA TV", 84)
                        bl == "fs1" && (chLow == "fs1" || chLow.contains("fox sports 1")) -> recordCandidate(ch, "FS1", 84)
                        bl == "fs2" && (chLow == "fs2" || chLow.contains("fox sports 2")) -> recordCandidate(ch, "FS2", 84)
                        bl == "tnt" && (chLow == "tnt" || chLow.startsWith("tnt ")) -> recordCandidate(ch, "TNT", 83)
                        bl == "tbs" && (chLow == "tbs" || chLow.startsWith("tbs ")) -> recordCandidate(ch, "TBS", 83)
                        (bl == "usa" || bl == "usa net") && (chLow == "usa" || chLow.contains("usa network")) ->
                            recordCandidate(ch, "USA Network", 84)
                        (bl.contains("golf chnl") || bl.contains("golf channel")) &&
                            (tvgLow == "golfchannel.us" || chLow == "golf channel") ->
                            recordCandidate(ch, "Golf Channel", 85)
                        bl.contains("tennis") && chLow.contains("tennis channel") ->
                            recordCandidate(ch, "Tennis Channel", 96)
                        bl == "abc" && isHomeLocal && chLow.contains("abc") -> recordCandidate(ch, "Local ABC", 82)
                        bl == "cbs" && isHomeLocal && chLow.contains("cbs") -> recordCandidate(ch, "Local CBS", 82)
                        bl == "nbc" && isHomeLocal && chLow.contains("nbc") -> recordCandidate(ch, "Local NBC", 82)
                        bl == "fox" && isHomeLocal && chLow.contains("fox") -> recordCandidate(ch, "Local FOX", 82)
                    }
                }
            }
        }

        return matches.values
            .sortedWith(
                compareByDescending<MatchedChannelFeed> { it.score }
                    .thenBy { it.channel.channelNumber }
            )
            .take(maxFeeds)
    }

    /**
     * Synthesizes deduplicated marquee Boxing PPV event cards strictly from verified,
     * non-echo live EPG programs (when ESPN has no boxing scoreboard). Static `dummy-*`
     * channel names and archival/replay shows are never trusted.
     */
    fun synthesizePpvFixtures(
        channels: List<ChannelEntity>,
        programsByTvgLower: Map<String, List<EpgProgramEntity>>,
        nowMs: Long,
        existingFixtures: List<SportsFixture>
    ): List<SportsFixture> {
        if (channels.isEmpty() || programsByTvgLower.isEmpty()) return emptyList()

        val existingCombat = existingFixtures.filter { it.league == SportsLeague.COMBAT_PPV }
        val todayKey = SportsScheduleRepository.formatLocalDateKey(nowMs)
        val upcomingHorizonMs = nowMs + 12 * 3600_000L

        data class Bucket(
            val dedupeKey: String,
            val f1: String,
            val f2: String,
            val timeHints: MutableList<String> = ArrayList(),
            var earliestStartMs: Long = Long.MAX_VALUE,
            var anyLiveNow: Boolean = false
        )

        val buckets = LinkedHashMap<String, Bucket>()

        for (ch in channels) {
            if (ch.isHidden) continue
            val name = ch.name.trim()
            val chLow = name.lowercase(Locale.US)
            val tvgLow = ch.tvgId.trim().lowercase(Locale.US)

            if (name.startsWith("#") || name.startsWith(":")) continue
            if (tvgLow.isEmpty() || tvgLow == "local.gr" || tvgLow.startsWith("dsx-dummy")) continue
            if (EMPTY_SLOT_REGEX.matches(name)) continue
            if (PLACEHOLDER_PREFIXES.any { chLow.contains(it) }) continue
            if (PPV_EXCLUDED_KEYWORDS.any { chLow.contains(it) }) continue
            if (isCombatReplayOrArchiveChannelOrProgram(ch)) continue

            val progs = programsByTvgLower[tvgLow].orEmpty()
            if (progs.isEmpty()) continue

            val normChannelName = normalizeCombatComparisonText(name)
            for (p in progs) {
                if (p.endTimeMs <= nowMs) continue
                if (p.startTimeMs > upcomingHorizonMs) continue
                val isUpcomingToday = p.startTimeMs <= nowMs ||
                    SportsScheduleRepository.formatLocalDateKey(p.startTimeMs) == todayKey
                if (!isUpcomingToday) continue

                if (isEchoOrUnverifiedDummyEpg(ch, p)) continue
                if (isCombatReplayOrArchiveChannelOrProgram(ch, p)) continue

                val titleRaw = p.title.trim()
                if (titleRaw.isBlank()) continue
                if (normalizeCombatComparisonText(titleRaw) == normChannelName) continue

                val hasExplicitLiveMarker = titleRaw.contains("ᴸᶦᵛᵉ") ||
                    LIVE_EPG_MARKER_REGEX.containsMatchIn(titleRaw) ||
                    p.category.contains("live", ignoreCase = true)
                if (!hasExplicitLiveMarker) continue

                val combinedText = "$name $titleRaw ${p.description}"
                val combinedLower = combinedText.lowercase(Locale.US)
                if (PPV_EXCLUDED_KEYWORDS.any { combinedLower.contains(it) }) continue

                // UFC PPVs come authoritatively from ESPN (`mma/ufc`); only synthesize marquee Boxing PPVs here.
                val hasBoxingContext = BOXING_CONTEXT_REGEX.containsMatchIn(combinedText)
                val hasMarqueeHeadliner = MARQUEE_BOXING_HEADLINER_REGEX.containsMatchIn("$titleRaw ${p.description}")
                if (!hasBoxingContext || !hasMarqueeHeadliner) continue

                val cleanTitle = titleRaw
                    .replace("ᴸᶦᵛᵉ", "")
                    .replace("ᴺᵉʷ", "")
                    .trim()
                    .replace(PROGRAM_LIVE_PREFIX_REGEX, "")
                    .trim()
                val strippedPrefix = PPV_PREFIX_REGEX.replace(cleanTitle, "").trim()
                val timeMatch = PPV_TIME_HINT_REGEX.find(strippedPrefix)
                val timeHint = timeMatch?.value?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                var body = if (timeMatch != null) {
                    strippedPrefix.substring(0, timeMatch.range.first)
                } else {
                    strippedPrefix
                }
                body = PPV_TRAILING_NOISE_REGEX.replace(body, "")
                    .trim(' ', '-', '|', ':', ',')
                    .replace(Regex("\\s+"), " ")

                val parts = VS_SPLIT_REGEX.split(body)
                if (parts.size != 2) continue
                val f1 = parts[0].trim(' ', '-', '|', ':', ',')
                val f2 = parts[1].trim(' ', '-', '|', ':', ',')
                if (f1.length < 3 || f2.length < 3) continue
                if (f1.equals("tbd", ignoreCase = true) || f2.equals("tbd", ignoreCase = true)) continue

                val dedupeKey = listOf(f1.lowercase(Locale.US), f2.lowercase(Locale.US))
                    .sorted()
                    .joinToString("|")

                val f1Tokens = nameSurnameTokens(f1)
                val f2Tokens = nameSurnameTokens(f2)
                val coveredByExisting = existingCombat.any { ex ->
                    val exTitleLow = ex.title.lowercase(Locale.US)
                    hasWholeToken(exTitleLow, f1Tokens) && hasWholeToken(exTitleLow, f2Tokens)
                }
                if (coveredByExisting) continue

                val bucket = buckets.getOrPut(dedupeKey) {
                    Bucket(
                        dedupeKey = dedupeKey,
                        f1 = f1,
                        f2 = f2
                    )
                }
                if (timeHint.isNotBlank()) {
                    bucket.timeHints.add(timeHint)
                }
                if (p.startTimeMs > 0L && p.startTimeMs < bucket.earliestStartMs) {
                    bucket.earliestStartMs = p.startTimeMs
                }
                if (nowMs in p.startTimeMs until p.endTimeMs) {
                    bucket.anyLiveNow = true
                }
            }
        }

        val timeFmt = SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = TimeZone.getDefault() }
        return buckets.values.map { b ->
            val abbr1 = b.f1.substringAfterLast(' ').uppercase(Locale.US).take(3).ifBlank { "F1" }
            val abbr2 = b.f2.substringAfterLast(' ').uppercase(Locale.US).take(3).ifBlank { "F2" }
            val cleanIdSuffix = b.dedupeKey.replace(Regex("[^a-z0-9]+"), "_").trim('_')
            val startMs = if (b.earliestStartMs != Long.MAX_VALUE) b.earliestStartMs else nowMs
            val dateKey = SportsScheduleRepository.formatLocalDateKey(startMs).ifBlank { todayKey }
            val detail = when {
                b.anyLiveNow -> "Live Now"
                b.timeHints.isNotEmpty() -> b.timeHints.first()
                else -> timeFmt.format(startMs)
            }

            SportsFixture(
                id = "PPV_SYNTH_$cleanIdSuffix",
                league = SportsLeague.COMBAT_PPV,
                leagueLogoUrl = SportsLeague.COMBAT_PPV.defaultLogoUrl,
                title = "${b.f1} vs ${b.f2}",
                shortTitle = "${b.f1} vs ${b.f2}",
                subtitle = "Boxing PPV Event",
                startTimeMs = startMs,
                localDateKey = dateKey,
                status = if (b.anyLiveNow) FixtureStatus.LIVE else FixtureStatus.UPCOMING,
                statusDetail = detail,
                awayTeam = SportsTeam(b.f1, b.f1, abbr1, "", "991B1B"),
                homeTeam = SportsTeam(b.f2, b.f2, abbr2, "", "1E293B"),
                broadcasts = listOf("PPV")
            )
        }
    }

    fun computePriority(
        fixture: SportsFixture,
        nowMs: Long,
        homeMarket: String,
        feedCount: Int
    ): Pair<Int, String?> {
        val statusWeight = when (fixture.status) {
            FixtureStatus.LIVE -> 1000
            FixtureStatus.UPCOMING -> {
                val diff = fixture.startTimeMs - nowMs
                when {
                    diff <= 6 * 3600_000L -> 500
                    diff <= 20 * 3600_000L -> 350
                    else -> 200
                }
            }
            FixtureStatus.FINAL -> 50
        }

        var teamBonus = 0
        var tag: String? = null

        when {
            fixture.league == SportsLeague.COMBAT_PPV -> {
                teamBonus = 175
                tag = "PPV"
            }
            fixture.league == SportsLeague.F1 -> {
                val isGrandPrixRace = fixture.sessionLabel.contains("Race", ignoreCase = true) &&
                    !fixture.sessionLabel.contains("Sprint", ignoreCase = true)
                teamBonus = if (isGrandPrixRace) 170 else 145
                tag = "F1"
            }
            fixture.league == SportsLeague.GOLF_MAJORS -> {
                teamBonus = 155
                tag = "GOLF MAJOR"
            }
            fixture.league == SportsLeague.NFL -> {
                teamBonus = 135
                tag = "NFL"
            }
            fixture.league == SportsLeague.NBA -> {
                teamBonus = 105
                tag = "NBA"
            }
            fixture.league == SportsLeague.MLB -> {
                teamBonus = 100
                tag = "MLB"
            }
            fixture.league in SOCCER_LEAGUES -> {
                teamBonus = 95
                tag = fixture.league.id
            }
            fixture.league == SportsLeague.TENNIS -> {
                teamBonus = 90
                tag = "TENNIS"
            }
            else -> {
                teamBonus = 70
                tag = fixture.league.id
            }
        }

        val playableBonus = if (feedCount > 0) 25 else 0
        return (statusWeight + teamBonus + playableBonus) to tag
    }

    private fun golfMajorKeyword(title: String): String? {
        val low = title.lowercase(Locale.US)
        return when {
            low.contains("masters") -> "masters"
            low.contains("pga championship") -> "pga championship"
            low.contains("u.s. open") || low.contains("us open") -> "u.s. open"
            low.contains("open championship") || low.contains("british open") || low == "the open" -> "the open"
            low.contains("ryder cup") -> "ryder"
            low.contains("presidents cup") -> "presidents"
            low.contains("players championship") -> "players"
            else -> null
        }
    }

    private fun nameSurnameTokens(rawName: String): List<String> {
        val out = LinkedHashSet<String>()
        val clean = rawName.lowercase(Locale.US).trim()
        if (clean.length >= 4) out.add(clean)
        val parts = clean.split(" ").filter { it.length >= 4 }
        if (parts.isNotEmpty()) out.add(parts.last())
        return out.toList()
    }

    private fun teamSearchTokens(team: SportsTeam?): List<String> {
        if (team == null) return emptyList()
        val out = LinkedHashSet<String>()
        if (team.shortName.isNotBlank()) out.add(team.shortName.lowercase())
        val words = team.name.lowercase().split(" ").filter { it.length >= 4 }
        if (words.isNotEmpty()) {
            val lastWord = words.last()
            if (lastWord !in GENERIC_TEAM_TAIL_WORDS) {
                out.add(lastWord)
            }
        }
        if (team.name.isNotBlank()) out.add(team.name.lowercase())
        return out.toList()
    }

    private fun epgMatchesFixture(
        program: EpgProgramEntity,
        fixture: SportsFixture,
        awayHints: List<String>,
        homeHints: List<String>,
        ufcTagLower: String?
    ): Boolean {
        val text = "${program.title} ${program.description}".lowercase()
        when (fixture.league) {
            SportsLeague.F1 -> {
                val hasF1 = text.contains("formula 1") || text.contains("f1") || text.contains("grand prix")
                if (!hasF1) return false
                val gpTokens = fixture.shortTitle.lowercase(Locale.US)
                    .split(" ", "-", "•")
                    .filter { it.length >= 4 && it !in setOf("grand", "prix", "formula", "airways") }
                return gpTokens.isEmpty() || gpTokens.any { text.contains(it) }
            }
            SportsLeague.GOLF_MAJORS -> {
                val kw = golfMajorKeyword(fixture.title) ?: return false
                if (kw == "u.s. open" || kw == "the open") {
                    return text.contains(kw) && (text.contains("golf") || text.contains("pga"))
                }
                return text.contains(kw)
            }
            SportsLeague.COMBAT_PPV -> {
                if (ufcTagLower != null && text.contains(ufcTagLower)) return true
                return hasWholeToken(text, awayHints) && hasWholeToken(text, homeHints)
            }
            SportsLeague.TENNIS -> {
                val hasTennis = text.contains("tennis") || text.contains("atp") || text.contains("wta") ||
                    text.contains("wimbledon") || text.contains("us open") || text.contains("australian open") ||
                    text.contains("roland garros")
                if (hasWholeToken(text, awayHints) && hasWholeToken(text, homeHints)) return true
                val tourKeyword = fixture.subtitle.substringAfter("•", "").substringBefore("•").trim().lowercase()
                return hasTennis && tourKeyword.length >= 4 && text.contains(tourKeyword)
            }
            else -> {
                val awayHit = hasWholeToken(text, awayHints)
                val homeHit = hasWholeToken(text, homeHints)
                return awayHit && homeHit
            }
        }
    }

    private fun isSundayLocal(epochMs: Long): Boolean {
        if (epochMs <= 0L) return false
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = epochMs }
        return cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
    }
}
