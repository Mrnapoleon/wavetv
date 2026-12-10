package com.wavetv.iptv.data.parser

import java.util.Locale

class UsSanDiegoPlaylistFilter(
    private val localMarket: LocalMarket = LocalMarket.ALL
) {

    enum class LocalMarket(val groupName: String, val shortLabel: String) {
        ALL(GROUP_US_LOCALS, "US"),
        SAN_DIEGO(GROUP_SAN_DIEGO, "San Diego"),
        BAY_AREA(GROUP_BAY_AREA, "Bay Area");

        companion object {
            fun fromCode(raw: String?): LocalMarket = when {
                raw.equals("BAY_AREA", ignoreCase = true) -> BAY_AREA
                raw.equals("SAN_DIEGO", ignoreCase = true) -> SAN_DIEGO
                else -> ALL
            }
        }
    }

    private var usaSection: String = "LOCAL"
    private var ukInSportsSection = false
    private var canadaInSportsSection = false
    private val seenUrls = HashSet<String>(1024)
    private var sawHgtvInUsaGuide = false
    private var sawUsGolfInUsaGuide = false
    private var sawTntInUsaGuide = false
    private var sawPickleballInUsaGuide = false
    private var pickleballUsaLogo = ""
    private val preferredStreamUpgrades = HashMap<String, String>()
    private val intlSubPriorityByUrl = HashMap<String, Int>()
    private val bestBayAreaByTvg = HashMap<String, Pair<Int, ParsedM3uChannel>>()

    fun accept(entry: ParsedM3uChannel): ParsedM3uChannel? {
        val name = entry.name.trim()
        val low = name.lowercase(Locale.US)
        val group = entry.groupTitle

        // Track section divider rows inside guide groups
        if (group == USA_GUIDE_GROUP && name.startsWith("###")) {
            val upper = name.uppercase(Locale.US)
            usaSection = when {
                "LOCAL" in upper -> "LOCAL"
                "SPORTS" in upper -> "US Sports"
                "NEWS" in upper -> "US News"
                "KIDS" in upper -> "US Kids"
                "ENTERTAINMENT" in upper -> "US Entertainment"
                else -> usaSection
            }
            return null
        }
        if (group == UK_GUIDE_GROUP && name.startsWith("###")) {
            ukInSportsSection = "SPORTS" in name.uppercase(Locale.US)
            return null
        }
        if (group == CANADA_GUIDE_GROUP && name.startsWith("###")) {
            canadaInSportsSection = "SPORTS" in name.uppercase(Locale.US)
            return null
        }

        // Drop divider banners, dummy entries, and empty state/event/slot placeholders
        if (name.startsWith("#") ||
            name.startsWith(":") ||
            "dummy" in low ||
            ("Local Affiliates" in group && STATE_HEADER_REGEX.matches(name)) ||
            PLACEHOLDER_PHRASES.any { it in low }
        ) {
            return null
        }

        // Pre-curated playlist pass-through
        if (group == GROUP_US_LOCALS) {
            if (!seenUrls.add(entry.streamUrl)) return null
            return entry
        }
        if (group == GROUP_SAN_DIEGO) {
            if (localMarket == LocalMarket.BAY_AREA) return null
            if (!seenUrls.add(entry.streamUrl)) return null
            return entry
        }
        if (group == GROUP_BAY_AREA) {
            if (localMarket == LocalMarket.SAN_DIEGO) return null
            if (!seenUrls.add(entry.streamUrl)) return null
            return entry
        }
        if (group in PRECURATED_SHARED_GROUPS) {
            if (!seenUrls.add(entry.streamUrl)) return null
            return entry
        }

        val tidLow = entry.tvgId.trim().lowercase(Locale.US)

        // Curated UK, Premier League, FA Cup, UEFA, La Liga & Canadian sports into their own category
        val intlSubPriority: Int? = when {
            group == UK_GUIDE_GROUP && ukInSportsSection -> {
                if (tidLow == "billiardtv.us") null else 0
            }
            group == GROUP_EPL -> 1
            group == GROUP_HUB_PREMIER -> 2
            group == GROUP_LA_LIGA -> 3
            group == GROUP_UEFA -> {
                if (EMPTY_EVENT_SLOT_REGEX.matches(name)) null else 4
            }
            group == CANADA_GUIDE_GROUP && canadaInSportsSection -> {
                if (CANADA_SPORTS_PREFIXES.any { low == it || low.startsWith("$it ") }) 5 else null
            }
            else -> null
        }
        if (intlSubPriority != null) {
            if (!seenUrls.add(entry.streamUrl)) return null
            intlSubPriorityByUrl[entry.streamUrl] = intlSubPriority
            return entry.copy(groupTitle = GROUP_INTL_SPORTS)
        }

        if (NON_US_TVG_ID_REGEX.containsMatchIn(tidLow) ||
            low == "tsn" ||
            NON_US_KEYWORDS.any { it in low }
        ) {
            return null
        }

        val isBayAreaLocalGroup = "Local Affiliates" in group || group == SLING_GROUP
        val targetGroup: String? = when {
            localMarket == LocalMarket.SAN_DIEGO &&
                tidLow in SD_TVG_IDS &&
                SD_NAME_HINTS.any { it in low } -> GROUP_SAN_DIEGO

            localMarket == LocalMarket.BAY_AREA &&
                isBayAreaLocalGroup &&
                tidLow in BAY_AREA_TVG_IDS &&
                BAY_AREA_REQUIRED_CITY in low -> GROUP_BAY_AREA

            group == SLING_GROUP && tidLow == TENNIS_CHANNEL_TVG_ID && low == "tennis channel" -> "US Sports"

            group == SLING_GROUP && tidLow == GOLF_CHANNEL_TVG_ID && low == "golf channel" -> {
                if (sawUsGolfInUsaGuide) {
                    preferredStreamUpgrades[GOLF_CHANNEL_TVG_ID] = entry.streamUrl
                    null
                } else {
                    "US Sports"
                }
            }

            group == SLING_GROUP && tidLow == HGTV_TVG_ID && low == "hgtv" -> {
                if (sawHgtvInUsaGuide) {
                    preferredStreamUpgrades[HGTV_TVG_ID] = entry.streamUrl
                    null
                } else {
                    "US Entertainment"
                }
            }

            group == SLING_GROUP && tidLow == PICKLEBALL_TV_TVG_ID && low == "pickleball tv" -> "US Sports"

            group == DIRECTV_GROUP && tidLow == PICKLE_TV_TVG_ID && low == "pickletv" -> "US Sports"

            group == SLING_GROUP && tidLow == TNT_TVG_ID && low == "tnt" -> {
                if (sawTntInUsaGuide) "US Entertainment" else "US Sports"
            }

            group == SLING_GROUP && tidLow == TNT_WEST_TVG_ID && low == "tnt west" -> "US Sports"

            group == USA_GUIDE_GROUP && usaSection != "LOCAL" -> {
                if (usaSection == "US Entertainment" && MOVIE_KEYWORDS.any { it in low }) {
                    "US Movies"
                } else {
                    usaSection
                }
            }

            group in SPORTS_GROUPS -> SPORTS_GROUPS[group]

            else -> null
        }

        if (targetGroup == null || !seenUrls.add(entry.streamUrl)) {
            return null
        }

        if (group == USA_GUIDE_GROUP) {
            when (tidLow) {
                HGTV_TVG_ID -> sawHgtvInUsaGuide = true
                GOLF_CHANNEL_TVG_ID -> sawUsGolfInUsaGuide = true
                TNT_TVG_ID -> sawTntInUsaGuide = true
                PICKLEBALL_TV_TVG_ID -> {
                    sawPickleballInUsaGuide = true
                    if (entry.logoUrl.startsWith("https://", ignoreCase = true)) {
                        pickleballUsaLogo = entry.logoUrl
                    }
                }
            }
        }

        val (normalizedName, normalizedTvgId) = when {
            tidLow == TENNIS_CHANNEL_TVG_ID -> "Tennis Channel" to "TennisChannel.us"
            tidLow == GOLF_CHANNEL_TVG_ID && group == SLING_GROUP -> "Golf Channel" to "golfchannel.us"
            tidLow == HGTV_TVG_ID && group == SLING_GROUP -> "HGTV" to "hgtv.us"
            tidLow == PICKLEBALL_TV_TVG_ID && group == USA_GUIDE_GROUP ->
                "Pickleball TV (PBTV)" to "pickleballtv.us"
            tidLow == PICKLEBALL_TV_TVG_ID && group == SLING_GROUP -> {
                val label = if (sawPickleballInUsaGuide) "Pickleball TV (PBTV Backup)" else "Pickleball TV (PBTV)"
                label to "pickleballtv.us"
            }
            tidLow == PICKLE_TV_TVG_ID && group == DIRECTV_GROUP ->
                "PickleTV" to "pickletv.us"
            tidLow == TNT_TVG_ID && group == SLING_GROUP ->
                "TNT" to "tnt.us"
            tidLow == TNT_WEST_TVG_ID && group == SLING_GROUP ->
                "TNT (West)" to "TNTPacific.us"
            targetGroup == GROUP_BAY_AREA ->
                normalizeBayAreaName(tidLow, entry.name) to entry.tvgId
            else -> entry.name to entry.tvgId
        }
        val normalizedLogo = if (
            tidLow == PICKLEBALL_TV_TVG_ID &&
            group == SLING_GROUP &&
            pickleballUsaLogo.isNotBlank() &&
            entry.logoUrl.startsWith("http://", ignoreCase = true)
        ) {
            pickleballUsaLogo
        } else {
            entry.logoUrl
        }
        val normalizedEntry = entry.copy(
            name = normalizedName,
            logoUrl = normalizedLogo,
            groupTitle = targetGroup,
            tvgId = normalizedTvgId
        )
        if (targetGroup == GROUP_BAY_AREA) {
            val rank = bayAreaSourceRank(group, entry.name, low)
            val prev = bestBayAreaByTvg[tidLow]
            if (prev == null || rank > prev.first) {
                bestBayAreaByTvg[tidLow] = rank to normalizedEntry
            }
        }
        return normalizedEntry
    }

    private fun normalizeBayAreaName(tidLow: String, fallbackName: String): String = when (tidLow) {
        "kntv.us" -> "NBC 11 (KNTV) San Francisco HD"
        "kpix.us" -> "CBS 5 (KPIX) San Francisco HD"
        "kgo.us" -> "ABC 7 (KGO) San Francisco HD"
        "ktvu.us" -> "FOX 2 (KTVU) San Francisco HD"
        "kqed.us" -> "PBS 9 (KQED) San Francisco HD"
        else -> fallbackName
    }

    private fun bayAreaSourceRank(group: String, rawName: String, rawNameLow: String): Int = when {
        group == SLING_GROUP -> 30
        "ᴿᴬᵂ" in rawName || "(d)" in rawNameLow -> 20
        "hd" in rawNameLow || "ᴴᴰ" in rawName || "1080" in rawNameLow -> 15
        else -> 10
    }

    /** Applies Bay Area per-network dedup, US stream upgrades, and priority sorting cleanly. */
    fun finalizeEntries(entries: List<ParsedM3uChannel>): List<ParsedM3uChannel> {
        val dedupedBayArea = if (bestBayAreaByTvg.isEmpty()) {
            entries
        } else {
            val emittedBayTvgs = HashSet<String>(bestBayAreaByTvg.size)
            entries.mapNotNull { entry ->
                if (entry.groupTitle == GROUP_BAY_AREA) {
                    val tidLow = entry.tvgId.trim().lowercase(Locale.US)
                    if (emittedBayTvgs.add(tidLow)) {
                        bestBayAreaByTvg[tidLow]?.second ?: entry
                    } else {
                        null
                    }
                } else {
                    entry
                }
            }
        }
        val upgraded = if (preferredStreamUpgrades.isEmpty()) {
            dedupedBayArea
        } else {
            val seenFinalUrls = HashSet<String>(dedupedBayArea.size)
            dedupedBayArea.mapNotNull { entry ->
                val upgradedUrl = preferredStreamUpgrades[entry.tvgId.trim().lowercase(Locale.US)]
                val resolved = if (upgradedUrl != null) entry.copy(streamUrl = upgradedUrl) else entry
                if (seenFinalUrls.add(resolved.streamUrl)) resolved else null
            }
        }
        if (intlSubPriorityByUrl.isEmpty() && bestBayAreaByTvg.isEmpty()) return upgraded
        return upgraded.sortedWith(
            compareBy<ParsedM3uChannel> { groupPriority(it.groupTitle) }
                .thenBy { entry ->
                    when (entry.groupTitle) {
                        GROUP_BAY_AREA -> BAY_AREA_DISPLAY_ORDER[entry.tvgId.trim().lowercase(Locale.US)] ?: 99
                        GROUP_INTL_SPORTS -> intlSubPriorityByUrl[entry.streamUrl] ?: 99
                        else -> 0
                    }
                }
        )
    }

    companion object {
        const val USA_GUIDE_GROUP = "🇺🇸 TV Guide (USA)"
        const val UK_GUIDE_GROUP = "🇬🇧 TV Guide (UK)"
        const val CANADA_GUIDE_GROUP = "🇨🇦 TV Guide (Canada)"
        const val GROUP_US_LOCALS = "US Locals"
        const val GROUP_SAN_DIEGO = "San Diego Locals"
        const val GROUP_BAY_AREA = "Bay Area Locals"
        const val GROUP_INTL_SPORTS = "UK & International Sports"

        private const val GROUP_EPL = "⚽️ EPL Premier League"
        private const val GROUP_HUB_PREMIER = "UK| HUB PREMIER"
        private const val GROUP_LA_LIGA = "UK| LA LIGA TEAM PPV"
        private const val GROUP_UEFA = "⚽️ UEFA"

        private const val SLING_GROUP = "🌀 Sling TV"
        private const val DIRECTV_GROUP = "🥏 DirecTV"
        private const val TENNIS_CHANNEL_TVG_ID = "tennischannel.us"
        private const val GOLF_CHANNEL_TVG_ID = "golfchannel.us"
        private const val HGTV_TVG_ID = "hgtv.us"
        private const val TNT_TVG_ID = "tnt.us"
        private const val TNT_WEST_TVG_ID = "tntpacific.us"
        private const val PICKLEBALL_TV_TVG_ID = "pickleballtv.us"
        private const val PICKLE_TV_TVG_ID = "pickletv.us"
        private val STATE_HEADER_REGEX = Regex("^[A-Z ]{3,20}$")
        private val EMPTY_EVENT_SLOT_REGEX = Regex(".*[-:]\\s*$")
        private val CANADA_SPORTS_PREFIXES = listOf("tsn", "sportsnet", "one soccer", "bein sports")

        // Reject explicit non-US regional EPG suffixes (.uk, .ca, .au, .nz, .ie, .nl, etc., including .ca2/.uk2).
        // Do NOT include .gr here — the M3U uses local.gr / netflix.gr on US NFL Sunday Ticket & CFB entries.
        private val NON_US_TVG_ID_REGEX = Regex(
            "\\.(uk|ca|au|nz|ie|nl|de|fr|es|it|pt|mx|br|in|za|se|no|dk|fi|pl|be|ch|at|jp|kr|sg|hk|tw)\\d*$",
            RegexOption.IGNORE_CASE
        )

        private val SD_TVG_IDS = setOf(
            "knsd.us",
            "kfmb.us",
            "kgtv.us",
            "kswbdt.us",
            "kpbsdt.us",
            "nbcsandiego.us",
            "abcsandiego.us"
        )

        private val SD_NAME_HINTS = listOf(
            "san diego",
            "knsd",
            "kfmb",
            "kgtv",
            "kswb",
            "kpbs"
        )

        private const val BAY_AREA_REQUIRED_CITY = "san francisco"

        private val BAY_AREA_TVG_IDS = setOf(
            "kntv.us",
            "kpix.us",
            "kgo.us",
            "ktvu.us",
            "kqed.us"
        )

        private val BAY_AREA_DISPLAY_ORDER = mapOf(
            "kntv.us" to 0,
            "kpix.us" to 1,
            "kgo.us" to 2,
            "ktvu.us" to 3,
            "kqed.us" to 4
        )

        private val NON_US_KEYWORDS = listOf(
            "tsn ",
            "sky sports",
            "sky cinema",
            "sportsnet one",
            "sportsnet east",
            "sportsnet 360",
            "sportsnet world",
            "sportsnet event",
            "tnt sports",
            "(canada)",
            "(uk)",
            "(netherlands)",
            "bbc news",
            "ca en:",
            "uk:"
        )

        private val MOVIE_KEYWORDS = listOf(
            "hbo",
            "showtime",
            "shoxbet",
            "starz",
            "cinemax",
            "mgm+",
            "fx movie",
            "screenpix",
            "amazon movies",
            "the movies",
            "movieplex",
            "sony movie",
            "the movie channel",
            "adam sandler",
            "sports movies"
        )

        private val PLACEHOLDER_PHRASES = listOf(
            "no game today",
            "no match today",
            "no events today",
            "no ufc events today",
            "no event scheduled",
            "no event streaming",
            "no event today",
            "- no event"
        )

        private val SPORTS_GROUPS = mapOf(
            "🏈 NFL Sunday Ticket" to "NFL Sunday Ticket",
            "🏀 NBA League Pass" to "NBA League Pass",
            "⚾️ MLB.tv" to "MLB.tv",
            "🏒 NHL Center Ice" to "NHL Center Ice",
            "🏟️ College Football" to "College Football",
            "🏟️ College Basketball" to "College Basketball",
            "⚽️ MLS Direct Kick" to "MLS Direct Kick",
            "🎟️ PPV Event" to "Live PPV & Events",
            "🥊 UFC Fight Pass" to "Live PPV & Events",
            "🏎️ Formula 1" to "Live PPV & Events",
            "⛳️ Golf" to "Live PPV & Events"
        )

        private val PRECURATED_SHARED_GROUPS = setOf(
            GROUP_US_LOCALS,
            "US Sports",
            GROUP_INTL_SPORTS,
            "US News",
            "US Entertainment",
            "US Movies",
            "US Kids",
            "NFL Sunday Ticket",
            "NBA League Pass",
            "MLB.tv",
            "NHL Center Ice",
            "College Football",
            "College Basketball",
            "MLS Direct Kick",
            "Live PPV & Events"
        )

        private val GROUP_PRIORITY = mapOf(
            GROUP_US_LOCALS to 0,
            GROUP_SAN_DIEGO to 0,
            GROUP_BAY_AREA to 0,
            "US Sports" to 1,
            GROUP_INTL_SPORTS to 2,
            "US News" to 3,
            "US Entertainment" to 4,
            "US Movies" to 5,
            "US Kids" to 6,
            "NFL Sunday Ticket" to 7,
            "NBA League Pass" to 8,
            "MLB.tv" to 9,
            "NHL Center Ice" to 10,
            "College Football" to 11,
            "College Basketball" to 12,
            "MLS Direct Kick" to 13,
            "Live PPV & Events" to 14
        )

        fun groupPriority(groupTitle: String): Int = GROUP_PRIORITY[groupTitle] ?: 99
    }
}
