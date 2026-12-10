package com.wavetv.iptv

import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.player.PlayerUiState
import com.wavetv.iptv.player.TimeshiftPolicy
import com.wavetv.iptv.player.TimeshiftSegmentMeta
import com.wavetv.iptv.player.TsPacketInspector
import com.wavetv.iptv.player.TsTimeshiftSegmenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TimeshiftBufferTest {

    @Test
    fun timeshiftPolicy_eligibilityChecksUrlsAndDisabledSetting() {
        assertTrue(TimeshiftPolicy.isTimeshiftEligibleUrl("http://stream.example.com/live/u/p/123.ts", 10))
        assertTrue(TimeshiftPolicy.isTimeshiftEligibleUrl("http://192.168.10.50:8788/api/recordings/42/live", 5))
        assertTrue(TimeshiftPolicy.isTimeshiftEligibleUrl("https://stream.example.com/live/channel1", 15))

        assertFalse("Disabled when minutes == 0", TimeshiftPolicy.isTimeshiftEligibleUrl("http://stream.example.com/live/u/p/123.ts", 0))
        assertFalse("HLS playlist already handles its own segments", TimeshiftPolicy.isTimeshiftEligibleUrl("https://example.com/live/master.m3u8?token=abc", 10))
        assertFalse("DASH manifest not TS", TimeshiftPolicy.isTimeshiftEligibleUrl("https://example.com/manifest.mpd", 10))
        assertFalse("VOD MP4 not TS", TimeshiftPolicy.isTimeshiftEligibleUrl("https://example.com/movie.mp4", 10))
        assertFalse("Non-HTTP scheme rejected", TimeshiftPolicy.isTimeshiftEligibleUrl("rtmp://example.com/live/stream", 10))
    }

    @Test
    fun timeshiftPolicy_nonTsResponseDetectsPlaylistsHtmlJsonAndValidTs() {
        val validTs = byteArrayOf(0x47, 0x40, 0x00, 0x10)
        assertFalse(TimeshiftPolicy.isNonTsResponse("video/mp2t", validTs, validTs.size))
        assertFalse(TimeshiftPolicy.isNonTsResponse("application/octet-stream", validTs, validTs.size))

        assertTrue(TimeshiftPolicy.isNonTsResponse("application/vnd.apple.mpegurl", validTs, validTs.size))
        assertTrue(TimeshiftPolicy.isNonTsResponse("text/html; charset=utf-8", ByteArray(4), 4))

        val hlsBody = "#EXTM3U\n#EXT-X-VERSION:3\n".toByteArray(Charsets.US_ASCII)
        assertTrue(TimeshiftPolicy.isNonTsResponse("application/octet-stream", hlsBody, hlsBody.size))

        val htmlBody = "  <!DOCTYPE html><html>Error</html>".toByteArray(Charsets.US_ASCII)
        assertTrue(TimeshiftPolicy.isNonTsResponse(null, htmlBody, htmlBody.size))

        val jsonBody = """{"error":"expired"}""".toByteArray(Charsets.US_ASCII)
        assertTrue(TimeshiftPolicy.isNonTsResponse(null, jsonBody, jsonBody.size))
    }

    @Test
    fun timeshiftPolicy_computeEffectiveMaxDiskBytesRespectsFreeSpaceAndCaps() {
        val gb = 1024L * 1024L * 1024L
        val mb = 1024L * 1024L

        assertEquals(350L * mb, TimeshiftPolicy.computeEffectiveMaxDiskBytes(10L * gb, 5))
        assertEquals(650L * mb, TimeshiftPolicy.computeEffectiveMaxDiskBytes(10L * gb, 10))
        assertEquals(950L * mb, TimeshiftPolicy.computeEffectiveMaxDiskBytes(10L * gb, 15))
        assertEquals(0L, TimeshiftPolicy.computeEffectiveMaxDiskBytes(10L * gb, 0))

        // 1 GB free -> 300 MB reserve leaves 700 MB -> 35% = 245 MB (< 650 MB cap)
        val tight = TimeshiftPolicy.computeEffectiveMaxDiskBytes(1000L * mb, 10)
        assertEquals(245L * mb, tight)

        // Critically low storage -> disables disk timeshift safely (0L)
        assertEquals(0L, TimeshiftPolicy.computeEffectiveMaxDiskBytes(400L * mb, 10))
        assertEquals(0L, TimeshiftPolicy.computeEffectiveMaxDiskBytes(250L * mb, 10))
    }

    @Test
    fun tsPacketInspector_parsesSyncPatPmtPtsWrapAroundAndKeyframes() {
        val pat = buildPatPacket(pmtPid = 0x1001)
        val pmtH264 = buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0101, videoStreamType = TsPacketInspector.STREAM_TYPE_H264)
        val pmtHevc = buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0202, videoStreamType = TsPacketInspector.STREAM_TYPE_H265)

        // Sync alignment skipping leading garbage
        val garbagePlusTwo = ByteArray(15 + TimeshiftPolicy.TS_PACKET_SIZE * 2)
        System.arraycopy(pat, 0, garbagePlusTwo, 15, TimeshiftPolicy.TS_PACKET_SIZE)
        System.arraycopy(pmtH264, 0, garbagePlusTwo, 15 + TimeshiftPolicy.TS_PACKET_SIZE, TimeshiftPolicy.TS_PACKET_SIZE)
        assertEquals(15, TsPacketInspector.findSyncOffset(garbagePlusTwo, 0, garbagePlusTwo.size))

        // PAT & PMT extraction
        assertEquals(0x1001, TsPacketInspector.parsePatForPmtPid(pat, 0))
        assertEquals(0x0101 to TsPacketInspector.STREAM_TYPE_H264, TsPacketInspector.parsePmtForVideoTrack(pmtH264, 0))
        assertEquals(0x0202 to TsPacketInspector.STREAM_TYPE_H265, TsPacketInspector.parsePmtForVideoTrack(pmtHevc, 0))

        // PTS encoding + 33-bit wrap-around check
        val ptsStart = (1L shl 33) - 90_000L // 1s before wrap
        val ptsEnd = 180_000L                // 2s after wrap
        val pktIdr = buildVideoPesPacket(0x0101, pusi = true, pts90k = ptsStart, annexBNalHeader = 0x65, rai = false)
        val relStart = TsPacketInspector.payloadStartOffset(pktIdr, 0)
        assertEquals(ptsStart, TsPacketInspector.parsePesPts90kHz(pktIdr, 0, relStart))
        assertEquals(3000L, TsPacketInspector.ptsDiffMs(ptsStart, ptsEnd))
        assertEquals(-1L, TsPacketInspector.ptsDiffMs(ptsEnd, ptsStart)) // Backward jump rejected

        // Keyframe detection: H.264 IDR (NAL 5), SPS (NAL 7), P-frame (NAL 1), HEVC IDR (19), RAI flag
        assertTrue(TsPacketInspector.isVideoKeyframePes(pktIdr, 0, relStart, TsPacketInspector.STREAM_TYPE_H264))
        val pktSps = buildVideoPesPacket(0x0101, pusi = true, pts90k = 90_000L, annexBNalHeader = 0x67, rai = false)
        assertTrue(TsPacketInspector.isVideoKeyframePes(pktSps, 0, TsPacketInspector.payloadStartOffset(pktSps, 0), TsPacketInspector.STREAM_TYPE_H264))
        val pktNonIdr = buildVideoPesPacket(0x0101, pusi = true, pts90k = 90_000L, annexBNalHeader = 0x41, rai = false)
        assertFalse(TsPacketInspector.isVideoKeyframePes(pktNonIdr, 0, TsPacketInspector.payloadStartOffset(pktNonIdr, 0), TsPacketInspector.STREAM_TYPE_H264))
        val pktRaiOnly = buildVideoPesPacket(0x0101, pusi = true, pts90k = 90_000L, annexBNalHeader = 0x41, rai = true)
        assertTrue(TsPacketInspector.isVideoKeyframePes(pktRaiOnly, 0, TsPacketInspector.payloadStartOffset(pktRaiOnly, 0), TsPacketInspector.STREAM_TYPE_H264))
        val pktHevcIdr = buildVideoPesPacket(0x0202, pusi = true, pts90k = 90_000L, annexBNalHeader = (19 shl 1), rai = false)
        assertTrue(TsPacketInspector.isVideoKeyframePes(pktHevcIdr, 0, TsPacketInspector.payloadStartOffset(pktHevcIdr, 0), TsPacketInspector.STREAM_TYPE_H265))
    }

    @Test
    fun tsTimeshiftSegmenter_splitsOnKeyframesPrependsPsiAndHandlesDiscontinuityAndEviction() {
        val tempDir = Files.createTempDirectory("wavetv_ts_test_").toFile()
        try {
            var fakeClockMs = 10_000L
            var readyCount = 0
            // 10s duration cap so old segments evict once > 5 segments accumulate
            val segmenter = TsTimeshiftSegmenter(
                sessionDir = tempDir,
                maxDurationMs = 8_000L,
                maxDiskBytesProvider = { 50L * 1024L * 1024L },
                clockMs = { fakeClockMs },
                minSegmentBytes = 1024L,
                onPlaybackReady = { readyCount++ }
            )

            val pat = buildPatPacket(pmtPid = 0x1001)
            val pmt = buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0101, videoStreamType = TsPacketInspector.STREAM_TYPE_H264)
            segmenter.feed(pat)
            segmenter.feed(pmt)

            fun pushGop(startPtsSec: Int, idrClockMs: Long) {
                fakeClockMs = idrClockMs
                segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = startPtsSec * 90_000L, annexBNalHeader = 0x65))
                repeat(10) { idx ->
                    fakeClockMs += 100L
                    val pts = (startPtsSec * 90_000L) + ((idx + 1) * 9_000L)
                    segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = pts, annexBNalHeader = 0x41))
                }
            }

            // GOP 0: 0s..2s, GOP 1: 2s..4s, GOP 2: 4s..6s
            pushGop(0, 10_000L)
            pushGop(2, 12_000L)
            pushGop(4, 14_000L)

            val statsAfter3Gops = segmenter.getStats()
            assertEquals(2, statsAfter3Gops.segmentCount)
            assertEquals(1, readyCount)

            val playlistBeforeDisc = segmenter.renderPlaylist()
            assertTrue(playlistBeforeDisc.contains("#EXTM3U"))
            assertTrue(playlistBeforeDisc.contains("#EXT-X-MEDIA-SEQUENCE:0"))
            assertTrue(playlistBeforeDisc.contains("seg_0.ts"))
            assertTrue(playlistBeforeDisc.contains("seg_1.ts"))
            assertFalse(playlistBeforeDisc.contains("#EXT-X-ENDLIST"))

            // Verify seg_1.ts begins with PAT (PID 0) followed by PMT (PID 0x1001)
            val seg1File = segmenter.getSegmentFile(1L)
            assertNotNull(seg1File)
            val seg1Bytes = seg1File!!.readBytes()
            assertEquals(0, TsPacketInspector.pidOf(seg1Bytes, 0))
            assertEquals(0x1001, TsPacketInspector.pidOf(seg1Bytes, TimeshiftPolicy.TS_PACKET_SIZE))

            // Trigger discontinuity (upstream reconnect), then continue pushing 4 more GOPs to trigger eviction
            fakeClockMs = 15_500L
            segmenter.markDiscontinuity()
            segmenter.feed(pat)
            segmenter.feed(pmt)
            pushGop(0, 16_000L)
            pushGop(2, 18_000L)
            pushGop(4, 20_000L)
            pushGop(6, 22_000L)
            pushGop(8, 24_000L)

            val playlistAfterDisc = segmenter.renderPlaylist()
            assertTrue("Discontinuity tag present when cut segment sits in window", playlistAfterDisc.contains("#EXT-X-DISCONTINUITY\n"))
            assertEquals("Evicted segments removed from disk", null, segmenter.getSegmentFile(0L))
            assertTrue("Evicted file unlinked", !File(tempDir, "seg_0.ts").exists())

            segmenter.closeAndDeleteAll()
            assertFalse(tempDir.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun renderHlsPlaylist_incrementsDiscontinuitySequenceCorrectly() {
        val dummyFile = File("seg_5.ts")
        val segments = listOf(
            TimeshiftSegmentMeta(sequence = 5L, file = dummyFile, durationMs = 2_000L, sizeBytes = 1000L, discontinuity = false),
            TimeshiftSegmentMeta(sequence = 6L, file = File("seg_6.ts"), durationMs = 2_500L, sizeBytes = 1000L, discontinuity = true)
        )
        val m3u8 = TimeshiftPolicy.renderHlsPlaylist(segments, discontinuitySequence = 2L)
        assertTrue(m3u8.contains("#EXT-X-INDEPENDENT-SEGMENTS\n"))
        assertTrue(m3u8.contains("#EXT-X-TARGETDURATION:3\n"))
        assertTrue(m3u8.contains("#EXT-X-MEDIA-SEQUENCE:5\n"))
        assertTrue(m3u8.contains("#EXT-X-DISCONTINUITY-SEQUENCE:2\n"))
        assertTrue(m3u8.contains("#EXTINF:2.000,\nseg_5.ts\n"))
        assertTrue(m3u8.contains("#EXT-X-DISCONTINUITY\n#EXTINF:2.500,\nseg_6.ts\n"))
    }

    @Test
    fun playerUiState_hasActiveLiveStreamRemainsTrueWhenPausedInTimeshift() {
        val ch = ChannelEntity(
            playlistId = 1L,
            channelNumber = 101,
            name = "TNT",
            tvgId = "tnt.us",
            tvgName = "TNT",
            logoUrl = "",
            groupTitle = "US Sports",
            streamUrl = "http://stream.example.com/live/u/p/2162582.ts"
        )
        val pausedLive = PlayerUiState(
            currentChannel = ch,
            isPlaying = false,
            isBuffering = false,
            isDvrPlayback = false,
            isTimeshiftActive = true,
            isPaused = true
        )
        assertTrue(pausedLive.hasActiveLiveStream)

        val stoppedLive = pausedLive.copy(isTimeshiftActive = false, isPaused = false)
        assertFalse(stoppedLive.hasActiveLiveStream)
    }

    @Test
    fun tsTimeshiftSegmenter_discardsInitialMidGopPacketsUntilFirstKeyframe() {
        val tempDir = Files.createTempDirectory("wavetv_midgop_test_").toFile()
        try {
            var fakeClockMs = 1_000L
            var readyCount = 0
            val segmenter = TsTimeshiftSegmenter(
                sessionDir = tempDir,
                maxDurationMs = 60_000L,
                maxDiskBytesProvider = { 50L * 1024L * 1024L },
                clockMs = { fakeClockMs },
                minSegmentBytes = 1024L,
                onPlaybackReady = { readyCount++ }
            )

            segmenter.feed(buildPatPacket(pmtPid = 0x1001))
            segmenter.feed(buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0101, videoStreamType = TsPacketInspector.STREAM_TYPE_H264))

            // Push 12 mid-GOP P-frames before the first keyframe arrives
            repeat(12) { idx ->
                fakeClockMs += 100L
                segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = idx * 9_000L, annexBNalHeader = 0x41))
            }
            assertEquals("seg_0 must not start before first keyframe", 0, segmenter.getStats().segmentCount)

            fun pushGopAtSec(sec: Int, clockBaseMs: Long) {
                fakeClockMs = clockBaseMs
                segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = sec * 90_000L, annexBNalHeader = 0x65))
                repeat(8) { idx ->
                    fakeClockMs += 150L
                    segmenter.feed(
                        buildVideoPesPacket(
                            0x0101,
                            pusi = true,
                            pts90k = (sec * 90_000L) + ((idx + 1) * 9_000L),
                            annexBNalHeader = 0x41
                        )
                    )
                }
            }

            pushGopAtSec(2, 2_500L)
            pushGopAtSec(4, 4_500L)
            pushGopAtSec(6, 6_500L)

            assertEquals(1, readyCount)
            assertEquals(2, segmenter.getStats().segmentCount)

            val seg0Bytes = segmenter.getSegmentFile(0L)!!.readBytes()
            val pktSize = TimeshiftPolicy.TS_PACKET_SIZE
            // Packet 0 = PAT, Packet 1 = PMT, Packet 2 = first video PES (must be IDR at pts=180_000)
            assertEquals(0, TsPacketInspector.pidOf(seg0Bytes, 0))
            assertEquals(0x1001, TsPacketInspector.pidOf(seg0Bytes, pktSize))
            assertEquals(0x0101, TsPacketInspector.pidOf(seg0Bytes, pktSize * 2))
            val relStart = TsPacketInspector.payloadStartOffset(seg0Bytes, pktSize * 2)
            assertEquals(180_000L, TsPacketInspector.parsePesPts90kHz(seg0Bytes, pktSize * 2, relStart))
            assertTrue(TsPacketInspector.isVideoKeyframePes(seg0Bytes, pktSize * 2, relStart, TsPacketInspector.STREAM_TYPE_H264))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun tsTimeshiftSegmenter_allowsSixSecondGopWithoutMidGopForceCut() {
        val tempDir = Files.createTempDirectory("wavetv_6sgop_test_").toFile()
        try {
            var fakeClockMs = 1_000L
            var readyCount = 0
            val segmenter = TsTimeshiftSegmenter(
                sessionDir = tempDir,
                maxDurationMs = 120_000L,
                maxDiskBytesProvider = { 50L * 1024L * 1024L },
                clockMs = { fakeClockMs },
                minSegmentBytes = 1024L,
                onPlaybackReady = { readyCount++ }
            )

            segmenter.feed(buildPatPacket(pmtPid = 0x1001))
            segmenter.feed(buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0101, videoStreamType = TsPacketInspector.STREAM_TYPE_H264))

            fun push6SecGop(startSec: Int) {
                fakeClockMs = 1_000L + startSec * 1_000L
                segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = startSec * 90_000L, annexBNalHeader = 0x65))
                for (step in 1..23) {
                    fakeClockMs += 250L
                    val pts = (startSec * 90_000L) + (step * 22_500L)
                    segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = pts, annexBNalHeader = 0x41))
                }
            }

            push6SecGop(0)
            push6SecGop(6)
            // After seg_0 closes at 6s (>= 3500ms MIN_READY_DURATION_MS), playback should already be ready
            assertEquals(1, readyCount)
            assertEquals("6s GOP must stay intact as 1 segment without 4s force cut", 1, segmenter.getStats().segmentCount)

            push6SecGop(12)
            assertEquals(2, segmenter.getStats().segmentCount)

            val seg1Bytes = segmenter.getSegmentFile(1L)!!.readBytes()
            val videoOffset = TimeshiftPolicy.TS_PACKET_SIZE * 2
            val relStart = TsPacketInspector.payloadStartOffset(seg1Bytes, videoOffset)
            assertTrue(TsPacketInspector.isVideoKeyframePes(seg1Bytes, videoOffset, relStart, TsPacketInspector.STREAM_TYPE_H264))
            assertEquals(6 * 90_000L, TsPacketInspector.parsePesPts90kHz(seg1Bytes, videoOffset, relStart))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun tsTimeshiftSegmenter_multiPacketSeiAndCrossPacketAnnexBLookaheadAlignsCleanly() {
        val tempDir = Files.createTempDirectory("wavetv_lookahead_test_").toFile()
        try {
            var fakeClockMs = 1_000L
            val segmenter = TsTimeshiftSegmenter(
                sessionDir = tempDir,
                maxDurationMs = 60_000L,
                maxDiskBytesProvider = { 50L * 1024L * 1024L },
                clockMs = { fakeClockMs },
                minSegmentBytes = 1024L
            )

            segmenter.feed(buildPatPacket(pmtPid = 0x1001))
            segmenter.feed(buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0101, videoStreamType = TsPacketInspector.STREAM_TYPE_H264))

            // Initial P-frame that must be discarded
            segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = 45_000L, annexBNalHeader = 0x41))

            // Build Packet 1: video PUSI with CEA-608 SEI NAL (0x06) + trailing [0x00, 0x00] of split IDR start code!
            val seiPayload = ByteArray(184) { 0x11 }
            // PES header
            seiPayload[0] = 0x00; seiPayload[1] = 0x00; seiPayload[2] = 0x01; seiPayload[3] = 0xE0.toByte()
            seiPayload[4] = 0x00; seiPayload[5] = 0x00; seiPayload[6] = 0x80.toByte(); seiPayload[7] = 0x80.toByte(); seiPayload[8] = 0x05
            val keyPts = 180_000L
            seiPayload[9] = (0x21 or (((keyPts ushr 29) and 0x0EL).toInt())).toByte()
            seiPayload[10] = ((keyPts ushr 22) and 0xFFL).toByte()
            seiPayload[11] = (0x01 or (((keyPts ushr 14) and 0xFEL).toInt())).toByte()
            seiPayload[12] = ((keyPts ushr 7) and 0xFFL).toByte()
            seiPayload[13] = (0x01 or (((keyPts shl 1) and 0xFEL).toInt())).toByte()
            // SEI NAL: 00 00 01 06 ...
            seiPayload[14] = 0x00; seiPayload[15] = 0x00; seiPayload[16] = 0x01; seiPayload[17] = 0x06
            // Trailing 2 bytes of split Annex-B start code at end of Packet 1: [0x00, 0x00]
            seiPayload[182] = 0x00; seiPayload[183] = 0x00
            val seiPacket1 = buildTsPacket(pid = 0x0101, pusi = true, rai = false, payload = seiPayload)

            // Interleaved audio packet between video Packet 1 and continuation Packet 2
            val audioPacket = buildTsPacket(pid = 0x0102, pusi = true, rai = false, payload = ByteArray(184) { 0xAA.toByte() })

            // Packet 2: continuation (!pusi) starting with [0x01, 0x65] completing the cross-packet Annex-B IDR!
            val contPayload = ByteArray(184) { 0x22 }
            contPayload[0] = 0x01; contPayload[1] = 0x65
            val idrContPacket2 = buildTsPacket(pid = 0x0101, pusi = false, rai = false, payload = contPayload)

            fakeClockMs = 2_000L
            segmenter.feed(seiPacket1)
            segmenter.feed(audioPacket)
            segmenter.feed(idrContPacket2)
            repeat(8) { idx ->
                fakeClockMs += 200L
                segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = keyPts + ((idx + 1) * 18_000L), annexBNalHeader = 0x41))
            }

            // Cut with a second keyframe at +2s
            fakeClockMs = 4_200L
            segmenter.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = keyPts + 180_000L, annexBNalHeader = 0x65))

            assertEquals(1, segmenter.getStats().segmentCount)
            val seg0 = segmenter.getSegmentFile(0L)!!.readBytes()
            val pktSize = TimeshiftPolicy.TS_PACKET_SIZE
            // seg_0 layout: [0]=PAT, [1]=PMT, [2]=seiPacket1 (PUSI + keyPts), [3]=audioPacket, [4]=idrContPacket2
            assertEquals(0, TsPacketInspector.pidOf(seg0, 0))
            assertEquals(0x1001, TsPacketInspector.pidOf(seg0, pktSize))
            assertEquals(0x0101, TsPacketInspector.pidOf(seg0, pktSize * 2))
            assertTrue(TsPacketInspector.isPayloadUnitStart(seg0, pktSize * 2))
            assertEquals(keyPts, TsPacketInspector.parsePesPts90kHz(seg0, pktSize * 2, TsPacketInspector.payloadStartOffset(seg0, pktSize * 2)))
            assertEquals(0x0102, TsPacketInspector.pidOf(seg0, pktSize * 3))
            assertEquals(0x0101, TsPacketInspector.pidOf(seg0, pktSize * 4))
            assertFalse(TsPacketInspector.isPayloadUnitStart(seg0, pktSize * 4))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun tsTimeshiftSegmenter_signalsUnsupportedStreamWithoutVideoPidOrKeyframes() {
        // Case A: Audio-only / missing supported video PID across >128KB
        val tempDirA = Files.createTempDirectory("wavetv_unsup_a_").toFile()
        try {
            var reasonA: String? = null
            val segA = TsTimeshiftSegmenter(
                sessionDir = tempDirA,
                maxDurationMs = 60_000L,
                maxDiskBytesProvider = { 50L * 1024L * 1024L },
                onUnsupportedStream = { reasonA = it }
            )
            segA.feed(buildPatPacket(pmtPid = 0x1001))
            val audioPkt = buildTsPacket(pid = 0x0102, pusi = true, payload = ByteArray(184))
            repeat(720) { segA.feed(audioPkt) } // ~135KB > 128KB MAX_PRE_PSI_BYTES
            assertNotNull("Expected unsupported callback when no video PID present", reasonA)
        } finally {
            tempDirA.deleteRecursively()
        }

        // Case B: Valid H.264 PMT, but only non-keyframe P-frames past MAX_INITIAL_KEYFRAME_WAIT_MS
        val tempDirB = Files.createTempDirectory("wavetv_unsup_b_").toFile()
        try {
            var fakeClockMs = 1_000L
            var reasonB: String? = null
            var readyCountB = 0
            val segB = TsTimeshiftSegmenter(
                sessionDir = tempDirB,
                maxDurationMs = 60_000L,
                maxDiskBytesProvider = { 50L * 1024L * 1024L },
                clockMs = { fakeClockMs },
                onPlaybackReady = { readyCountB++ },
                onUnsupportedStream = { reasonB = it }
            )
            segB.feed(buildPatPacket(pmtPid = 0x1001))
            segB.feed(buildPmtPacket(pmtPid = 0x1001, videoPid = 0x0101, videoStreamType = TsPacketInspector.STREAM_TYPE_H264))
            segB.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = 9_000L, annexBNalHeader = 0x41))

            fakeClockMs += TimeshiftPolicy.MAX_INITIAL_KEYFRAME_WAIT_MS + 500L
            segB.feed(buildVideoPesPacket(0x0101, pusi = true, pts90k = 90_000L, annexBNalHeader = 0x41))

            assertNotNull("Expected unsupported callback when no initial keyframe arrives in time", reasonB)
            assertEquals(0, readyCountB)
            assertEquals(0, segB.getStats().segmentCount)
        } finally {
            tempDirB.deleteRecursively()
        }
    }

    private fun buildPatPacket(pmtPid: Int): ByteArray {
        val payload = ByteArray(16)
        payload[0] = 0x00 // pointer_field
        payload[1] = 0x00 // table_id = PAT
        val sectionLen = 13 // 5 header + 4 program + 4 CRC
        payload[2] = (0xB0 or (sectionLen ushr 8)).toByte()
        payload[3] = (sectionLen and 0xFF).toByte()
        payload[4] = 0x00
        payload[5] = 0x01 // transport_stream_id
        payload[6] = 0xC1.toByte()
        payload[7] = 0x00
        payload[8] = 0x00
        // Program 1 -> pmtPid
        payload[9] = 0x00
        payload[10] = 0x01
        payload[11] = (0xE0 or ((pmtPid ushr 8) and 0x1F)).toByte()
        payload[12] = (pmtPid and 0xFF).toByte()
        return buildTsPacket(pid = 0, pusi = true, payload = payload)
    }

    private fun buildPmtPacket(pmtPid: Int, videoPid: Int, videoStreamType: Int): ByteArray {
        val payload = ByteArray(22)
        payload[0] = 0x00 // pointer_field
        payload[1] = 0x02 // table_id = PMT
        val sectionLen = 18 // 9 header + 5 ES + 4 CRC
        payload[2] = (0xB0 or (sectionLen ushr 8)).toByte()
        payload[3] = (sectionLen and 0xFF).toByte()
        payload[4] = 0x00
        payload[5] = 0x01 // program_number
        payload[6] = 0xC1.toByte()
        payload[7] = 0x00
        payload[8] = 0x00
        payload[9] = (0xE0 or ((videoPid ushr 8) and 0x1F)).toByte()
        payload[10] = (videoPid and 0xFF).toByte() // PCR_PID
        payload[11] = 0xF0.toByte()
        payload[12] = 0x00 // program_info_length = 0
        // Elementary stream: video
        payload[13] = videoStreamType.toByte()
        payload[14] = (0xE0 or ((videoPid ushr 8) and 0x1F)).toByte()
        payload[15] = (videoPid and 0xFF).toByte()
        payload[16] = 0xF0.toByte()
        payload[17] = 0x00 // ES_info_length = 0
        return buildTsPacket(pid = pmtPid, pusi = true, payload = payload)
    }

    private fun buildVideoPesPacket(
        videoPid: Int,
        pusi: Boolean,
        pts90k: Long,
        annexBNalHeader: Int,
        rai: Boolean = false
    ): ByteArray {
        val pes = ByteArray(24)
        // PES start code 00 00 01 E0
        pes[0] = 0x00
        pes[1] = 0x00
        pes[2] = 0x01
        pes[3] = 0xE0.toByte()
        pes[4] = 0x00
        pes[5] = 0x00
        pes[6] = 0x80.toByte()
        pes[7] = 0x80.toByte() // PTS present
        pes[8] = 0x05          // PES_header_data_length
        // Encode 33-bit PTS
        pes[9] = (0x21 or (((pts90k ushr 29) and 0x0EL).toInt())).toByte()
        pes[10] = ((pts90k ushr 22) and 0xFFL).toByte()
        pes[11] = (0x01 or (((pts90k ushr 14) and 0xFEL).toInt())).toByte()
        pes[12] = ((pts90k ushr 7) and 0xFFL).toByte()
        pes[13] = (0x01 or (((pts90k shl 1) and 0xFEL).toInt())).toByte()
        // Annex B NAL start code 00 00 01 <nalHeader>
        pes[14] = 0x00
        pes[15] = 0x00
        pes[16] = 0x01
        pes[17] = (annexBNalHeader and 0xFF).toByte()
        return buildTsPacket(pid = videoPid, pusi = pusi, rai = rai, payload = pes)
    }

    private fun buildTsPacket(
        pid: Int,
        pusi: Boolean,
        rai: Boolean = false,
        payload: ByteArray
    ): ByteArray {
        val pkt = ByteArray(TimeshiftPolicy.TS_PACKET_SIZE) { 0xFF.toByte() }
        pkt[0] = TimeshiftPolicy.TS_SYNC_BYTE
        pkt[1] = ((if (pusi) 0x40 else 0x00) or ((pid ushr 8) and 0x1F)).toByte()
        pkt[2] = (pid and 0xFF).toByte()
        val payloadOffset: Int
        if (rai) {
            pkt[3] = 0x30 // adaptation + payload
            pkt[4] = 0x01 // af_length = 1
            pkt[5] = 0x40 // random_access_indicator
            payloadOffset = 6
        } else {
            pkt[3] = 0x10 // payload only
            payloadOffset = 4
        }
        val copyLen = minOf(payload.size, TimeshiftPolicy.TS_PACKET_SIZE - payloadOffset)
        System.arraycopy(payload, 0, pkt, payloadOffset, copyLen)
        return pkt
    }
}
