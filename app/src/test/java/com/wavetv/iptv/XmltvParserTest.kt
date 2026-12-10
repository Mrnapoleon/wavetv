package com.wavetv.iptv

import com.wavetv.iptv.data.parser.ParsedEpgProgram
import com.wavetv.iptv.data.parser.XmltvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream

class XmltvParserTest {

    private val sampleXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="espn.us">
            <display-name>ESPN</display-name>
          </channel>
          <channel id="xmltv_cnn_1">
            <display-name>CNN HD</display-name>
          </channel>
          <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="espn.us">
            <title>SportsCenter Live</title>
            <desc>Evening sports highlights.</desc>
            <category>Sports</category>
          </programme>
          <programme start="20261124183000 +0000" stop="20261124193000 +0000" channel="xmltv_cnn_1">
            <title>World News Tonight</title>
            <category>News</category>
          </programme>
          <programme start="20261120100000 +0000" stop="20261120110000 +0000" channel="espn.us">
            <title>Old Out-Of-Window Show</title>
          </programme>
          <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="unknown.channel">
            <title>Ignored Unknown Channel Show</title>
          </programme>
        </tv>
    """.trimIndent()

    @Test
    fun parsesPlainAndGzippedXmltvWithDisplayNameFallbackAndOffset() {
        val windowStart = XmltvParser.parseXmltvTimestamp("20261124120000 +0000")!!
        val windowEnd = XmltvParser.parseXmltvTimestamp("20261125120000 +0000")!!

        val knownIds = setOf("espn.us", "name:cnnhd")
        val nameMap = mapOf(
            "espn" to listOf("espn.us"),
            "cnnhd" to listOf("name:cnnhd")
        )

        val plainOut = mutableListOf<ParsedEpgProgram>()
        val countPlain = XmltvParser.parse(
            inputStream = ByteArrayInputStream(sampleXml.toByteArray(Charsets.UTF_8)),
            epgOffsetMinutes = 60,
            knownTvgIds = knownIds,
            normalizedNameToTvgIds = nameMap,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { plainOut.addAll(it) }
        )

        assertEquals(2, countPlain)
        assertEquals("espn.us", plainOut[0].channelTvgId)
        assertEquals("SportsCenter Live", plainOut[0].title)
        assertEquals("Sports", plainOut[0].category)
        val expectedShiftedStart = XmltvParser.parseXmltvTimestamp("20261124190000 +0000")!!
        assertEquals(expectedShiftedStart, plainOut[0].startTimeMs)

        // Fallback via <display-name>CNN HD</display-name> -> "name:cnnhd"
        assertEquals("name:cnnhd", plainOut[1].channelTvgId)
        assertEquals("World News Tonight", plainOut[1].title)

        // Gzipped XMLTV support (.xml.gz)
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(sampleXml.toByteArray(Charsets.UTF_8)) }
        val gzOut = mutableListOf<ParsedEpgProgram>()
        val countGz = XmltvParser.parse(
            inputStream = ByteArrayInputStream(baos.toByteArray()),
            epgOffsetMinutes = 0,
            knownTvgIds = knownIds,
            normalizedNameToTvgIds = nameMap,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { gzOut.addAll(it) }
        )
        assertEquals(2, countGz)
        assertEquals("SportsCenter Live", gzOut[0].title)
    }

    @Test
    fun resolvesCaseInsensitiveChannelIdsWithoutChannelHeader() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="WBREDT.US">
                <title>NBC Nightly News</title>
              </programme>
            </tv>
        """.trimIndent()
        val windowStart = XmltvParser.parseXmltvTimestamp("20261124120000 +0000")!!
        val windowEnd = XmltvParser.parseXmltvTimestamp("20261125120000 +0000")!!
        val out = mutableListOf<ParsedEpgProgram>()
        val count = XmltvParser.parse(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            knownTvgIds = setOf("wbredt.us"),
            normalizedNameToTvgIds = emptyMap(),
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { out.addAll(it) }
        )
        assertEquals(1, count)
        assertEquals("wbredt.us", out[0].channelTvgId)
        assertEquals("NBC Nightly News", out[0].title)
    }

    @Test
    fun blocksForeignRegionDisplayNameContaminationAndDeduplicatesCaseVariants() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="hgtv.uk">
                <display-name>HGTV</display-name>
              </channel>
              <channel id="hgtv.ca">
                <display-name>HGTV</display-name>
              </channel>
              <channel id="HGTV.us">
                <display-name>HGTV</display-name>
              </channel>
              <channel id="hgtv.us">
                <display-name>HGTV</display-name>
              </channel>
              <channel id="bbcnews.uk">
                <display-name>BBC News</display-name>
                <display-name>Nbc News Now</display-name>
              </channel>
              <channel id="nbcnewsnow.us">
                <display-name>NBC News Now</display-name>
              </channel>
              <programme start="20261124180000 +0000" stop="20261124220000 +0000" channel="hgtv.uk">
                <title>HGTV - UK</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="hgtv.ca">
                <title>Canadian HGTV</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="HGTV.us">
                <title>Big Bargain Holiday Showdown</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="hgtv.us">
                <title>Big Bargain Holiday Showdown</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="bbcnews.uk">
                <title>BBC World</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="nbcnewsnow.us">
                <title>Hallie Jackson NOW</title>
              </programme>
            </tv>
        """.trimIndent()
        val windowStart = XmltvParser.parseXmltvTimestamp("20261124120000 +0000")!!
        val windowEnd = XmltvParser.parseXmltvTimestamp("20261125120000 +0000")!!
        val knownIds = setOf("hgtv.us", "nbcnewsnow.us")
        val nameMap = mapOf(
            "hgtv" to listOf("hgtv.us"),
            "nbcnewsnow" to listOf("nbcnewsnow.us")
        )
        val out = mutableListOf<ParsedEpgProgram>()
        val count = XmltvParser.parse(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            knownTvgIds = knownIds,
            normalizedNameToTvgIds = nameMap,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { out.addAll(it) }
        )

        assertEquals(2, count)
        assertEquals(2, out.size)
        assertEquals("hgtv.us" to "Big Bargain Holiday Showdown", out[0].channelTvgId to out[0].title)
        assertEquals("nbcnewsnow.us" to "Hallie Jackson NOW", out[1].channelTvgId to out[1].title)
    }

    @Test
    fun blocksForeignRegionFallbackEvenWhenUsChannelMissingFromXmltv() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="hgtv.uk">
                <display-name>HGTV</display-name>
              </channel>
              <programme start="20261124180000 +0000" stop="20261124220000 +0000" channel="hgtv.uk">
                <title>HGTV - UK</title>
              </programme>
            </tv>
        """.trimIndent()
        val windowStart = XmltvParser.parseXmltvTimestamp("20261124120000 +0000")!!
        val windowEnd = XmltvParser.parseXmltvTimestamp("20261125120000 +0000")!!
        val out = mutableListOf<ParsedEpgProgram>()
        val count = XmltvParser.parse(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            knownTvgIds = setOf("hgtv.us"),
            normalizedNameToTvgIds = mapOf("hgtv" to listOf("hgtv.us")),
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { out.addAll(it) }
        )

        assertEquals(0, count)
        assertEquals(0, out.size)
    }

    @Test
    fun parsesExplicitUkAndIntlSportsEpgAlongsideUsWithoutCrossContamination() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="hgtv.uk">
                <display-name>HGTV</display-name>
              </channel>
              <channel id="hgtv.us">
                <display-name>HGTV</display-name>
              </channel>
              <channel id="skysportspremierleague.uk">
                <display-name>Sky Sports Premier League</display-name>
              </channel>
              <channel id="tntsports1.uk">
                <display-name>TNT Sports 1</display-name>
              </channel>
              <channel id="laligatv.uk">
                <display-name>LaLiga TV</display-name>
              </channel>
              <programme start="20261124180000 +0000" stop="20261124220000 +0000" channel="hgtv.uk">
                <title>HGTV - UK</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124190000 +0000" channel="hgtv.us">
                <title>House Hunters</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124200000 +0000" channel="skysportspremierleague.uk">
                <title>Premier League Live</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124200000 +0000" channel="tntsports1.uk">
                <title>FA Cup Live</title>
              </programme>
              <programme start="20261124180000 +0000" stop="20261124200000 +0000" channel="laligatv.uk">
                <title>El Clasico</title>
              </programme>
            </tv>
        """.trimIndent()
        val windowStart = XmltvParser.parseXmltvTimestamp("20261124120000 +0000")!!
        val windowEnd = XmltvParser.parseXmltvTimestamp("20261125120000 +0000")!!
        val knownIds = setOf(
            "hgtv.us",
            "skysportspremierleague.uk",
            "tntsports1.uk",
            "laligatv.uk"
        )
        val out = mutableListOf<ParsedEpgProgram>()
        val count = XmltvParser.parse(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            knownTvgIds = knownIds,
            normalizedNameToTvgIds = mapOf("hgtv" to listOf("hgtv.us")),
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { out.addAll(it) }
        )

        assertEquals(4, count)
        assertEquals(
            mapOf(
                "hgtv.us" to "House Hunters",
                "skysportspremierleague.uk" to "Premier League Live",
                "tntsports1.uk" to "FA Cup Live",
                "laligatv.uk" to "El Clasico"
            ),
            out.associate { it.channelTvgId to it.title }
        )
    }

    private fun utcMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        OffsetDateTime.of(year, month, day, hour, minute, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun parsesXmltvTimestampOffsetVariants() {
        val expected1800Utc = utcMs(2026, 11, 24, 18, 0)
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("20261124180000 +0000"))
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("20261124180000+0000"))
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("20261124180000  +00:00"))
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("20261124180000"))
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("20261124180000Z"))
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("202611241800 +0000"))
        assertEquals(expected1800Utc, XmltvParser.parseXmltvTimestamp("202611241800"))

        // 18:00 at +05:30 is 12:30 UTC
        assertEquals(utcMs(2026, 11, 24, 12, 30), XmltvParser.parseXmltvTimestamp("20261124180000 +05:30"))
        assertEquals(utcMs(2026, 11, 24, 12, 30), XmltvParser.parseXmltvTimestamp("20261124180000+0530"))
        // 18:00 at -08:00 is 02:00 UTC the next day
        assertEquals(utcMs(2026, 11, 25, 2, 0), XmltvParser.parseXmltvTimestamp("20261124180000-0800"))
        assertEquals(utcMs(2026, 11, 25, 2, 0), XmltvParser.parseXmltvTimestamp("20261124180000 -08:00"))

        assertNull(XmltvParser.parseXmltvTimestamp(""))
        assertNull(XmltvParser.parseXmltvTimestamp("not a time"))
    }

    @Test
    fun missingStopDefaultsToThirtyMinutesAfterStartWithOffsetAppliedOnce() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <programme start="20261124180000+0000" channel="espn.us">
                <title>Open-Ended Show</title>
              </programme>
              <programme start="20261124100000-0800" stop="20261124110000-0800" channel="espn.us">
                <title>Pacific Show</title>
              </programme>
            </tv>
        """.trimIndent()
        val windowStart = utcMs(2026, 11, 24, 12, 0)
        val windowEnd = utcMs(2026, 11, 25, 12, 0)
        val out = mutableListOf<ParsedEpgProgram>()
        val count = XmltvParser.parse(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            epgOffsetMinutes = 60,
            knownTvgIds = setOf("espn.us"),
            normalizedNameToTvgIds = emptyMap(),
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            onChunk = { out.addAll(it) }
        )

        assertEquals(2, count)
        val openEnded = out.first { it.title == "Open-Ended Show" }
        // 18:00 UTC + 60 min offset = 19:00; end = start + 30 min (offset NOT applied a second time)
        assertEquals(utcMs(2026, 11, 24, 19, 0), openEnded.startTimeMs)
        assertEquals(utcMs(2026, 11, 24, 19, 30), openEnded.endTimeMs)

        val pacific = out.first { it.title == "Pacific Show" }
        // 10:00-08:00 = 18:00 UTC, + 60 min offset = 19:00 UTC
        assertEquals(utcMs(2026, 11, 24, 19, 0), pacific.startTimeMs)
        assertEquals(utcMs(2026, 11, 24, 20, 0), pacific.endTimeMs)
    }
}
