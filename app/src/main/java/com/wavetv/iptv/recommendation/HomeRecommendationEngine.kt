package com.wavetv.iptv.recommendation

import com.wavetv.iptv.BuildConfig
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.local.WatchEvent
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

data class RecommendedPick(
    val channel: ChannelEntity,
    val program: EpgProgramEntity?,
    val score: Double,
    val badgeText: String,
    val reasonText: String
)

object HomeRecommendationEngine {

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val HALF_LIFE_DAYS = 14.0

    /** Home market codes, matching `BuildConfig.DEFAULT_LOCAL_MARKET`. */
    const val MARKET_ALL = "ALL"
    const val MARKET_SAN_DIEGO = "SAN_DIEGO"
    const val MARKET_BAY_AREA = "BAY_AREA"

    // "FOX (Las Vegas)" style network affiliates whose city is NOT the home market.
    private val OUT_OF_MARKET_AFFILIATE_REGEX_SAN_DIEGO = Regex(
        "^(fox|cbs|nbc|abc|cw|pbs)\\s*\\((?!san diego)[^)]+\\)$",
        RegexOption.IGNORE_CASE
    )

    private val OUT_OF_MARKET_AFFILIATE_REGEX_BAY_AREA = Regex(
        "^(fox|cbs|nbc|abc|cw|pbs)\\s*\\((?!(?:san francisco|oakland|san jose|bay area)\\b)[^)]+\\)$",
        RegexOption.IGNORE_CASE
    )

    // Sports matchup cues:
    //  - "Lakers vs Celtics", "Lakers vs. Celtics", "Arsenal v Chelsea", "Arsenal v. Chelsea"
    //  - "Chiefs at Bills" (a word before "at"; NOT "News at 11", "Live at Five", "At Home with...")
    //  - "Lakers @ Suns" (whitespace after "@"; NOT social handles like "Follow @NFL")
    private val MATCHUP_CUE_REGEX = Regex(
        "\\b(?:vs|v)\\.?\\s+[a-z0-9]" +
            "|[a-z0-9.)]\\s+at\\s+(?!\\d)" +
            "(?!(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|noon|night|midnight|" +
            "home|the|large|last|least|first|once|dawn|dusk|sunrise|sunset|christmas|work|play|sea|war|heart)\\b)" +
            "[a-z]" +
            "|@\\s+[a-z0-9]",
        RegexOption.IGNORE_CASE
    )

    private val NFL_WORD_REGEX = Regex(
        "\\b(nfl|thursday night football|sunday night football|monday night football|pro football|redzone)\\b",
        RegexOption.IGNORE_CASE
    )

    private val MINOR_LEAGUE_EXCLUDE_REGEX = Regex(
        "\\b(g league|development league)\\b",
        RegexOption.IGNORE_CASE
    )

    // Unwanted minor/non-featured sports on Home page unless favorited: NHL, college, non-F1 motorsport, non-major golf, non-PPV combat, cricket, rugby
    private val UNWANTED_HOME_SPORT_REGEX = Regex(
        "\\b(nhl|hockey|stanley cup|nhl center ice|college football|college basketball|ncaa|march madness|" +
            "nascar|motogp|indycar|lpga|mma|bellator|wwe|aew|bkb|bkfc|bare knuckle|power slap|" +
            "rugby|cricket|darts|afc champions|j-league|k league|coachella|tomorrowland)\\b",
        RegexOption.IGNORE_CASE
    )

    private val F1_EVENT_REGEX = Regex(
        "\\b(formula 1|formula one|f1|grand prix|gp\\s+[a-z]{3,}|sky sports f1)\\b",
        RegexOption.IGNORE_CASE
    )

    private val MAJOR_GOLF_REGEX = Regex(
        "\\b(masters tournament|the masters|pga championship|u\\.?s\\.? open golf|the open championship|british open|ryder cup|presidents cup|players championship)\\b",
        RegexOption.IGNORE_CASE
    )

    private val GENERIC_GOLF_REGEX = Regex(
        "\\b(golf|pga|golfpass|golf channel|sky sports golf)\\b",
        RegexOption.IGNORE_CASE
    )

    private val MARQUEE_UFC_PPV_REGEX = Regex(
        "\\b(ufc\\s+\\d{2,4}|ufc\\s+ppv)\\b",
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

    private val COMBAT_REPLAY_OR_ARCHIVE_REGEX = Regex(
        "\\b(ufc reloaded|ufc main events?|ufc network|ufc unleashed|ufc ultimate insider|ufc connected|" +
            "ufc embedded|ufc countdown|dana white'?s contender|dwcs|contender series|the ultimate fighter|" +
            "\\btuf\\b|fight sports:\\s*in 60|\\bin 60\\b|in this corner|united fight alliance|\\bufa\\s+\\d+|" +
            "legacy fighting alliance|\\blfa\\b|shamrock fc|dynamite fighting|dream boxing|pride\\s+\\d+|" +
            "classic sport event|cut down versions|replay of ufc|revisit the main event|look back at|" +
            "best fights from recent|from the vault|weigh-in|press conference|prelims|early prelims|" +
            "post-fight|pre-fight|provider channel listing|live status are not verified)\\b",
        RegexOption.IGNORE_CASE
    )

    private val GENERIC_COMBAT_REGEX = Regex(
        "\\b(ufc|fight night|boxing|pbc|top rank|matchroom)\\b",
        RegexOption.IGNORE_CASE
    )

    private val SOCCER_WORD_REGEX = Regex(
        "\\b(premier league|epl|champions league|uefa|la liga|laliga|bundesliga|serie a|mls|world cup|copa america|gold cup|nations league|euro 20\\d\\d|hub premier)\\b",
        RegexOption.IGNORE_CASE
    )

    private val TENNIS_MATCH_REGEX = Regex(
        "\\b(tennis|atp|wta|wimbledon|us open|roland garros|french open|australian open|indian wells|miami open|laver cup|davis cup)\\b",
        RegexOption.IGNORE_CASE
    )

    private val OTHER_SPORT_WORD_REGEX = Regex(
        "\\b(nba|basketball|mlb|baseball|nhl|hockey|tennis|wimbledon|us open|atp|wta|golf|pga|lpga|formula 1|f1|grand prix|nascar|ufc|boxing|rugby|cricket)\\b",
        RegexOption.IGNORE_CASE
    )

    private val SPORTS_TOPIC_REGEX = Regex(
        "\\b(sport|sports|espn|fox sports|fs1|fs2|sky sports|tnt sports|bein|dazn|premier|nfl|nba|mlb|nhl|golf|tennis|f1|formula 1|grand prix|ufc|la liga|champions league|sportsnet)\\b",
        RegexOption.IGNORE_CASE
    )

    private val NEWS_TOPIC_REGEX = Regex(
        "\\b(news|cnn|msnbc|ms now|bbc news|fox news|cnbc|bloomberg)\\b",
        RegexOption.IGNORE_CASE
    )

    private val HOME_DIY_TOPIC_REGEX = Regex(
        "\\b(hgtv|home|magnolia|food network|cooking|house hunters)\\b",
        RegexOption.IGNORE_CASE
    )

    private val LOCALS_TOPIC_REGEX = Regex(
        "\\b(local|pbs)\\b",
        RegexOption.IGNORE_CASE
    )

    private val FOOTBALL_WORD_REGEX = Regex("\\bfootball\\b", RegexOption.IGNORE_CASE)

    private val EPL_WORD_REGEX = Regex("\\bepl\\b")
    private val UEFA_WORD_REGEX = Regex("\\buefa\\b")

    private val NBA_TOPIC_REGEX = Regex("\\b(nba|basketball)\\b", RegexOption.IGNORE_CASE)
    private val MLB_TOPIC_REGEX = Regex("\\b(mlb|baseball)\\b", RegexOption.IGNORE_CASE)
    private val NHL_TOPIC_REGEX = Regex("\\b(nhl|hockey)\\b", RegexOption.IGNORE_CASE)
    private val TENNIS_TOPIC_REGEX = Regex("\\b(tennis|wimbledon|atp|wta)\\b", RegexOption.IGNORE_CASE)
    private val GOLF_TOPIC_REGEX = Regex("\\b(golf|pga|lpga)\\b", RegexOption.IGNORE_CASE)
    private val MOTORSPORT_TOPIC_REGEX = Regex("\\b(formula 1|f1|grand prix|nascar)\\b", RegexOption.IGNORE_CASE)

    private val CHANNEL_QUALITY_TAG_REGEX =
        Regex("\\b(uhd|fhd|hd|sd|4k|60fps|hevc|raw|vip|east|west|us|uk|ca|backup)\\b")
    private val NON_ALNUM_RUN_REGEX = Regex("[^a-z0-9]+")
    private val PROGRAM_NEW_LIVE_PREFIX_REGEX = Regex("^(new|live)[:\\s-]+")

    private val placeholderChannelHints = listOf(
        "no game today",
        "no match today",
        "no event scheduled",
        "no event streaming",
        "no event today",
        "dummy"
    )

    private val fillerTitleHints = listOf(
        "paid program",
        "paid programming",
        "infomercial",
        "teleshopping",
        "home shopping",
        "shop hq",
        "sign off",
        "off air",
        "no program",
        "no information",
        "to be announced"
    )

    private val sportsStudioOrReplayHints = listOf(
        "retro",
        "classic",
        "replay",
        "reloaded",
        "rewind",
        "encore",
        "in 60",
        "unleashed",
        "embedded",
        "weigh-in",
        "post-fight",
        "pre-fight",
        "highlights",
        "gameday",
        "gamecenter",
        "game center",
        "nfl channel",
        "nfl live",
        "sportscenter",
        "first take",
        "get up",
        "undisputed",
        "coaches corner",
        "inside the nba",
        "countdown",
        "pregame",
        "postgame",
        "kickoff show",
        "preview",
        "review",
        "analysis",
        "recap",
        "wrap-up",
        "wrap up",
        "documentary",
        "30 for 30",
        "a football life",
        "hard knocks",
        "best of",
        "top 10",
        "press conference",
        "magazine",
        "scoreboard",
        "top 25",
        "nfl total access",
        "good morning football",
        "match of the day",
        "film session",
        "mic'd up",
        "tmz",
        "backstage",
        "access sportsnet",
        "lakeshow",
        "dubs talk",
        "dynasty",
        "memories",
        "stories",
        "all-access",
        "all access",
        "special"
    )

    // Must be declared after sportsStudioOrReplayHints (object init order).
    // Whole-word (optionally plural) match against the program TITLE only.
    private val SPORTS_STUDIO_OR_REPLAY_TITLE_REGEX = Regex(
        "\\b(?:" + sportsStudioOrReplayHints.joinToString("|") { Regex.escape(it) } + ")s?\\b",
        RegexOption.IGNORE_CASE
    )

    private val nflNetworkChannelHints = listOf(
        "nbc", "cbs", "fox", "espn", "abc", "nfl",
        "knsd", "kfmb", "kswb", "kgtv",
        "kntv", "kpix", "kgo", "ktvu", "bay area", "san francisco",
        "prime"
    )

    private val GENERIC_SPORT_TITLES = setOf(
        "nfl football",
        "nba basketball",
        "mlb baseball",
        "nhl hockey",
        "college football",
        "college basketball",
        "premier league",
        "la liga",
        "fa cup",
        "sports",
        "football",
        "soccer"
    )

    fun buildContextSubtitle(
        nowMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        val day = cal.get(Calendar.DAY_OF_WEEK)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return when {
            day == Calendar.SUNDAY && hour in 17..23 -> "Sunday Night Picks"
            day == Calendar.THURSDAY && hour in 17..23 -> "Thursday Night Picks"
            day == Calendar.MONDAY && hour in 17..23 -> "Monday Night Picks"
            (day == Calendar.SATURDAY || day == Calendar.SUNDAY) && hour in 6..11 -> "Weekend Morning Picks"
            (day == Calendar.SATURDAY || day == Calendar.SUNDAY) && hour in 12..16 -> "Weekend Sports & Live"
            hour in 5..10 -> "Morning News & Live"
            hour in 11..16 -> "Daytime Picks"
            hour in 17..22 -> "Primetime Picks"
            else -> "Late Night Picks"
        }
    }

    fun buildTopPicks(
        channels: List<ChannelEntity>,
        nowByTvgId: Map<String, EpgProgramEntity>,
        watchHistory: List<WatchEvent>,
        favoriteChannels: List<ChannelEntity>,
        recentChannels: List<ChannelEntity>,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 12,
        timeZone: TimeZone = TimeZone.getDefault(),
        homeMarket: String = BuildConfig.DEFAULT_LOCAL_MARKET
    ): List<RecommendedPick> {
        if (channels.isEmpty() || limit <= 0) return emptyList()
        val outOfMarketAffiliateRegex = outOfMarketAffiliateRegexFor(homeMarket)

        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        val currentDay = cal.get(Calendar.DAY_OF_WEEK)
        val currentHour = cal.get(Calendar.HOUR_OF_DAY)
        val currentBucket = timeBucket(currentHour)
        val currentWeekend = isWeekend(currentDay)
        val isFootballNightWindow = (currentDay == Calendar.THURSDAY ||
            currentDay == Calendar.SUNDAY ||
            currentDay == Calendar.MONDAY) && currentHour in 17..23
        val isSundayFootballAfternoon = currentDay == Calendar.SUNDAY && currentHour in 10..16

        // 1. Build personalized affinity tables
        val channelAffinity = HashMap<Long, Double>()
        val channelTvgAffinity = HashMap<String, Double>()
        val groupAffinity = HashMap<String, Double>()
        val topicAffinity = HashMap<String, Double>()
        val titleAffinity = HashMap<String, Double>()
        val channelWatchCount = HashMap<Long, Int>()

        val favoriteIds = favoriteChannels.map { it.id }.toSet()
        for (fav in favoriteChannels) {
            channelAffinity[fav.id] = (channelAffinity[fav.id] ?: 0.0) + 18.0
            if (fav.tvgId.isNotBlank()) {
                val key = fav.tvgId.lowercase()
                channelTvgAffinity[key] = (channelTvgAffinity[key] ?: 0.0) + 14.0
            }
            val groupKey = fav.groupTitle.lowercase()
            groupAffinity[groupKey] = (groupAffinity[groupKey] ?: 0.0) + 6.0
            for (topic in extractTopics(fav.name, fav.groupTitle, "", "")) {
                topicAffinity[topic] = (topicAffinity[topic] ?: 0.0) + 6.0
            }
        }

        recentChannels.forEachIndexed { index, ch ->
            val recencyFactor = if (ch.lastWatchedMs > 0L) {
                val ageDays = ((nowMs - ch.lastWatchedMs).coerceAtLeast(0L)) / DAY_MS.toDouble()
                exp(-ageDays * ln(2.0) / HALF_LIFE_DAYS)
            } else {
                1.0 / (index + 1)
            }
            val recentWeight = 12.0 * recencyFactor * (1.0 - (index.coerceAtMost(10) * 0.06))
            channelAffinity[ch.id] = (channelAffinity[ch.id] ?: 0.0) + recentWeight
        }

        for (event in watchHistory) {
            val ageDays = ((nowMs - event.startedAtMs).coerceAtLeast(0L)) / DAY_MS.toDouble()
            val decay = exp(-ageDays * ln(2.0) / HALF_LIFE_DAYS)
            val durationWeight = when {
                event.durationSec <= 0L -> 1.0
                event.durationSec < 15L -> 0.25
                else -> 1.0 + min(event.durationSec / 60.0, 90.0) / 15.0
            }

            val evCal = Calendar.getInstance(timeZone).apply { timeInMillis = event.startedAtMs }
            val evDay = evCal.get(Calendar.DAY_OF_WEEK)
            val evHour = evCal.get(Calendar.HOUR_OF_DAY)
            val slotBoost = if (timeBucket(evHour) == currentBucket) 1.45 else 1.0
            val dayBoost = when {
                evDay == currentDay -> 1.30
                isWeekend(evDay) == currentWeekend -> 1.12
                else -> 1.0
            }

            val totalWeight = 8.0 * decay * durationWeight * slotBoost * dayBoost
            channelAffinity[event.channelId] = (channelAffinity[event.channelId] ?: 0.0) + totalWeight
            channelWatchCount[event.channelId] = (channelWatchCount[event.channelId] ?: 0) + 1
            if (event.tvgId.isNotBlank()) {
                val key = event.tvgId.lowercase()
                channelTvgAffinity[key] = (channelTvgAffinity[key] ?: 0.0) + totalWeight * 0.85
            }
            val groupKey = event.groupTitle.lowercase()
            groupAffinity[groupKey] = (groupAffinity[groupKey] ?: 0.0) + totalWeight * 0.45

            val topics = extractTopics(
                channelName = event.channelName,
                groupTitle = event.groupTitle,
                programTitle = event.programTitle,
                programCategory = event.programCategory
            )
            for (topic in topics) {
                topicAffinity[topic] = (topicAffinity[topic] ?: 0.0) + totalWeight * 0.50
            }

            val normalizedProgramTitle = normalizeProgramTitle(event.programTitle)
            if (normalizedProgramTitle.length >= 4) {
                titleAffinity[normalizedProgramTitle] =
                    (titleAffinity[normalizedProgramTitle] ?: 0.0) + totalWeight * 0.55
            }
        }

        val hasSportsAffinity = (topicAffinity["sports"] ?: 0.0) >= 8.0 ||
            (topicAffinity["nfl"] ?: 0.0) >= 6.0 ||
            (topicAffinity["soccer"] ?: 0.0) >= 6.0 ||
            (topicAffinity["nba"] ?: 0.0) >= 6.0 ||
            (topicAffinity["motorsport"] ?: 0.0) >= 6.0

        val nowByTvgLower = HashMap<String, EpgProgramEntity>(nowByTvgId.size)
        for ((k, v) in nowByTvgId) {
            val kl = k.trim().lowercase()
            if (kl.isNotEmpty() && kl !in nowByTvgLower) {
                nowByTvgLower[kl] = v
            }
        }

        // 2. Score candidate live channels
        val candidates = ArrayList<ScoredCandidate>(channels.size)
        for (channel in channels) {
            if (channel.isHidden) continue
            val chNameTrimmed = channel.name.trim()
            val chNameLower = chNameTrimmed.lowercase()
            if (chNameLower.startsWith("###") || chNameLower.startsWith(":")) continue

            val tvgIdLower = channel.tvgId.trim().lowercase()
            val program = if (channel.tvgId.isNotBlank()) {
                nowByTvgId[channel.tvgId] ?: nowByTvgLower[tvgIdLower]
            } else {
                null
            }
            val directChannelAffinity = maxOf(
                channelAffinity[channel.id] ?: 0.0,
                if (tvgIdLower.isNotBlank()) channelTvgAffinity[tvgIdLower] ?: 0.0 else 0.0
            )
            val isUserChannel = channel.id in favoriteIds || directChannelAffinity >= 6.0

            val isVerifiedDummyPpv = tvgIdLower.startsWith("dummy-") &&
                channel.groupTitle.equals("Live PPV & Events", ignoreCase = true) &&
                !chNameLower.endsWith("-") &&
                !chNameLower.endsWith(":") &&
                !chNameLower.startsWith("next race") &&
                !isEchoOrUnverifiedDummyProgram(channel, program)
            if (tvgIdLower == "local.gr" ||
                tvgIdLower.startsWith("dsx-dummy") ||
                (tvgIdLower.startsWith("dummy-") && channel.id !in favoriteIds && !isVerifiedDummyPpv) ||
                placeholderChannelHints.any { chNameLower.contains(it) }
            ) {
                continue
            }

            val title = program?.title.orEmpty()
            val description = program?.description.orEmpty()
            val category = program?.category.orEmpty()
            val isFiller = isFillerProgram(title, description)

            // Suppress non-featured sports (NHL, NCAA, NASCAR, etc.) from Home page unless explicitly Favorited
            if (channel.id !in favoriteIds && isUnwantedHomeSport(channel, title, description, category)) {
                continue
            }

            val topics = extractTopics(channel.name, channel.groupTitle, title, "$category $description")

            val eventSignal = classifyLiveEvent(
                channel = channel,
                program = program,
                currentDay = currentDay,
                currentHour = currentHour,
                isFootballNightWindow = isFootballNightWindow,
                isSundayFootballAfternoon = isSundayFootballAfternoon,
                hasSportsAffinity = hasSportsAffinity,
                homeMarket = homeMarket
            )

            // Gate out-of-market affiliates and NFL Sunday Ticket overflow aliases
            val outOfMarketOrOverflow = isOutOfMarketOrOverflowFeed(channel, outOfMarketAffiliateRegex)
            if (outOfMarketOrOverflow && !isUserChannel && !eventSignal.isLiveFeaturedEvent) {
                if (!(eventSignal.isVerifiedLiveNflGame && isSundayFootballAfternoon)) {
                    continue
                }
            }

            var score = 0.0
            score += min(directChannelAffinity, 85.0)

            val groupBoost = min(groupAffinity[channel.groupTitle.lowercase()] ?: 0.0, 28.0)
            score += groupBoost

            var topicBoost = 0.0
            for (topic in topics) {
                topicBoost += min(topicAffinity[topic] ?: 0.0, 24.0)
            }
            score += min(topicBoost, 34.0)

            val normalizedShow = normalizeProgramTitle(title)
            if (normalizedShow.isNotBlank()) {
                score += min(titleAffinity[normalizedShow] ?: 0.0, 25.0)
            }

            score += eventSignal.marqueeBoost

            val isHomeLocal = channel.groupTitle.equals("US Locals", ignoreCase = true) ||
                channel.groupTitle.equals("San Diego Locals", ignoreCase = true) ||
                channel.groupTitle.equals("Bay Area Locals", ignoreCase = true)
            val hasPrimarySportsGroup = channel.groupTitle.equals("US Sports", ignoreCase = true) ||
                channel.groupTitle.equals("UK & International Sports", ignoreCase = true)

            if (eventSignal.marqueeBoost > 0.0) {
                when {
                    isHomeLocal -> score += 10.0
                    hasPrimarySportsGroup -> score += 6.0
                    outOfMarketOrOverflow -> score -= 10.0
                }
            } else if (isHomeLocal && program != null && !isFiller) {
                // Keep local stations relevant on cold start
                score += 10.0
            }

            // Morning / Evening news boost ONLY for home locals or users with news affinity
            if ("news" in topics &&
                (currentHour in 5..10 || currentHour in 17..22) &&
                !isFiller &&
                (isHomeLocal || directChannelAffinity >= 6.0 || (topicAffinity["news"] ?: 0.0) >= 8.0)
            ) {
                score += 10.0
            }

            // Live EPG lift only if channel has an established signal
            val hasRelevantSignal = isUserChannel ||
                isHomeLocal ||
                groupBoost > 0.0 ||
                topicBoost > 0.0 ||
                eventSignal.marqueeBoost > 0.0
            if (program != null && !isFiller && hasRelevantSignal) {
                score += 4.0
                if (category.contains("live", ignoreCase = true) ||
                    title.contains("live", ignoreCase = true) ||
                    title.contains("ᴸᶦᵛᵉ") ||
                    category.contains("new", ignoreCase = true) ||
                    title.contains("ᴺᵉʷ")
                ) {
                    score += 3.0
                }
            }

            if (channel.id in favoriteIds) {
                score += 6.0
            }

            if (isFiller) {
                score -= 70.0
            }

            val minRequiredScore = if (isUserChannel) 2.0 else 10.0
            if (score <= minRequiredScore) continue

            val badgeText = eventSignal.badgeText ?: when {
                channel.id in favoriteIds && directChannelAffinity >= 18.0 -> "FAVORITE"
                (channelWatchCount[channel.id] ?: 0) >= 2 -> "TOP CHANNEL"
                program != null -> "ON NOW"
                else -> "FOR YOU"
            }

            val reasonText = buildReasonText(
                channel = channel,
                program = program,
                eventSignal = eventSignal,
                isFavorite = channel.id in favoriteIds,
                watchCount = channelWatchCount[channel.id] ?: 0,
                directAffinity = directChannelAffinity,
                topicAffinity = topicAffinity,
                topics = topics,
                currentDay = currentDay,
                currentHour = currentHour
            )

            val dedupShowKey = normalizeProgramDedupeKey(program)

            candidates.add(
                ScoredCandidate(
                    pick = RecommendedPick(
                        channel = channel,
                        program = program,
                        score = score,
                        badgeText = badgeText,
                        reasonText = reasonText
                    ),
                    dedupChannelKey = normalizeChannelBaseName(channel.name),
                    dedupShowKey = dedupShowKey,
                    groupKey = channel.groupTitle.lowercase()
                )
            )
        }

        // 3. Sort descending, deduplicate simulcasts, and enforce group diversity
        val sorted = candidates.sortedWith(
            compareByDescending<ScoredCandidate> { it.pick.score }
                .thenByDescending { it.pick.program != null }
                .thenBy { it.pick.channel.channelNumber }
        )

        val result = ArrayList<RecommendedPick>(limit)
        val seenChannelKeys = HashSet<String>()
        val seenShowKeys = HashSet<String>()
        val groupCounts = HashMap<String, Int>()
        val deferredForDiversity = ArrayList<ScoredCandidate>()

        for (candidate in sorted) {
            if (candidate.dedupChannelKey.isNotBlank() && candidate.dedupChannelKey in seenChannelKeys) {
                continue
            }
            if (candidate.dedupShowKey.isNotBlank() && candidate.dedupShowKey in seenShowKeys) {
                continue
            }
            val currentGroupCount = groupCounts[candidate.groupKey] ?: 0
            if (currentGroupCount >= 3) {
                deferredForDiversity.add(candidate)
                continue
            }
            seenChannelKeys.add(candidate.dedupChannelKey)
            if (candidate.dedupShowKey.isNotBlank()) {
                seenShowKeys.add(candidate.dedupShowKey)
            }
            groupCounts[candidate.groupKey] = currentGroupCount + 1
            result.add(candidate.pick)
            if (result.size >= limit) break
        }

        // Backfill remaining slots if total non-duplicate channels < limit
        if (result.size < limit && deferredForDiversity.isNotEmpty()) {
            for (candidate in deferredForDiversity) {
                if (candidate.dedupChannelKey.isNotBlank() && candidate.dedupChannelKey in seenChannelKeys) {
                    continue
                }
                if (candidate.dedupShowKey.isNotBlank() && candidate.dedupShowKey in seenShowKeys) {
                    continue
                }
                seenChannelKeys.add(candidate.dedupChannelKey)
                if (candidate.dedupShowKey.isNotBlank()) {
                    seenShowKeys.add(candidate.dedupShowKey)
                }
                result.add(candidate.pick)
                if (result.size >= limit) break
            }
        }

        return result
    }

    private data class ScoredCandidate(
        val pick: RecommendedPick,
        val dedupChannelKey: String,
        val dedupShowKey: String,
        val groupKey: String
    )

    private data class LiveEventSignal(
        val marqueeBoost: Double = 0.0,
        val badgeText: String? = null,
        val label: String? = null,
        val isVerifiedLiveNflGame: Boolean = false,
        val isLiveFeaturedEvent: Boolean = false
    )

    private fun outOfMarketAffiliateRegexFor(homeMarket: String): Regex? = when {
        homeMarket.trim().equals(MARKET_BAY_AREA, ignoreCase = true) -> OUT_OF_MARKET_AFFILIATE_REGEX_BAY_AREA
        homeMarket.trim().equals(MARKET_SAN_DIEGO, ignoreCase = true) -> OUT_OF_MARKET_AFFILIATE_REGEX_SAN_DIEGO
        else -> null
    }

    private fun isOutOfMarketOrOverflowFeed(channel: ChannelEntity, outOfMarketAffiliateRegex: Regex?): Boolean {
        val trimmedName = channel.name.trim()
        if (outOfMarketAffiliateRegex != null && outOfMarketAffiliateRegex.matches(trimmedName)) {
            return true
        }
        if (channel.groupTitle.equals("NFL Sunday Ticket", ignoreCase = true)) {
            val low = trimmedName.lowercase()
            if (low.startsWith("sunday night football [") ||
                low.startsWith("monday night football [") ||
                low.startsWith("thursday night football [") ||
                low.contains("(backup)") ||
                low.contains("(uk)") ||
                low.contains("(netherlands)") ||
                low.contains("(sling)")
            ) {
                return true
            }
        }
        return false
    }

    // Title only: a live game whose description mentions e.g. "classic rivalry" keeps its live signal.
    private fun isSportsStudioOrReplay(title: String): Boolean {
        if (title.isBlank()) return false
        return SPORTS_STUDIO_OR_REPLAY_TITLE_REGEX.containsMatchIn(title)
    }

    internal fun hasMatchupCue(title: String, description: String): Boolean {
        if (title.isBlank() && description.isBlank()) return false
        return MATCHUP_CUE_REGEX.containsMatchIn(title) || MATCHUP_CUE_REGEX.containsMatchIn(description)
    }

    private fun hasLiveGameCue(title: String, description: String): Boolean {
        if (title.isBlank()) return false
        if (title.contains("ᴸᶦᵛᵉ")) return true
        val titleLower = title.lowercase()
        if (titleLower.startsWith("live:") ||
            titleLower.contains(" live:") ||
            titleLower.endsWith(" live")
        ) {
            return true
        }
        if (hasMatchupCue(title, description)) {
            return true
        }
        val combined = "$title $description".lowercase()
        return combined.contains("thursday night football") ||
            combined.contains("sunday night football") ||
            combined.contains("monday night football") ||
            combined.contains("super bowl") ||
            combined.contains("grand prix") ||
            combined.contains("fight night") ||
            combined.contains("ufc ") ||
            combined.contains("redzone")
    }

    private fun classifyLiveEvent(
        channel: ChannelEntity,
        program: EpgProgramEntity?,
        currentDay: Int,
        currentHour: Int,
        isFootballNightWindow: Boolean,
        isSundayFootballAfternoon: Boolean,
        hasSportsAffinity: Boolean,
        homeMarket: String
    ): LiveEventSignal {
        val channelLower = channel.name.lowercase()
        val groupLower = channel.groupTitle.lowercase()
        val tvgLower = channel.tvgId.trim().lowercase()

        // Priority Case B: Live matchup / RedZone channels when XMLTV EPG is absent
        if (program == null) {
            val isNonBackup = !channelLower.contains("(backup)") && !channelLower.contains("[backup]")
            if (tvgLower == "nflredzone.us" &&
                isNonBackup &&
                currentDay == Calendar.SUNDAY &&
                currentHour in 9..17
            ) {
                return LiveEventSignal(
                    marqueeBoost = 38.0,
                    badgeText = "LIVE NFL",
                    label = "NFL RedZone Sunday",
                    isVerifiedLiveNflGame = true
                )
            }
            if (groupLower == "nba league pass" &&
                isNonBackup &&
                MATCHUP_CUE_REGEX.containsMatchIn(channel.name)
            ) {
                return LiveEventSignal(
                    marqueeBoost = 28.0 + if (hasSportsAffinity) 6.0 else 0.0,
                    badgeText = "LIVE NBA",
                    label = "Live NBA Game"
                )
            }
            if (groupLower == "mlb.tv" &&
                isNonBackup &&
                MATCHUP_CUE_REGEX.containsMatchIn(channel.name)
            ) {
                return LiveEventSignal(
                    marqueeBoost = 26.0 + if (hasSportsAffinity) 6.0 else 0.0,
                    badgeText = "LIVE MLB",
                    label = "Live MLB Game"
                )
            }
            return LiveEventSignal()
        }

        val titleRaw = program.title.trim()
        val descRaw = program.description.trim()
        val catRaw = program.category.trim()
        if (isSportsStudioOrReplay(titleRaw)) {
            return LiveEventSignal()
        }

        val titleLower = titleRaw.lowercase()
        val combinedEpg = "$titleLower ${descRaw.lowercase()} ${catRaw.lowercase()}"
        val hasMatchup = hasMatchupCue(titleRaw, descRaw)
        val hasLiveCue = hasLiveGameCue(titleRaw, descRaw)

        val isCollegeOrSoccerTitle = titleLower.contains("college") ||
            titleLower.contains("ncaa") ||
            titleLower.contains("premier league") ||
            titleLower.contains("soccer") ||
            titleLower.contains("champions league") ||
            titleLower.contains("la liga") ||
            titleLower.contains("serie a") ||
            titleLower.contains("bundesliga")

        val isExplicitNflProgram = !isCollegeOrSoccerTitle && (
            NFL_WORD_REGEX.containsMatchIn(combinedEpg) ||
                (FOOTBALL_WORD_REGEX.containsMatchIn(titleRaw) &&
                    (currentDay == Calendar.SUNDAY || currentDay == Calendar.THURSDAY || currentDay == Calendar.MONDAY) &&
                    nflNetworkChannelHints.any { channelLower.contains(it) })
            )

        val isNflRedZone = (combinedEpg.contains("redzone") || tvgLower == "nflredzone.us") &&
            currentDay == Calendar.SUNDAY &&
            currentHour in 9..17

        val isConfirmedNflGame = hasMatchup ||
            titleLower.contains("thursday night football") ||
            titleLower.contains("sunday night football") ||
            titleLower.contains("monday night football") ||
            titleLower.contains("nfl football") ||
            titleLower.contains("super bowl") ||
            isNflRedZone

        if ((isExplicitNflProgram || isNflRedZone) && isConfirmedNflGame) {
            val boost = when {
                isFootballNightWindow -> 44.0
                isSundayFootballAfternoon -> 34.0
                else -> 22.0
            } + if (hasSportsAffinity) 8.0 else 0.0
            val label = when {
                currentDay == Calendar.THURSDAY && currentHour in 17..23 -> "Thursday Night Football"
                currentDay == Calendar.SUNDAY && currentHour in 17..23 -> "Sunday Night Football"
                currentDay == Calendar.MONDAY && currentHour in 17..23 -> "Monday Night Football"
                else -> "Live NFL Football"
            }
            return LiveEventSignal(
                marqueeBoost = boost,
                badgeText = "LIVE NFL",
                label = label,
                isVerifiedLiveNflGame = true
            )
        }

        // Priority Case: Live NBA Games
        val isLiveNba = !MINOR_LEAGUE_EXCLUDE_REGEX.containsMatchIn(combinedEpg) &&
            (NBA_TOPIC_REGEX.containsMatchIn(combinedEpg) || groupLower == "nba league pass" || channelLower == "nba tv") &&
            hasLiveCue
        if (isLiveNba) {
            return LiveEventSignal(
                marqueeBoost = 28.0 + if (hasSportsAffinity) 6.0 else 0.0,
                badgeText = "LIVE NBA",
                label = "Live NBA Basketball"
            )
        }

        // Priority Case: Live MLB Games
        val isLiveMlb = (MLB_TOPIC_REGEX.containsMatchIn(combinedEpg) || groupLower == "mlb.tv") &&
            (hasMatchup || hasLiveCue)
        if (isLiveMlb) {
            return LiveEventSignal(
                marqueeBoost = 26.0 + if (hasSportsAffinity) 6.0 else 0.0,
                badgeText = "LIVE MLB",
                label = "Live MLB Baseball"
            )
        }

        // Top Soccer Leagues (EPL, UCL, LaLiga, Serie A, Bundesliga, MLS, International)
        val isSoccerProgram = SOCCER_WORD_REGEX.containsMatchIn(combinedEpg)
        if (isSoccerProgram && hasLiveCue) {
            val isWeekendDay = isWeekend(currentDay) && currentHour in 6..18
            val boost = (if (isWeekendDay) 28.0 else 22.0) + if (hasSportsAffinity) 8.0 else 0.0
            val label = when {
                combinedEpg.contains("premier league") || EPL_WORD_REGEX.containsMatchIn(combinedEpg) -> "Premier League Live"
                combinedEpg.contains("champions league") || UEFA_WORD_REGEX.containsMatchIn(combinedEpg) -> "Champions League"
                combinedEpg.contains("la liga") || combinedEpg.contains("laliga") -> "LaLiga Live"
                combinedEpg.contains("serie a") -> "Serie A Live"
                combinedEpg.contains("bundesliga") -> "Bundesliga Live"
                combinedEpg.contains("mls") -> "MLS Live"
                else -> "International Soccer Live"
            }
            return LiveEventSignal(marqueeBoost = boost, badgeText = "LIVE MATCH", label = label)
        }

        // Priority Case: Live Tennis (ATP / WTA / Grand Slams / Tennis Channel)
        val isTennisMatch = (TENNIS_MATCH_REGEX.containsMatchIn(combinedEpg) ||
            channelLower.contains("tennis channel") ||
            channelLower.contains("sky sports tennis")) &&
            hasLiveCue
        if (isTennisMatch) {
            return LiveEventSignal(
                marqueeBoost = 26.0 + if (hasSportsAffinity) 6.0 else 0.0,
                badgeText = "LIVE TENNIS",
                label = "Live Tennis"
            )
        }

        // Priority Case: Live Formula 1 (GP Race / Qualifying / Sprint)
        val isF1Session = (tvgLower == "skysportsf1.uk" ||
            channelLower.contains("sky sports f1") ||
            F1_EVENT_REGEX.containsMatchIn(combinedEpg)) &&
            !titleLower.contains("notebook") &&
            (hasLiveCue ||
                titleLower.contains("grand prix") ||
                titleLower.contains("qualifying") ||
                titleLower.contains("sprint") ||
                titleLower.contains("gara") ||
                titleLower.contains("race"))
        if (isF1Session) {
            return LiveEventSignal(
                marqueeBoost = 44.0 + if (hasSportsAffinity) 4.0 else 0.0,
                badgeText = "LIVE F1",
                label = "Formula 1 Live",
                isLiveFeaturedEvent = true
            )
        }

        // Priority Case: Major Golf Tournaments (Masters, PGA Championship, U.S. Open, The Open, Ryder Cup, PLAYERS)
        val isGolfMajor = (MAJOR_GOLF_REGEX.containsMatchIn(combinedEpg) ||
            ((combinedEpg.contains("u.s. open") || combinedEpg.contains("us open") || combinedEpg.contains("the open")) &&
                GENERIC_GOLF_REGEX.containsMatchIn("$channelLower $combinedEpg"))) &&
            (hasLiveCue ||
                titleLower.contains("round") ||
                titleLower.contains("coverage") ||
                titleLower.contains("masters") ||
                titleLower.contains("championship"))
        if (isGolfMajor) {
            return LiveEventSignal(
                marqueeBoost = 40.0 + if (hasSportsAffinity) 4.0 else 0.0,
                badgeText = "LIVE MAJOR",
                label = "Golf Major Live",
                isLiveFeaturedEvent = true
            )
        }

        // Priority Case: Marquee UFC & Boxing PPV Events (strictly verified live, non-echo, non-replay)
        val isCombatClean = !isEchoOrUnverifiedDummyProgram(channel, program) &&
            !isCombatReplayOrArchive(channel, titleRaw, descRaw)
        val hasLiveBroadcastMarker = hasExplicitLiveBroadcastMarker(titleRaw, catRaw)
        val isLiveMarqueeUfc = isCombatClean &&
            hasLiveBroadcastMarker &&
            MARQUEE_UFC_PPV_REGEX.containsMatchIn(titleRaw) &&
            (hasMatchup ||
                titleLower.contains("main card") ||
                titleLower.contains("main event") ||
                titleLower.contains("ppv"))
        val isLiveMarqueeBoxing = isCombatClean &&
            hasLiveBroadcastMarker &&
            BOXING_CONTEXT_REGEX.containsMatchIn("$channelLower $combinedEpg") &&
            MARQUEE_BOXING_HEADLINER_REGEX.containsMatchIn("$titleRaw $descRaw") &&
            (hasMatchup ||
                titleLower.contains("main card") ||
                titleLower.contains("main event") ||
                titleLower.contains("title"))
        if (isLiveMarqueeUfc || isLiveMarqueeBoxing) {
            return LiveEventSignal(
                marqueeBoost = 44.0 + if (hasSportsAffinity) 4.0 else 0.0,
                badgeText = "LIVE PPV",
                label = if (isLiveMarqueeUfc) "UFC PPV Live" else "Boxing PPV Live",
                isLiveFeaturedEvent = true
            )
        }

        return LiveEventSignal()
    }

    private fun isEchoOrUnverifiedDummyProgram(channel: ChannelEntity, program: EpgProgramEntity?): Boolean {
        val tvgLower = channel.tvgId.trim().lowercase()
        val descLower = program?.description?.lowercase().orEmpty()
        if (descLower.contains("provider channel listing") ||
            descLower.contains("live status are not verified")
        ) {
            return true
        }
        if (tvgLower.startsWith("dummy-") || tvgLower.startsWith("dsx-dummy")) {
            if (program == null) return true
            val normTitle = normalizeProgramTitle(program.title)
            val normChannel = normalizeProgramTitle(channel.name)
            if (normTitle.isBlank() || normTitle == normChannel) {
                return true
            }
        }
        return false
    }

    private fun isCombatReplayOrArchive(
        channel: ChannelEntity,
        title: String,
        description: String
    ): Boolean {
        val tvgLower = channel.tvgId.trim().lowercase()
        val chLower = channel.name.trim().lowercase()
        if (tvgLower == "ufc24_7.us" ||
            chLower.startsWith("ufc network") ||
            chLower.contains("24/7")
        ) {
            return true
        }
        return COMBAT_REPLAY_OR_ARCHIVE_REGEX.containsMatchIn("${channel.name} $title $description")
    }

    private fun hasExplicitLiveBroadcastMarker(title: String, category: String): Boolean {
        if (title.contains("ᴸᶦᵛᵉ")) return true
        if (category.contains("live", ignoreCase = true)) return true
        val titleLower = title.trim().lowercase()
        return titleLower.startsWith("live:") ||
            titleLower.startsWith("live ") ||
            titleLower.contains(" live:") ||
            titleLower.endsWith(" live")
    }

    private fun isUnwantedHomeSport(
        channel: ChannelEntity,
        title: String,
        description: String,
        category: String
    ): Boolean {
        val headerText = "${channel.name} ${channel.groupTitle} $title $category"
        if (UNWANTED_HOME_SPORT_REGEX.containsMatchIn(headerText)) {
            return true
        }
        if (isCombatReplayOrArchive(channel, title, description)) {
            return true
        }
        val fullText = "$headerText $description"
        // Block non-major Golf stops (allow Masters, PGA Championship, U.S. Open, The Open, Ryder Cup, PLAYERS)
        val hasMajorGolf = MAJOR_GOLF_REGEX.containsMatchIn(fullText) ||
            ((fullText.contains("u.s. open", ignoreCase = true) ||
                fullText.contains("us open", ignoreCase = true) ||
                fullText.contains("the open", ignoreCase = true)) &&
                GENERIC_GOLF_REGEX.containsMatchIn(fullText))
        if (GENERIC_GOLF_REGEX.containsMatchIn(headerText) && !hasMajorGolf) {
            return true
        }
        // Block non-marquee UFC Fight Nights, reruns & generic combat shows (allow numbered UFC PPVs & marquee boxing PPVs)
        val isAllowedMarqueeUfc = MARQUEE_UFC_PPV_REGEX.containsMatchIn(headerText)
        val isAllowedMarqueeBoxing = BOXING_CONTEXT_REGEX.containsMatchIn(fullText) &&
            MARQUEE_BOXING_HEADLINER_REGEX.containsMatchIn("$title $description")
        if (GENERIC_COMBAT_REGEX.containsMatchIn(headerText) && !isAllowedMarqueeUfc && !isAllowedMarqueeBoxing) {
            return true
        }
        return false
    }

    private fun buildReasonText(
        channel: ChannelEntity,
        program: EpgProgramEntity?,
        eventSignal: LiveEventSignal,
        isFavorite: Boolean,
        watchCount: Int,
        directAffinity: Double,
        topicAffinity: Map<String, Double>,
        topics: Set<String>,
        currentDay: Int,
        currentHour: Int
    ): String {
        if (eventSignal.label != null) {
            return eventSignal.label
        }
        val bucketLabel = when (timeBucket(currentHour)) {
            0 -> "Morning routine"
            1 -> "Daytime pick"
            2 -> if (isWeekend(currentDay)) "Weekend evening pick" else "Evening pick"
            else -> "Late night pick"
        }
        return when {
            watchCount >= 3 -> "Frequently watched • ${channel.groupTitle}"
            directAffinity >= 22.0 && "news" in topics -> "Based on your news habits"
            directAffinity >= 22.0 -> "$bucketLabel • ${channel.name}"
            isFavorite -> "From your Favorites"
            topics.any { (topicAffinity[it] ?: 0.0) >= 12.0 } -> {
                val matched = topics.maxByOrNull { topicAffinity[it] ?: 0.0 } ?: "interests"
                val friendly = when (matched) {
                    "nfl" -> "NFL"
                    "soccer" -> "Soccer"
                    "sports" -> "Sports"
                    "nba" -> "NBA"
                    "news" -> "News"
                    "home_diy" -> "Home & DIY"
                    "locals" -> "Local TV"
                    else -> matched.replaceFirstChar { it.uppercase() }
                }
                "Because you watch $friendly"
            }
            program != null -> "$bucketLabel • On now"
            else -> "Recommended on ${channel.groupTitle}"
        }
    }

    private fun extractTopics(
        channelName: String,
        groupTitle: String,
        programTitle: String,
        programCategory: String
    ): Set<String> {
        val text = "$channelName $groupTitle $programTitle $programCategory"
        val topics = HashSet<String>()

        if (SPORTS_TOPIC_REGEX.containsMatchIn(text)) topics.add("sports")
        if (NFL_WORD_REGEX.containsMatchIn(text)) topics.add("nfl")
        if (SOCCER_WORD_REGEX.containsMatchIn(text)) topics.add("soccer")
        if (NBA_TOPIC_REGEX.containsMatchIn(text)) topics.add("nba")
        if (MLB_TOPIC_REGEX.containsMatchIn(text)) topics.add("mlb")
        if (NHL_TOPIC_REGEX.containsMatchIn(text)) topics.add("nhl")
        if (TENNIS_TOPIC_REGEX.containsMatchIn(text)) topics.add("tennis")
        if (GOLF_TOPIC_REGEX.containsMatchIn(text)) topics.add("golf")
        if (MOTORSPORT_TOPIC_REGEX.containsMatchIn(text)) topics.add("motorsport")
        if (NEWS_TOPIC_REGEX.containsMatchIn(text)) topics.add("news")
        if (HOME_DIY_TOPIC_REGEX.containsMatchIn(text)) topics.add("home_diy")
        if (LOCALS_TOPIC_REGEX.containsMatchIn(text)) topics.add("locals")

        return topics
    }

    private fun isFillerProgram(title: String, description: String): Boolean {
        if (title.isBlank()) return false
        val combined = "$title $description".lowercase()
        return fillerTitleHints.any { combined.contains(it) }
    }

    private fun normalizeChannelBaseName(name: String): String {
        return name.lowercase()
            .replace(CHANNEL_QUALITY_TAG_REGEX, " ")
            .replace(NON_ALNUM_RUN_REGEX, " ")
            .trim()
    }

    private fun normalizeProgramTitle(title: String): String {
        return title
            .replace("ᴸᶦᵛᵉ", "")
            .replace("ᴺᵉʷ", "")
            .lowercase()
            .replace(PROGRAM_NEW_LIVE_PREFIX_REGEX, "")
            .replace(NON_ALNUM_RUN_REGEX, " ")
            .trim()
    }

    private fun normalizeProgramDedupeKey(program: EpgProgramEntity?): String {
        if (program == null) return ""
        val normTitle = normalizeProgramTitle(program.title)
        if (normTitle.length < 4) return ""
        val normDesc = program.description.lowercase()
            .replace(NON_ALNUM_RUN_REGEX, " ")
            .trim()
            .take(48)
        if (normTitle !in GENERIC_SPORT_TITLES && normTitle.length >= 10) {
            return normTitle
        }
        return if (normDesc.isNotBlank()) "$normTitle|$normDesc" else ""
    }

    private fun timeBucket(hourOfDay: Int): Int = when (hourOfDay) {
        in 5..10 -> 0
        in 11..16 -> 1
        in 17..22 -> 2
        else -> 3
    }

    private fun isWeekend(dayOfWeek: Int): Boolean {
        return dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY
    }
}
