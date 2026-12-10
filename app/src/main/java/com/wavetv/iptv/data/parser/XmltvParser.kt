package com.wavetv.iptv.data.parser

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream

data class ParsedEpgProgram(
    val channelTvgId: String,
    val title: String,
    val description: String,
    val category: String,
    val iconUrl: String,
    val startTimeMs: Long,
    val endTimeMs: Long
)

object XmltvParser {

    private const val TIER_EXACT = 3
    private const val TIER_CASE_INSENSITIVE = 2
    private const val TIER_NAME_FALLBACK = 1

    private val REGION_SUFFIX_REGEX = Regex(
        "\\.(us|uk|ca|au|nz|ie|nl|de|fr|es|it|pt|mx|br|in|za|se|no|dk|fi|pl|be|ch|at|jp|kr|sg|hk|tw)\\d*$",
        RegexOption.IGNORE_CASE
    )

    // "yyyyMMddHHmm[ss]" + optional whitespace + "+HHMM" / "+HH:MM" / "-HHMM" / "-HH:MM"
    private val XMLTV_OFFSET_TIMESTAMP_REGEX = Regex("^(\\d{12}(?:\\d{2})?)\\s*([+-])(\\d{2}):?(\\d{2})$")
    private val WHITESPACE_RUN_REGEX = Regex("\\s+")
    private val NON_ALNUM_CHAR_REGEX = Regex("[^a-z0-9]")

    private val formatterWithOffset: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z", Locale.US)
    private val formatterWithOffsetNoSeconds: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMddHHmm Z", Locale.US)
    private val formatterNoOffset: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US)
    private val formatterNoOffsetNoSeconds: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMddHHmm", Locale.US)

    fun normalizeChannelKey(name: String): String {
        return name.lowercase(Locale.US)
            .replace(NON_ALNUM_CHAR_REGEX, "")
    }

    internal fun extractRegionCode(channelId: String): String? {
        val match = REGION_SUFFIX_REGEX.find(channelId.trim().lowercase(Locale.US))
        return match?.groupValues?.getOrNull(1)
    }

    internal fun regionsConflict(xmltvChannelId: String, targetTvgId: String): Boolean {
        val xmlRegion = extractRegionCode(xmltvChannelId) ?: return false
        val targetRegion = extractRegionCode(targetTvgId) ?: return false
        return xmlRegion != targetRegion
    }

    fun parse(
        inputStream: InputStream,
        epgOffsetMinutes: Int = 0,
        knownTvgIds: Set<String>,
        normalizedNameToTvgIds: Map<String, List<String>>,
        windowStartMs: Long,
        windowEndMs: Long,
        chunkSize: Int = 1000,
        onChunk: (List<ParsedEpgProgram>) -> Unit
    ): Int {
        val buffered = BufferedInputStream(inputStream, 32 * 1024)
        buffered.mark(4)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()

        val decompressed: InputStream = if (b1 == 0x1f && b2 == 0x8b) {
            GZIPInputStream(buffered, 32 * 1024)
        } else {
            buffered
        }

        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
        }
        val parser = factory.newPullParser()
        parser.setInput(decompressed, "UTF-8")

        // Maps each canonical target tvgId -> best (xmltvChannelId, matchTier)
        val lowerTvgIdMap = HashMap<String, String>(knownTvgIds.size).apply {
            for (id in knownTvgIds) {
                put(id.lowercase(Locale.US), id)
            }
        }
        val seenXmltvChannelIds = HashSet<String>()
        val bestSourceForTarget = HashMap<String, Pair<String, Int>>(knownTvgIds.size)
        val xmltvChannelToTargets = HashMap<String, MutableList<String>>()
        val emittedSlotsByTarget = HashMap<String, HashSet<String>>()
        var reverseMapDirty = false

        fun considerBinding(targetId: String, xmltvChannelId: String, tier: Int) {
            if (tier == TIER_NAME_FALLBACK) {
                if (regionsConflict(xmltvChannelId, targetId)) return
                if (!targetId.startsWith("name:") && extractRegionCode(targetId) == null) {
                    val xmlRegion = extractRegionCode(xmltvChannelId)
                    if (xmlRegion != null && xmlRegion != "us") return
                }
            }
            val existing = bestSourceForTarget[targetId]
            if (existing == null || tier > existing.second) {
                bestSourceForTarget[targetId] = xmltvChannelId to tier
                reverseMapDirty = true
            }
        }

        fun rebuildReverseMapIfNeeded() {
            if (!reverseMapDirty) return
            xmltvChannelToTargets.clear()
            for ((targetId, sourcePair) in bestSourceForTarget) {
                xmltvChannelToTargets.getOrPut(sourcePair.first) { ArrayList(2) }.add(targetId)
            }
            reverseMapDirty = false
        }

        fun bindById(xmltvId: String): Boolean {
            if (xmltvId in knownTvgIds) {
                considerBinding(xmltvId, xmltvId, TIER_EXACT)
                return true
            }
            lowerTvgIdMap[xmltvId.lowercase(Locale.US)]?.let { target ->
                considerBinding(target, xmltvId, TIER_CASE_INSENSITIVE)
                return true
            }
            val normId = normalizeChannelKey(xmltvId)
            if (normId.isNotEmpty()) {
                normalizedNameToTvgIds[normId]?.forEach { target ->
                    considerBinding(target, xmltvId, TIER_NAME_FALLBACK)
                }
            }
            return false
        }

        val buffer = ArrayList<ParsedEpgProgram>(chunkSize)
        var totalInserted = 0
        val offsetMs = epgOffsetMinutes * 60_000L

        var currentChannelId: String? = null
        var currentChannelHadDirectMatch = false
        var currentProgramChannel: String? = null
        var currentTargets: List<String> = emptyList()
        var currentStartMs = 0L
        var currentEndMs = 0L
        var currentTitle = ""
        var currentDesc = ""
        var currentCategory = ""
        var currentIconUrl = ""
        var inChannel = false
        var inProgramme = false
        var skipCurrentProgramme = false

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase(Locale.US)) {
                        "channel" -> {
                            inChannel = true
                            currentChannelHadDirectMatch = false
                            currentChannelId = parser.getAttributeValue(null, "id")?.trim()
                            if (!currentChannelId.isNullOrEmpty()) {
                                seenXmltvChannelIds.add(currentChannelId)
                                currentChannelHadDirectMatch = bindById(currentChannelId)
                            }
                        }

                        "display-name" -> {
                            if (inChannel && !currentChannelId.isNullOrEmpty() && !currentChannelHadDirectMatch) {
                                val displayName = readTextSafely(parser)
                                val normDisplay = normalizeChannelKey(displayName)
                                if (normDisplay.isNotEmpty()) {
                                    normalizedNameToTvgIds[normDisplay]?.forEach { target ->
                                        considerBinding(target, currentChannelId, TIER_NAME_FALLBACK)
                                    }
                                }
                            }
                        }

                        "programme" -> {
                            inProgramme = true
                            currentProgramChannel = parser.getAttributeValue(null, "channel")?.trim()
                            val startStr = parser.getAttributeValue(null, "start")?.trim().orEmpty()
                            val stopStr = parser.getAttributeValue(null, "stop")?.trim().orEmpty()
                            val parsedStartMs = parseXmltvTimestamp(startStr)
                            val parsedStopMs = parseXmltvTimestamp(stopStr)
                            // Missing/unparseable start stays 0 so the window check rejects it.
                            currentStartMs = if (parsedStartMs != null) parsedStartMs + offsetMs else 0L
                            // Missing stop: default 30 min after the (already offset) start; offset applied once.
                            currentEndMs = if (parsedStopMs != null) {
                                parsedStopMs + offsetMs
                            } else {
                                currentStartMs + 30 * 60_000L
                            }

                            val inWindow = currentStartMs > 0L &&
                                currentEndMs > currentStartMs &&
                                currentEndMs >= windowStartMs &&
                                currentStartMs <= windowEndMs

                            currentTargets = if (inWindow && !currentProgramChannel.isNullOrEmpty()) {
                                if (currentProgramChannel !in seenXmltvChannelIds) {
                                    seenXmltvChannelIds.add(currentProgramChannel)
                                    bindById(currentProgramChannel)
                                }
                                rebuildReverseMapIfNeeded()
                                xmltvChannelToTargets[currentProgramChannel].orEmpty()
                            } else {
                                emptyList()
                            }

                            skipCurrentProgramme = !inWindow || currentTargets.isEmpty()
                            if (!skipCurrentProgramme) {
                                currentTitle = ""
                                currentDesc = ""
                                currentCategory = ""
                                currentIconUrl = ""
                            }
                        }

                        "title" -> if (inProgramme && !skipCurrentProgramme && currentTitle.isEmpty()) {
                            currentTitle = readTextSafely(parser)
                        }

                        "desc" -> if (inProgramme && !skipCurrentProgramme && currentDesc.isEmpty()) {
                            currentDesc = readTextSafely(parser)
                        }

                        "category" -> if (inProgramme && !skipCurrentProgramme && currentCategory.isEmpty()) {
                            currentCategory = readTextSafely(parser)
                        }

                        "icon" -> if (inProgramme && !skipCurrentProgramme && currentIconUrl.isEmpty()) {
                            currentIconUrl = parser.getAttributeValue(null, "src")?.trim().orEmpty()
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase(Locale.US)) {
                        "channel" -> {
                            inChannel = false
                            currentChannelId = null
                            currentChannelHadDirectMatch = false
                        }

                        "programme" -> {
                            if (inProgramme && !skipCurrentProgramme && currentTitle.isNotBlank()) {
                                val slotKey = "$currentStartMs:$currentEndMs"
                                for (targetTvgId in currentTargets) {
                                    val emittedSlots = emittedSlotsByTarget.getOrPut(targetTvgId) { HashSet() }
                                    if (!emittedSlots.add(slotKey)) continue
                                    buffer.add(
                                        ParsedEpgProgram(
                                            channelTvgId = targetTvgId,
                                            title = currentTitle,
                                            description = currentDesc,
                                            category = currentCategory,
                                            iconUrl = currentIconUrl,
                                            startTimeMs = currentStartMs,
                                            endTimeMs = currentEndMs
                                        )
                                    )
                                    totalInserted++
                                }
                                if (buffer.size >= chunkSize) {
                                    onChunk(buffer.toList())
                                    buffer.clear()
                                }
                            }
                            inProgramme = false
                            skipCurrentProgramme = false
                            currentProgramChannel = null
                            currentTargets = emptyList()
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        if (buffer.isNotEmpty()) {
            onChunk(buffer.toList())
            buffer.clear()
        }

        return totalInserted
    }

    private fun readTextSafely(parser: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(parser.text ?: "")
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return sb.toString().trim()
    }

    internal fun parseXmltvTimestamp(raw: String): Long? {
        if (raw.isBlank()) return null
        val cleaned = raw.trim().replace(WHITESPACE_RUN_REGEX, " ")
        return try {
            val offsetMatch = XMLTV_OFFSET_TIMESTAMP_REGEX.matchEntire(cleaned)
            when {
                offsetMatch != null -> {
                    // Normalize "20261124180000+05:30" / "... -0800" etc. to "yyyyMMddHHmmss +HHMM"
                    val (dateTime, sign, offH, offM) = offsetMatch.destructured
                    val normalized = "$dateTime $sign$offH$offM"
                    val formatter = if (dateTime.length == 14) formatterWithOffset else formatterWithOffsetNoSeconds
                    OffsetDateTime.parse(normalized, formatter).toInstant().toEpochMilli()
                }
                cleaned.endsWith("Z", ignoreCase = true) -> {
                    val base = cleaned.dropLast(1).trim()
                    val ldt = if (base.length >= 14) {
                        LocalDateTime.parse(base.take(14), formatterNoOffset)
                    } else {
                        LocalDateTime.parse(base.take(12), formatterNoOffsetNoSeconds)
                    }
                    ldt.toInstant(ZoneOffset.UTC).toEpochMilli()
                }
                cleaned.length >= 14 -> {
                    LocalDateTime.parse(cleaned.take(14), formatterNoOffset)
                        .toInstant(ZoneOffset.UTC)
                        .toEpochMilli()
                }
                cleaned.length >= 12 -> {
                    LocalDateTime.parse(cleaned.take(12), formatterNoOffsetNoSeconds)
                        .toInstant(ZoneOffset.UTC)
                        .toEpochMilli()
                }
                else -> Instant.parse(cleaned).toEpochMilli()
            }
        } catch (_: Exception) {
            null
        }
    }
}
