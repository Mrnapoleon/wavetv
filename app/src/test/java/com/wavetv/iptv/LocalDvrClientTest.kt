package com.wavetv.iptv

import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.dvr.ActiveRecordingStatus
import com.wavetv.iptv.dvr.DvrManager
import com.wavetv.iptv.dvr.LocalDvrClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDvrClientTest {

    @Test
    fun buildsExpectedStreamUrl() {
        assertEquals(
            "http://192.168.10.50:8788/api/recordings/42/stream",
            LocalDvrClient.buildStreamUrl("http://192.168.10.50:8788/", "42")
        )
    }

    @Test
    fun buildsStreamUrlWithEncodedToken() {
        assertEquals(
            "http://192.168.10.50:8788/api/recordings/42/stream?t=a%2Bb%2Fc%3D",
            LocalDvrClient.buildStreamUrl("http://192.168.10.50:8788/", "42", "a+b/c=")
        )
        assertEquals(
            "http://192.168.10.50:8788/api/recordings/42/stream",
            LocalDvrClient.buildStreamUrl("http://192.168.10.50:8788", " 42 ", "  ")
        )
    }

    @Test
    fun buildsLiveRelayUrlWithAndWithoutToken() {
        assertEquals(
            "http://192.168.10.50:8788/api/recordings/42/live",
            LocalDvrClient.buildLiveUrl("http://192.168.10.50:8788/", "42")
        )
        assertEquals(
            "http://192.168.10.50:8788/api/recordings/42/live?t=a%2Bb%2Fc%3D",
            LocalDvrClient.buildLiveUrl("http://192.168.10.50:8788/", " 42 ", "a+b/c=")
        )
    }

    @Test
    fun matchesChannelByIdOrCaseInsensitiveName() {
        val status = ActiveRecordingStatus(
            recordingId = 2L,
            channelId = 222L,
            channelName = "Comedy Central",
            programTitle = "The Daily Show",
            startedAtMs = 1L,
            scheduledEndMs = 2L,
            bytesRecorded = 100L,
            bytesUploaded = 100L,
            supportsLiveRelay = true
        )
        fun ch(id: Long, name: String) = ChannelEntity(
            id = id,
            playlistId = 1L,
            channelNumber = id.toInt(),
            name = name,
            tvgId = "",
            groupTitle = "Entertainment",
            streamUrl = "http://example.com/$id.ts"
        )
        assertTrue(status.matchesChannel(ch(222L, "COMEDY")))
        assertTrue(status.matchesChannel(ch(999L, "  comedy central  ")))
        assertFalse(status.matchesChannel(ch(999L, "ESPN")))
    }

    @Test
    fun normalizesRetentionHours() {
        assertEquals(0, LocalDvrClient.normalizeRetentionHours(0))
        assertEquals(10, LocalDvrClient.normalizeRetentionHours(-5))
        assertEquals(10, LocalDvrClient.normalizeRetentionHours(501))
        assertEquals(1, LocalDvrClient.normalizeRetentionHours(1))
        assertEquals(500, LocalDvrClient.normalizeRetentionHours(500))
        assertEquals(24, LocalDvrClient.normalizeRetentionHours(24))
    }

    @Test
    fun parsesActiveScheduledAndCompletedRecordings() {
        val json = """
            {
              "active": {
                "id": 7,
                "channel_id": 12,
                "channel_name": "ESPN",
                "program_title": "NBA Basketball",
                "actual_start_ms": 1795840000000,
                "scheduled_end_ms": 1795843600000,
                "bytes_recorded": 1048576,
                "status": "RECORDING",
                "live_relay": true
              },
              "scheduled": [
                {
                  "id": 8,
                  "channel_id": 15,
                  "channel_name": "ABC 7 (KGO) Bay Area HD",
                  "program_title": "Sunday Night Game",
                  "program_description": "Live broadcast",
                  "scheduled_start_ms": 1795850000000,
                  "scheduled_end_ms": 1795860000000,
                  "status": "SCHEDULED"
                }
              ],
              "recordings": [
                {
                  "id": 5,
                  "channel_name": "Sportsnet LA Lakers",
                  "program_title": "Lakers at Suns",
                  "program_description": "NBA game",
                  "file_name": "20261128_020000_Sportsnet_Lakers_5.ts",
                  "bytes_recorded": 52428800,
                  "duration_sec": 3600,
                  "created_iso": "2026-11-28T02:00:00Z"
                }
              ]
            }
        """.trimIndent()

        val status = LocalDvrClient.parseStatusJson(json)

        assertNotNull(status.active)
        assertEquals(7L, status.active!!.recordingId)
        assertEquals("ESPN", status.active!!.channelName)
        assertEquals(1048576L, status.active!!.bytesRecorded)
        assertTrue(status.active!!.supportsLiveRelay)

        val noRelayStatus = LocalDvrClient.parseStatusJson(
            """{"active":{"id":8,"channel_id":12,"channel_name":"ESPN","program_title":"Show","actual_start_ms":1,"scheduled_end_ms":2,"bytes_recorded":1,"status":"RECORDING"}}"""
        )
        assertFalse(noRelayStatus.active!!.supportsLiveRelay)

        assertEquals(1, status.scheduled.size)
        assertEquals(8L, status.scheduled[0].id)
        assertEquals(DvrManager.STATUS_SCHEDULED, status.scheduled[0].status)
        assertEquals("Sunday Night Game", status.scheduled[0].programTitle)
        assertEquals("", status.scheduled[0].streamUrl)

        assertEquals(1, status.recordings.size)
        assertEquals("5", status.recordings[0].fileId)
        assertEquals("Lakers at Suns", status.recordings[0].programTitle)
        assertEquals(52428800L, status.recordings[0].sizeBytes)
        assertEquals(3600L, status.recordings[0].durationSec)
        assertTrue(status.recordings[0].fileName.endsWith(".ts"))
    }
}
