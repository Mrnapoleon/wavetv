package com.wavetv.iptv

import com.wavetv.iptv.network.XtreamUrlBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class XtreamUrlBuilderTest {

    @Test
    fun normalizesServerUrlsAndBuildsUrlsWithEncodedSpecialChars() {
        assertEquals(
            "http://tv.example.com:8080",
            XtreamUrlBuilder.normalizeServerUrl("  tv.example.com:8080/  ")
        )
        assertEquals(
            "https://tv.example.com:8443/sub",
            XtreamUrlBuilder.normalizeServerUrl("https://tv.example.com:8443/sub/get.php?foo=bar")
        )
        assertEquals(
            "http://tv.example.com",
            XtreamUrlBuilder.normalizeServerUrl("http://tv.example.com/player_api.php")
        )

        val m3u = XtreamUrlBuilder.buildM3uUrl(
            serverUrl = "tv.example.com:8080/",
            username = "user+1@home",
            password = "p&w#123+=",
            outputFormat = "ts"
        )
        assertEquals(
            "http://tv.example.com:8080/get.php?username=user%2B1%40home&password=p%26w%23123%2B%3D&type=m3u_plus&output=ts",
            m3u
        )

        val epg = XtreamUrlBuilder.buildEpgUrl("https://tv.example.com/", "alice", "s3cr3t")
        assertEquals(
            "https://tv.example.com/xmltv.php?username=alice&password=s3cr3t",
            epg
        )

        val api = XtreamUrlBuilder.buildPlayerApiUrl("tv.example.com:8080", "alice", "s3cr3t")
        assertEquals(
            "http://tv.example.com:8080/player_api.php?username=alice&password=s3cr3t",
            api
        )
    }

    @Test
    fun parsesXtreamM3uUrlsAndReturnsNullForNonXtreamUrls() {
        val tsUrl = XtreamUrlBuilder.buildM3uUrl(
            serverUrl = "http://vip.example.top:8080",
            username = "user+1@home",
            password = "p&w#123+=",
            outputFormat = "ts"
        )
        val parsedTs = XtreamUrlBuilder.parseXtreamM3uUrl(tsUrl)
        assertNotNull(parsedTs)
        assertEquals("http://vip.example.top:8080", parsedTs?.serverUrl)
        assertEquals("user+1@home", parsedTs?.username)
        assertEquals("p&w#123+=", parsedTs?.password)
        assertEquals("ts", parsedTs?.outputFormat)

        val hlsUrl = XtreamUrlBuilder.buildM3uUrl(
            serverUrl = "https://stream.example.com/xtream",
            username = "bob",
            password = "pass99",
            outputFormat = "m3u8"
        )
        val parsedHls = XtreamUrlBuilder.parseXtreamM3uUrl(hlsUrl)
        assertNotNull(parsedHls)
        assertEquals("https://stream.example.com/xtream", parsedHls?.serverUrl)
        assertEquals("bob", parsedHls?.username)
        assertEquals("pass99", parsedHls?.password)
        assertEquals("m3u8", parsedHls?.outputFormat)

        assertNull(XtreamUrlBuilder.parseXtreamM3uUrl("https://drive.usercontent.google.com/download?id=123"))
        assertNull(XtreamUrlBuilder.parseXtreamM3uUrl("https://example.com/playlist.m3u8"))
    }

    @Test
    fun redactsPasswordInQueryStringAndPathFormWithoutHidingUsername() {
        val url = "http://tv.example.com:8080/get.php?username=alice&password=superSecret123&type=m3u_plus&output=ts"
        assertEquals(
            "http://tv.example.com:8080/get.php?username=alice&password=••••••&type=m3u_plus&output=ts",
            XtreamUrlBuilder.redactPasswordForDisplay(url)
        )
        val livePath = "http://stream.example.com/live/alice/superSecret123/325051.ts"
        assertEquals(
            "http://stream.example.com/live/alice/••••••/325051.ts",
            XtreamUrlBuilder.redactPasswordForDisplay(livePath)
        )
    }
}
