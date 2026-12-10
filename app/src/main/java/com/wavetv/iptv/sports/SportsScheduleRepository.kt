package com.wavetv.iptv.sports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class SportsScheduleRepository(
    httpClient: OkHttpClient
) {
    private val apiClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val refreshMutex = Mutex()
    private val cacheLock = Any()
    private val endpointCache = HashMap<String, CachedEndpointResult>()
    private var activeExtraDates: Set<String> = emptySet()

    private val _fixtures = MutableStateFlow<List<SportsFixture>>(emptyList())
    val fixtures: StateFlow<List<SportsFixture>> = _fixtures.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _lastUpdatedMs = MutableStateFlow(0L)
    val lastUpdatedMs: StateFlow<Long> = _lastUpdatedMs.asStateFlow()

    private data class CachedEndpointResult(
        val fetchedAtMs: Long,
        val items: List<SportsFixture>
    )

    private data class EndpointSpec(
        val league: SportsLeague,
        val espnPath: String,
        val dateArg: String,
        val filterMode: FilterMode = FilterMode.NONE
    )

    internal enum class FilterMode {
        NONE,
        INTL_EURO_AMERICAS
    }

    suspend fun refresh(
        extraDates: Set<String> = emptySet(),
        force: Boolean = false
    ) = withContext(Dispatchers.IO) {
        if (extraDates.isNotEmpty()) {
            activeExtraDates = (activeExtraDates + extraDates)
        }
        refreshMutex.withLock {
            _isLoading.value = true
            try {
                val nowMs = System.currentTimeMillis()
                val extraEtDates = activeExtraDates.map { it.replace("-", "") }.distinct()
                val etDates = (defaultEasternDateKeys(nowMs) + extraEtDates).distinct()

                val tasks = ArrayList<EndpointSpec>()
                for (league in SportsLeague.entries) {
                    when (league) {
                        SportsLeague.NFL -> tasks.add(EndpointSpec(league, league.espnPath, ""))
                        SportsLeague.F1 -> {
                            tasks.add(EndpointSpec(league, "racing/f1", ""))
                            extraEtDates.forEach { d ->
                                tasks.add(EndpointSpec(league, "racing/f1", d))
                            }
                        }
                        SportsLeague.GOLF_MAJORS -> {
                            tasks.add(EndpointSpec(league, "golf/pga", ""))
                            extraEtDates.forEach { d ->
                                tasks.add(EndpointSpec(league, "golf/pga", d))
                            }
                        }
                        SportsLeague.COMBAT_PPV -> {
                            tasks.add(EndpointSpec(league, "mma/ufc", ""))
                            val (startEt, endEt) = easternRangeStartEnd(nowMs, daysBefore = 1, daysAhead = 14)
                            tasks.add(EndpointSpec(league, "mma/ufc", "$startEt-$endEt"))
                        }
                        SportsLeague.TENNIS -> {
                            tasks.add(EndpointSpec(league, "tennis/atp", ""))
                            tasks.add(EndpointSpec(league, "tennis/wta", ""))
                        }
                        SportsLeague.INTL_SOCCER -> {
                            // Major international tournaments & qualifiers
                            for ((path, mode) in INTL_SOCCER_PATHS) {
                                etDates.forEach { d ->
                                    tasks.add(EndpointSpec(league, path, d, mode))
                                }
                            }
                        }
                        else -> {
                            etDates.forEach { d ->
                                tasks.add(EndpointSpec(league, league.espnPath, d))
                            }
                        }
                    }
                }

                val batches = coroutineScope {
                    tasks.map { spec ->
                        async {
                            fetchEndpoint(spec, force = force)
                        }
                    }.awaitAll()
                }

                val merged = LinkedHashMap<String, SportsFixture>()
                for (batch in batches) {
                    for (fx in batch) {
                        val existing = merged[fx.id]
                        if (existing == null || (fx.status == FixtureStatus.LIVE && existing.status != FixtureStatus.LIVE)) {
                            merged[fx.id] = fx
                        }
                    }
                }
                _fixtures.value = merged.values.toList()
                _lastUpdatedMs.value = System.currentTimeMillis()
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun fetchEndpoint(
        spec: EndpointSpec,
        force: Boolean
    ): List<SportsFixture> {
        val cacheKey = "${spec.league.id}|${spec.espnPath}|${spec.dateArg}|${spec.filterMode.name}"
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val cached = endpointCache[cacheKey]
            if (!force && cached != null && (now - cached.fetchedAtMs) < CACHE_TTL_MS) {
                return cached.items
            }
        }

        val url = buildString {
            append("https://site.api.espn.com/apis/site/v2/sports/")
            append(spec.espnPath)
            append("/scoreboard")
            if (spec.dateArg.isNotBlank()) {
                append("?dates=").append(spec.dateArg)
            }
        }

        val parsed = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "WaveTV/1.19")
                .build()
            apiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use emptyList()
                parseScoreboardJson(spec.league, body, spec.espnPath, spec.filterMode, now)
            }
        }.getOrDefault(emptyList())

        synchronized(cacheLock) {
            if (parsed.isNotEmpty() || cacheKey !in endpointCache) {
                endpointCache[cacheKey] = CachedEndpointResult(System.currentTimeMillis(), parsed)
            }
        }
        return parsed
    }

    internal fun parseScoreboardJson(
        league: SportsLeague,
        rawJson: String,
        espnPath: String = league.espnPath,
        filterMode: FilterMode = defaultFilterFor(league, espnPath),
        nowMs: Long = System.currentTimeMillis()
    ): List<SportsFixture> {
        val root = JSONObject(rawJson)
        val leaguesArr = root.optJSONArray("leagues")
        val leagueLogoUrl = extractLeagueLogo(leaguesArr, league.defaultLogoUrl)
        val competitionName = leaguesArr?.optJSONObject(0)?.optString("shortName")
            ?.ifBlank { leaguesArr.optJSONObject(0)?.optString("name").orEmpty() }
            .orEmpty()
            .trim()
        val events = root.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<SportsFixture>(events.length())

        if (league == SportsLeague.F1 || espnPath.startsWith("racing/")) {
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                out.addAll(parseF1Event(ev, leagueLogoUrl))
            }
            return out
        }

        if (league == SportsLeague.GOLF_MAJORS || espnPath.startsWith("golf/")) {
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                parseGolfMajorEvent(ev, leagueLogoUrl, nowMs)?.let { out.add(it) }
            }
            return out
        }

        if (league == SportsLeague.COMBAT_PPV || espnPath.startsWith("mma/")) {
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                parseUfcPpvEvent(ev, leagueLogoUrl)?.let { out.add(it) }
            }
            return out
        }

        if (league == SportsLeague.TENNIS || espnPath.startsWith("tennis/")) {
            val tourLabel = if (espnPath.contains("wta", ignoreCase = true)) "WTA" else "ATP"
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                out.addAll(parseTennisEvent(ev, tourLabel, leagueLogoUrl))
            }
            return out
        }

        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val fx = parseTeamEvent(league, leagueLogoUrl, competitionName, ev) ?: continue
            val keep = when (filterMode) {
                FilterMode.NONE -> true
                FilterMode.INTL_EURO_AMERICAS -> isAllowedInternationalFixture(fx)
            }
            if (keep) {
                out.add(fx)
            }
        }
        return out
    }

    private fun extractLeagueLogo(leaguesArr: JSONArray?, fallback: String): String {
        val firstLeague = leaguesArr?.optJSONObject(0) ?: return fallback
        val logos = firstLeague.optJSONArray("logos") ?: return fallback
        val href = logos.optJSONObject(0)?.optString("href").orEmpty().trim()
        return href.ifBlank { fallback }
    }

    private fun parseTeamEvent(
        league: SportsLeague,
        leagueLogoUrl: String,
        competitionName: String,
        ev: JSONObject
    ): SportsFixture? {
        val evId = ev.optString("id").trim()
        if (evId.isBlank()) return null
        val comps = ev.optJSONArray("competitions")
        val comp = comps?.optJSONObject(0) ?: return null
        val competitors = comp.optJSONArray("competitors") ?: return null
        if (competitors.length() < 2) return null

        var homeObj: JSONObject? = null
        var awayObj: JSONObject? = null
        for (idx in 0 until competitors.length()) {
            val c = competitors.optJSONObject(idx) ?: continue
            when (c.optString("homeAway").lowercase()) {
                "home" -> homeObj = c
                "away" -> awayObj = c
            }
        }
        if (awayObj == null) awayObj = competitors.optJSONObject(0)
        if (homeObj == null) homeObj = competitors.optJSONObject(1)

        val awayTeam = parseTeam(awayObj)
        val homeTeam = parseTeam(homeObj)
        val startMs = parseIsoUtcMs(comp.optString("date").ifBlank { ev.optString("date") })
        val statusObj = (comp.optJSONObject("status") ?: ev.optJSONObject("status"))?.optJSONObject("type")
        val state = statusObj?.optString("state").orEmpty().lowercase()
        val detail = statusObj?.optString("shortDetail").orEmpty().ifBlank {
            statusObj?.optString("description").orEmpty()
        }
        val status = when (state) {
            "in" -> FixtureStatus.LIVE
            "post" -> FixtureStatus.FINAL
            else -> FixtureStatus.UPCOMING
        }
        val broadcasts = parseBroadcasts(comp.optJSONArray("broadcasts"))
        val fullTitle = if (awayTeam != null && homeTeam != null) {
            "${awayTeam.name} vs ${homeTeam.name}"
        } else {
            ev.optString("name")
        }
        val shortTitle = ev.optString("shortName").ifBlank {
            if (awayTeam != null && homeTeam != null) "${awayTeam.abbreviation} @ ${homeTeam.abbreviation}" else fullTitle
        }
        val fallbackSub = if (league == SportsLeague.INTL_SOCCER && competitionName.isNotBlank()) {
            competitionName
        } else {
            league.label
        }

        return SportsFixture(
            id = "${league.id}_$evId",
            league = league,
            leagueLogoUrl = leagueLogoUrl,
            title = fullTitle,
            shortTitle = shortTitle,
            subtitle = if (broadcasts.isNotEmpty()) broadcasts.joinToString(" • ") else fallbackSub,
            startTimeMs = startMs,
            localDateKey = formatLocalDateKey(startMs),
            status = status,
            statusDetail = detail,
            awayTeam = awayTeam,
            homeTeam = homeTeam,
            broadcasts = broadcasts
        )
    }

    private fun parseF1Event(
        ev: JSONObject,
        leagueLogoUrl: String
    ): List<SportsFixture> {
        val evId = ev.optString("id").trim()
        if (evId.isBlank()) return emptyList()
        val gpShortName = ev.optString("shortName").ifBlank { ev.optString("name") }.trim()
        if (gpShortName.isBlank()) return emptyList()
        val comps = ev.optJSONArray("competitions") ?: return emptyList()
        val out = ArrayList<SportsFixture>()

        for (i in 0 until comps.length()) {
            val comp = comps.optJSONObject(i) ?: continue
            val compId = comp.optString("id").trim().ifBlank { i.toString() }
            val typeObj = comp.optJSONObject("type")
            val typeAbbr = typeObj?.optString("abbreviation").orEmpty().trim().lowercase(Locale.US)
            val typeText = typeObj?.optString("text").orEmpty().trim().lowercase(Locale.US)

            val sessionLabel = when {
                typeAbbr == "sq" ||
                    typeText.contains("sprint qualifying") ||
                    typeText.contains("sprint shootout") -> "Sprint Qualifying"
                typeAbbr == "qual" || typeText.contains("qualifying") -> "Qualifying"
                typeAbbr == "sr" || typeText == "sprint" -> "Sprint Race"
                typeAbbr == "race" || typeText == "race" -> "Grand Prix Race"
                else -> null
            } ?: continue // Skip FP1, FP2, FP3 practice sessions

            val startMs = parseIsoUtcMs(comp.optString("date").ifBlank { ev.optString("date") })
            val stObj = (comp.optJSONObject("status") ?: ev.optJSONObject("status"))?.optJSONObject("type")
            val state = stObj?.optString("state").orEmpty().lowercase(Locale.US)
            val detail = stObj?.optString("shortDetail").orEmpty().ifBlank {
                stObj?.optString("description").orEmpty()
            }
            val status = when (state) {
                "in" -> FixtureStatus.LIVE
                "post" -> FixtureStatus.FINAL
                else -> FixtureStatus.UPCOMING
            }
            val broadcasts = parseBroadcasts(comp.optJSONArray("broadcasts"))
            val subtitle = listOfNotNull(
                sessionLabel,
                broadcasts.joinToString(" • ").takeIf { it.isNotBlank() }
            ).joinToString(" • ")

            out.add(
                SportsFixture(
                    id = "F1_${evId}_$compId",
                    league = SportsLeague.F1,
                    leagueLogoUrl = leagueLogoUrl,
                    title = "$gpShortName • $sessionLabel",
                    shortTitle = gpShortName,
                    subtitle = subtitle,
                    startTimeMs = startMs,
                    localDateKey = formatLocalDateKey(startMs),
                    status = status,
                    statusDetail = detail,
                    awayTeam = null,
                    homeTeam = null,
                    isMotorsport = true,
                    isEventBanner = true,
                    sessionLabel = sessionLabel,
                    broadcasts = broadcasts
                )
            )
        }
        return out
    }

    private fun parseGolfMajorEvent(
        ev: JSONObject,
        leagueLogoUrl: String,
        nowMs: Long
    ): SportsFixture? {
        val evId = ev.optString("id").trim()
        if (evId.isBlank()) return null
        val evName = ev.optString("name").ifBlank { ev.optString("shortName") }.trim()
        val shortName = ev.optString("shortName").ifBlank { evName }.trim()
        if (!isMajorGolfTournament(evName) && !isMajorGolfTournament(shortName)) return null

        val comp = ev.optJSONArray("competitions")?.optJSONObject(0)
        val startMs = parseIsoUtcMs(ev.optString("date").ifBlank { comp?.optString("date").orEmpty() })
        val endMs = parseIsoUtcMs(ev.optString("endDate").ifBlank { comp?.optString("endDate").orEmpty() })
        val effectiveDateKey = if (startMs > 0L && endMs >= startMs && nowMs in startMs..(endMs + 24 * 3600_000L)) {
            formatLocalDateKey(nowMs)
        } else {
            formatLocalDateKey(startMs)
        }

        val statusBlock = comp?.optJSONObject("status") ?: ev.optJSONObject("status")
        val round = statusBlock?.optInt("period", 0) ?: 0
        val stObj = statusBlock?.optJSONObject("type")
        val state = stObj?.optString("state").orEmpty().lowercase(Locale.US)
        val detail = stObj?.optString("shortDetail").orEmpty().ifBlank {
            stObj?.optString("description").orEmpty()
        }
        val status = when (state) {
            "in" -> FixtureStatus.LIVE
            "post" -> FixtureStatus.FINAL
            else -> FixtureStatus.UPCOMING
        }

        val broadcasts = parseBroadcasts(comp?.optJSONArray("broadcasts"))
        val leaders = ArrayList<String>(2)
        val competitors = comp?.optJSONArray("competitors")
        if (competitors != null) {
            for (i in 0 until minOf(2, competitors.length())) {
                val c = competitors.optJSONObject(i) ?: continue
                val athName = c.optJSONObject("athlete")?.optString("shortName").orEmpty()
                    .ifBlank { c.optJSONObject("athlete")?.optString("displayName").orEmpty() }
                    .trim()
                if (athName.isBlank()) continue
                val scoreObj = c.opt("score")
                val scoreStr = when (scoreObj) {
                    is JSONObject -> scoreObj.optString("displayValue").trim()
                    is String -> scoreObj.trim()
                    else -> ""
                }
                leaders.add(if (scoreStr.isNotBlank()) "$athName ($scoreStr)" else athName)
            }
        }
        val leaderText = leaders.firstOrNull()?.let { "Leader: $it" }
        val subtitle = listOfNotNull(
            leaderText,
            broadcasts.joinToString(" • ").takeIf { it.isNotBlank() }
        ).ifEmpty { listOf("Golf Major Championship") }.joinToString(" • ")

        val sessionLabel = if (status == FixtureStatus.LIVE && round > 0) "MAJOR • R$round" else "GOLF MAJOR"

        return SportsFixture(
            id = "GOLF_$evId",
            league = SportsLeague.GOLF_MAJORS,
            leagueLogoUrl = leagueLogoUrl,
            title = evName,
            shortTitle = shortName,
            subtitle = subtitle,
            startTimeMs = startMs,
            localDateKey = effectiveDateKey,
            status = status,
            statusDetail = detail,
            awayTeam = null,
            homeTeam = null,
            isEventBanner = true,
            sessionLabel = sessionLabel,
            broadcasts = broadcasts
        )
    }

    private fun parseUfcPpvEvent(
        ev: JSONObject,
        leagueLogoUrl: String
    ): SportsFixture? {
        val evId = ev.optString("id").trim()
        if (evId.isBlank()) return null
        val evName = ev.optString("name").trim()
        val evShort = ev.optString("shortName").ifBlank { evName }.trim()
        if (!isMarqueeUfcEvent(evName, evShort)) return null

        val comps = ev.optJSONArray("competitions")
        val mainComp = if (comps != null && comps.length() > 0) {
            comps.optJSONObject(comps.length() - 1)
        } else {
            null
        }
        val fighters = mainComp?.optJSONArray("competitors")
        val f1 = if (fighters != null && fighters.length() >= 1) {
            parseAthleteCompetitor(fighters.optJSONObject(0), "991B1B", includeLinescoreScore = false)
        } else {
            null
        }
        val f2 = if (fighters != null && fighters.length() >= 2) {
            parseAthleteCompetitor(fighters.optJSONObject(1), "1E293B", includeLinescoreScore = false)
        } else {
            null
        }

        val startMs = parseIsoUtcMs(mainComp?.optString("date").orEmpty().ifBlank { ev.optString("date") })
        val compStObj = mainComp?.optJSONObject("status")?.optJSONObject("type")
        val evStObj = ev.optJSONObject("status")?.optJSONObject("type")
        val compState = compStObj?.optString("state").orEmpty().lowercase(Locale.US)
        val evState = evStObj?.optString("state").orEmpty().lowercase(Locale.US)
        val status = when {
            compState == "in" || (evState == "in" && compState != "post") -> FixtureStatus.LIVE
            compState == "post" || evState == "post" -> FixtureStatus.FINAL
            else -> FixtureStatus.UPCOMING
        }
        val detail = compStObj?.optString("shortDetail").orEmpty()
            .ifBlank { evStObj?.optString("shortDetail").orEmpty() }
            .ifBlank { compStObj?.optString("description").orEmpty() }
            .ifBlank { evStObj?.optString("description").orEmpty() }

        val broadcasts = parseBroadcasts(mainComp?.optJSONArray("broadcasts"))
        val weightClass = mainComp?.optJSONObject("type")?.optString("abbreviation").orEmpty().trim()
        val eventBadge = UFC_NUMBERED_REGEX.find(evName)?.value
            ?: UFC_NUMBERED_REGEX.find(evShort)?.value
            ?: evShort

        val title = if (f1 != null && f2 != null) {
            "$eventBadge: ${f1.name} vs ${f2.name}"
        } else {
            evName.ifBlank { eventBadge }
        }
        val shortTitle = if (f1 != null && f2 != null) {
            "$eventBadge • ${f1.shortName} vs ${f2.shortName}"
        } else {
            evShort
        }
        val subtitle = listOfNotNull(
            weightClass.takeIf { it.isNotBlank() },
            "PPV Main Event",
            broadcasts.joinToString(" • ").takeIf { it.isNotBlank() }
        ).joinToString(" • ")

        return SportsFixture(
            id = "UFC_$evId",
            league = SportsLeague.COMBAT_PPV,
            leagueLogoUrl = leagueLogoUrl,
            title = title,
            shortTitle = shortTitle,
            subtitle = subtitle,
            startTimeMs = startMs,
            localDateKey = formatLocalDateKey(startMs),
            status = status,
            statusDetail = detail,
            awayTeam = f1,
            homeTeam = f2,
            broadcasts = broadcasts
        )
    }

    private fun parseTennisEvent(
        ev: JSONObject,
        tourLabel: String,
        leagueLogoUrl: String
    ): List<SportsFixture> {
        val tournamentName = ev.optString("shortName").ifBlank { ev.optString("name") }.trim()
        val out = ArrayList<SportsFixture>()
        val compLists = ArrayList<JSONArray>()

        val groupings = ev.optJSONArray("groupings")
        if (groupings != null && groupings.length() > 0) {
            for (gIdx in 0 until groupings.length()) {
                val grp = groupings.optJSONObject(gIdx) ?: continue
                val slug = grp.optJSONObject("grouping")?.optString("slug").orEmpty().lowercase(Locale.US)
                if (slug.isBlank() || slug.contains("singles")) {
                    grp.optJSONArray("competitions")?.let { compLists.add(it) }
                }
            }
        } else {
            ev.optJSONArray("competitions")?.let { compLists.add(it) }
        }

        val leftHex = if (tourLabel == "WTA") "581c87" else "0c4a6e"
        val rightHex = if (tourLabel == "WTA") "701a75" else "1e3a5f"

        for (comps in compLists) {
            for (i in 0 until comps.length()) {
                val comp = comps.optJSONObject(i) ?: continue
                val compId = comp.optString("id").trim()
                if (compId.isBlank()) continue
                val competitors = comp.optJSONArray("competitors") ?: continue
                if (competitors.length() < 2) continue

                val p1 = parseAthleteCompetitor(competitors.optJSONObject(0), leftHex) ?: continue
                val p2 = parseAthleteCompetitor(competitors.optJSONObject(1), rightHex) ?: continue

                val startMs = parseIsoUtcMs(comp.optString("date").ifBlank { ev.optString("date") })
                val stObj = comp.optJSONObject("status")?.optJSONObject("type")
                val state = stObj?.optString("state").orEmpty().lowercase(Locale.US)
                val detail = stObj?.optString("shortDetail").orEmpty().ifBlank {
                    stObj?.optString("description").orEmpty()
                }
                val status = when (state) {
                    "in" -> FixtureStatus.LIVE
                    "post" -> FixtureStatus.FINAL
                    else -> FixtureStatus.UPCOMING
                }
                val broadcasts = parseBroadcasts(comp.optJSONArray("broadcasts"))
                val roundLabel = comp.optJSONObject("round")?.optString("displayName").orEmpty().trim()
                val subParts = listOfNotNull(
                    "$tourLabel • $tournamentName".takeIf { tournamentName.isNotBlank() } ?: tourLabel,
                    roundLabel.takeIf { it.isNotBlank() },
                    broadcasts.joinToString(" / ").takeIf { it.isNotBlank() }
                )

                out.add(
                    SportsFixture(
                        id = "TENNIS_${tourLabel}_$compId",
                        league = SportsLeague.TENNIS,
                        leagueLogoUrl = leagueLogoUrl,
                        title = "${p1.name} vs ${p2.name}",
                        shortTitle = "${p1.shortName} vs ${p2.shortName}",
                        subtitle = subParts.joinToString(" • "),
                        startTimeMs = startMs,
                        localDateKey = formatLocalDateKey(startMs),
                        status = status,
                        statusDetail = detail,
                        awayTeam = p1,
                        homeTeam = p2,
                        broadcasts = broadcasts
                    )
                )
            }
        }
        return out
    }

    private fun parseAthleteCompetitor(
        compObj: JSONObject?,
        colorHex: String,
        includeLinescoreScore: Boolean = true
    ): SportsTeam? {
        if (compObj == null) return null
        val id = compObj.optString("id").trim()
        if (id == "-4") return null
        val athlete = compObj.optJSONObject("athlete") ?: return null
        val fullName = athlete.optString("displayName").ifBlank { athlete.optString("fullName") }.trim()
        if (fullName.isBlank() || fullName.equals("TBD", ignoreCase = true)) return null
        val shortName = athlete.optString("shortName").ifBlank { fullName }.trim()
        val flagHref = athlete.optJSONObject("flag")?.optString("href").orEmpty().trim()
        val surname = fullName.substringAfterLast(' ').uppercase(Locale.US)
        val abbr = surname.take(3).ifBlank { shortName.take(3).uppercase(Locale.US) }

        val scoreStr = if (includeLinescoreScore) {
            val linescores = compObj.optJSONArray("linescores")
            var setsWon = 0
            if (linescores != null) {
                for (i in 0 until linescores.length()) {
                    if (linescores.optJSONObject(i)?.optBoolean("winner") == true) {
                        setsWon++
                    }
                }
            }
            if (linescores != null && linescores.length() > 0) setsWon.toString() else ""
        } else {
            ""
        }

        return SportsTeam(
            name = fullName,
            shortName = shortName,
            abbreviation = abbr,
            logoUrl = flagHref,
            primaryColorHex = colorHex,
            alternateColorHex = colorHex,
            score = scoreStr
        )
    }

    private fun parseTeam(compObj: JSONObject?): SportsTeam? {
        val team = compObj?.optJSONObject("team") ?: return null
        val name = team.optString("displayName").ifBlank { team.optString("name") }.trim()
        if (name.isBlank()) return null
        return SportsTeam(
            name = name,
            shortName = team.optString("shortDisplayName").ifBlank { team.optString("name") }.trim(),
            abbreviation = team.optString("abbreviation").trim(),
            logoUrl = team.optString("logo").trim(),
            primaryColorHex = team.optString("color").trim(),
            alternateColorHex = team.optString("alternateColor").trim(),
            score = compObj.optString("score").trim()
        )
    }

    private fun parseBroadcasts(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val names = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val nArr = obj.optJSONArray("names")
            if (nArr != null) {
                for (j in 0 until nArr.length()) {
                    val s = nArr.optString(j).trim()
                    if (s.isNotBlank()) names.add(s)
                }
            }
            val mediaShort = obj.optJSONObject("media")?.optString("shortName").orEmpty().trim()
            if (mediaShort.isNotBlank()) names.add(mediaShort)
        }
        return names.toList()
    }

    companion object {
        private const val CACHE_TTL_MS = 150_000L

        private val INTL_SOCCER_PATHS: List<Pair<String, FilterMode>> = listOf(
            "soccer/fifa.world" to FilterMode.NONE,
            "soccer/uefa.euro" to FilterMode.NONE,
            "soccer/uefa.nations" to FilterMode.NONE,
            "soccer/conmebol.america" to FilterMode.NONE,
            "soccer/concacaf.gold" to FilterMode.NONE,
            "soccer/fifa.worldq.uefa" to FilterMode.NONE,
            "soccer/fifa.worldq.conmebol" to FilterMode.NONE,
            "soccer/fifa.worldq.concacaf" to FilterMode.NONE,
            "soccer/fifa.friendly" to FilterMode.INTL_EURO_AMERICAS
        )

        // UEFA, CONMEBOL, and CONCACAF national team names / FIFA codes for international friendlies
        private val EURO_AMERICAS_CODES = setOf(
            // Europe (UEFA)
            "ALB", "AND", "ARM", "AUT", "AZE", "BEL", "BIH", "BLR", "BUL", "CRO", "CYP", "CZE",
            "DEN", "ENG", "ESP", "EST", "FIN", "FRA", "FRO", "GEO", "GER", "GIB", "GRE", "HUN",
            "IRL", "ISL", "ISR", "ITA", "KAZ", "KOS", "LAT", "LIE", "LTU", "LUX", "MDA", "MKD",
            "MLT", "MNE", "NED", "NIR", "NOR", "POL", "POR", "ROU", "RUS", "SCO", "SMR", "SRB",
            "SUI", "SVK", "SVN", "SWE", "TUR", "UKR", "WAL",
            // South America (CONMEBOL)
            "ARG", "BOL", "BRA", "CHI", "COL", "ECU", "PAR", "PER", "URU", "VEN",
            // North/Central America & Caribbean (CONCACAF)
            "CAN", "CRC", "CUB", "CUW", "DOM", "ESA", "GUA", "HAI", "HON", "JAM", "MEX", "NCA",
            "PAN", "PUR", "SLV", "SUR", "TRI", "USA"
        )

        private val UFC_NUMBERED_REGEX = Regex("\\bUFC\\s+\\d{2,4}\\b", RegexOption.IGNORE_CASE)

        internal fun isMajorGolfTournament(name: String): Boolean {
            val low = name.trim().lowercase(Locale.US)
            if (low.isBlank()) return false
            if (low.contains("lpga") || low.contains("senior") || low.contains("women") || low.contains("amateur") || low.contains("korn ferry")) {
                return false
            }
            return low.contains("masters tournament") ||
                low.contains("the masters") ||
                low.contains("pga championship") ||
                low.contains("u.s. open") ||
                low.contains("us open") ||
                low == "the open" ||
                low.contains("the open championship") ||
                low.contains("open championship") ||
                low.contains("british open") ||
                low.contains("ryder cup") ||
                low.contains("presidents cup") ||
                low.contains("players championship")
        }

        internal fun isMarqueeUfcEvent(name: String, shortName: String = ""): Boolean {
            val combined = "$name $shortName".trim()
            if (combined.isBlank()) return false
            val low = combined.lowercase(Locale.US)
            if (UFC_NUMBERED_REGEX.containsMatchIn(combined)) return true
            return low.contains("ppv") || low.contains("championship")
        }

        private fun easternRangeStartEnd(nowMs: Long, daysBefore: Int, daysAhead: Int): Pair<String, String> {
            val etTz = TimeZone.getTimeZone("America/New_York")
            val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = etTz }
            val startCal = Calendar.getInstance(etTz).apply {
                timeInMillis = nowMs
                add(Calendar.DAY_OF_YEAR, -daysBefore)
            }
            val endCal = Calendar.getInstance(etTz).apply {
                timeInMillis = nowMs
                add(Calendar.DAY_OF_YEAR, daysAhead)
            }
            return fmt.format(startCal.time) to fmt.format(endCal.time)
        }

        private fun defaultFilterFor(league: SportsLeague, espnPath: String): FilterMode = when {
            espnPath.contains("friendly", ignoreCase = true) -> FilterMode.INTL_EURO_AMERICAS
            else -> FilterMode.NONE
        }

        internal fun isAllowedInternationalFixture(fx: SportsFixture): Boolean {
            val awayCode = fx.awayTeam?.abbreviation.orEmpty().uppercase(Locale.US)
            val homeCode = fx.homeTeam?.abbreviation.orEmpty().uppercase(Locale.US)
            return awayCode in EURO_AMERICAS_CODES || homeCode in EURO_AMERICAS_CODES
        }

        private fun defaultEasternDateKeys(nowMs: Long): List<String> {
            val etTz = TimeZone.getTimeZone("America/New_York")
            val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = etTz }
            return listOf(-1, 0, 1, 2).map { delta ->
                val cal = Calendar.getInstance(etTz).apply {
                    timeInMillis = nowMs
                    add(Calendar.DAY_OF_YEAR, delta)
                }
                fmt.format(cal.time)
            }
        }

        fun formatLocalDateKey(epochMs: Long, tz: TimeZone = TimeZone.getDefault()): String {
            if (epochMs <= 0L) return ""
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
            return fmt.format(epochMs)
        }

        fun parseIsoUtcMs(iso: String): Long {
            val s = iso.trim()
            if (s.isBlank()) return 0L
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
            )
            val utc = TimeZone.getTimeZone("UTC")
            for (pat in patterns) {
                val parsed = runCatching {
                    SimpleDateFormat(pat, Locale.US).apply { timeZone = utc }.parse(s)?.time
                }.getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return 0L
        }
    }
}
