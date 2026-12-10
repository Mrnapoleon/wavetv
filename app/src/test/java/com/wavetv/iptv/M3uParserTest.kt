package com.wavetv.iptv

import com.wavetv.iptv.data.parser.M3uHeader
import com.wavetv.iptv.data.parser.M3uParser
import com.wavetv.iptv.data.parser.ParsedM3uChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class M3uParserTest {

    @Test
    fun parsesHeaderAttributesExtgrpExtvlcoptAndBom() {
        val sample = "\uFEFF" + """
            #EXTM3U url-tvg="https://epg.example.com/guide.xml.gz,https://backup.example.com/e.xml"
            #EXTINF:-1 tvg-id="espn.us" tvg-chno="206" tvg-name="ESPN, HD" tvg-logo="http://img.test/espn.png" group-title="Sports, Live",ESPN HD
            #EXTVLCOPT:http-user-agent=TiviMate/4.7
            https://stream.example.com/espn/master.m3u8

            #EXTINF:-1 tvg-id="" group-title="",CNN International
            #EXTGRP:News
            #KODIPROP:inputstream.adaptive.manifest_type=hls
            http://stream.example.com/cnn/live.ts

            #EXTINF:-1,Unquoted Fallback
            https://stream.example.com/fallback.m3u8
        """.trimIndent()

        var header = M3uHeader()
        val parsed = mutableListOf<ParsedM3uChannel>()
        val result = M3uParser.parse(
            inputStream = ByteArrayInputStream(sample.toByteArray(Charsets.UTF_8)),
            chunkSize = 2,
            onHeader = { header = it },
            onChunk = { parsed.addAll(it) }
        )

        assertEquals("https://epg.example.com/guide.xml.gz", header.epgUrl)
        assertEquals(2, header.allEpgUrls.size)
        assertEquals(3, result.totalChannels)
        assertEquals(3, parsed.size)

        val ch1 = parsed[0]
        assertEquals(206, ch1.channelNumber)
        assertEquals("ESPN HD", ch1.name)
        assertEquals("espn.us", ch1.tvgId)
        assertEquals("ESPN, HD", ch1.tvgName)
        assertEquals("Sports, Live", ch1.groupTitle)
        assertEquals("http://img.test/espn.png", ch1.logoUrl)
        assertEquals("TiviMate/4.7", ch1.userAgentOverride)

        val ch2 = parsed[1]
        assertEquals(207, ch2.channelNumber)
        assertEquals("CNN International", ch2.name)
        assertEquals("News", ch2.groupTitle)
        assertEquals("http://stream.example.com/cnn/live.ts", ch2.streamUrl)

        val ch3 = parsed[2]
        assertEquals(208, ch3.channelNumber)
        assertEquals("Unquoted Fallback", ch3.name)
        assertEquals("Uncategorized", ch3.groupTitle)
        assertTrue(ch3.streamUrl.startsWith("https://"))
    }
}
