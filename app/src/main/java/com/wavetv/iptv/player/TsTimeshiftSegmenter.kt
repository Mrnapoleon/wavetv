package com.wavetv.iptv.player

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.Locale
import kotlin.math.ceil

data class TimeshiftSegmentMeta(
    val sequence: Long,
    val file: File,
    val durationMs: Long,
    val sizeBytes: Long,
    val discontinuity: Boolean
)

data class TimeshiftStats(
    val bufferedDurationMs: Long,
    val segmentCount: Int,
    val totalBytes: Long
)

object TimeshiftPolicy {
    const val TS_PACKET_SIZE = 188
    const val TS_SYNC_BYTE: Byte = 0x47
    const val FIRST_SEGMENT_MIN_MS = 1_000L
    const val MIN_SEGMENT_DURATION_MS = 1_500L
    const val TARGET_SEGMENT_DURATION_MS = 2_000L
    const val FORCE_CUT_DURATION_MS = 10_000L
    const val HARD_CUT_DURATION_MS = 12_000L
    const val HARD_MAX_SEGMENT_BYTES = 12L * 1024L * 1024L
    const val DEFAULT_MIN_SEGMENT_BYTES = 16_384L
    const val RESERVE_FREE_DISK_BYTES = 300L * 1024L * 1024L
    const val MIN_USABLE_DISK_BYTES = 64L * 1024L * 1024L
    const val MIN_READY_DURATION_MS = 3_500L
    const val MAX_INITIAL_KEYFRAME_WAIT_MS = 7_500L
    const val MAX_INITIAL_KEYFRAME_WAIT_BYTES = 8L * 1024L * 1024L
    const val LIVE_EDGE_THRESHOLD_MS = 8_000L

    private val NON_TS_PATH_EXTENSIONS = setOf(
        ".m3u8",
        ".mpd",
        ".mp4",
        ".mkv",
        ".avi",
        ".webm",
        ".mov",
        ".mp3",
        ".aac"
    )

    fun isTimeshiftEligibleUrl(url: String, timeshiftMinutes: Int): Boolean {
        if (timeshiftMinutes <= 0) return false
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val path = runCatching { URI(trimmed).path.orEmpty().lowercase(Locale.US) }
            .getOrElse { lower.substringBefore('?').substringBefore('#') }
        if (NON_TS_PATH_EXTENSIONS.any { ext -> path.endsWith(ext) }) return false
        return true
    }

    fun isNonTsResponse(contentType: String?, firstBytes: ByteArray, length: Int): Boolean {
        val ct = contentType?.lowercase(Locale.US).orEmpty()
        if (ct.contains("mpegurl") ||
            ct.contains("dash+xml") ||
            ct.contains("text/html") ||
            ct.contains("application/json") ||
            ct.contains("video/mp4") ||
            ct.contains("matroska")
        ) {
            return true
        }
        val safeLen = length.coerceIn(0, firstBytes.size)
        if (safeLen == 0) return false
        var idx = 0
        while (idx < safeLen && firstBytes[idx].toInt().toChar().isWhitespace()) {
            idx++
        }
        if (idx >= safeLen) return false
        val head = String(firstBytes, idx, minOf(32, safeLen - idx), Charsets.US_ASCII)
        return head.startsWith("#EXTM3U", ignoreCase = true) ||
            head.startsWith("<?xml", ignoreCase = true) ||
            head.startsWith("<MPD", ignoreCase = true) ||
            head.startsWith("<!DOCTYPE", ignoreCase = true) ||
            head.startsWith("<html", ignoreCase = true) ||
            head.startsWith("{")
    }

    fun computeEffectiveMaxDiskBytes(availableBytes: Long, timeshiftMinutes: Int): Long {
        if (timeshiftMinutes <= 0 || availableBytes <= RESERVE_FREE_DISK_BYTES) return 0L
        val remaining = availableBytes - RESERVE_FREE_DISK_BYTES
        val lowStorageBudget = (remaining * 35L) / 100L
        if (lowStorageBudget < MIN_USABLE_DISK_BYTES) return 0L
        val configuredCapMb = when {
            timeshiftMinutes <= 5 -> 350L
            timeshiftMinutes <= 10 -> 650L
            else -> 950L
        }
        val configuredCapBytes = configuredCapMb * 1024L * 1024L
        val effective = minOf(configuredCapBytes, lowStorageBudget)
        return if (effective < MIN_USABLE_DISK_BYTES) 0L else effective
    }

    fun renderHlsPlaylist(segments: List<TimeshiftSegmentMeta>, discontinuitySequence: Long = 0L): String {
        val maxSec = if (segments.isEmpty()) {
            2
        } else {
            val maxDurMs = segments.maxOf { it.durationMs }.coerceAtLeast(2_000L)
            ceil(maxDurMs / 1000.0).toInt().coerceAtLeast(2)
        }
        val mediaSeq = segments.firstOrNull()?.sequence ?: 0L
        val sb = StringBuilder(64 + segments.size * 48)
        sb.append("#EXTM3U\n")
        sb.append("#EXT-X-VERSION:3\n")
        sb.append("#EXT-X-TARGETDURATION:").append(maxSec).append('\n')
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(mediaSeq).append('\n')
        sb.append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(discontinuitySequence.coerceAtLeast(0L)).append('\n')
        sb.append("#EXT-X-INDEPENDENT-SEGMENTS\n")
        for (seg in segments) {
            if (seg.discontinuity) {
                sb.append("#EXT-X-DISCONTINUITY\n")
            }
            val durSec = (seg.durationMs.coerceAtLeast(100L)) / 1000.0
            sb.append("#EXTINF:").append(String.format(Locale.US, "%.3f", durSec)).append(",\n")
            sb.append("seg_").append(seg.sequence).append(".ts\n")
        }
        return sb.toString()
    }
}

object TsPacketInspector {
    const val STREAM_TYPE_MPEG1_VIDEO = 0x01
    const val STREAM_TYPE_MPEG2_VIDEO = 0x02
    const val STREAM_TYPE_H264 = 0x1B
    const val STREAM_TYPE_H265 = 0x24
    const val STREAM_TYPE_DIGICIPHER_MPEG2 = 0x80
    private const val PTS_MASK_33 = (1L shl 33) - 1L
    private const val PTS_HALF_RANGE = 1L shl 32

    fun findSyncOffset(buf: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length <= 0 || offset + length > buf.size) return -1
        val end = offset + length
        for (i in offset until end) {
            if (buf[i] != TimeshiftPolicy.TS_SYNC_BYTE) continue
            val p1 = i + TimeshiftPolicy.TS_PACKET_SIZE
            val p2 = i + TimeshiftPolicy.TS_PACKET_SIZE * 2
            val ok1 = p1 >= end || buf[p1] == TimeshiftPolicy.TS_SYNC_BYTE
            val ok2 = p2 >= end || buf[p2] == TimeshiftPolicy.TS_SYNC_BYTE
            if (ok1 && ok2) {
                return i
            }
        }
        return -1
    }

    fun pidOf(packet: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 3 > packet.size) return -1
        return ((packet[offset + 1].toInt() and 0x1F) shl 8) or (packet[offset + 2].toInt() and 0xFF)
    }

    fun isPayloadUnitStart(packet: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + 2 > packet.size) return false
        return (packet[offset + 1].toInt() and 0x40) != 0
    }

    fun payloadStartOffset(packet: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + TimeshiftPolicy.TS_PACKET_SIZE > packet.size) return -1
        val afc = (packet[offset + 3].toInt() ushr 4) and 0x03
        return when (afc) {
            1 -> 4
            3 -> {
                val afLen = packet[offset + 4].toInt() and 0xFF
                val start = 5 + afLen
                if (start in 5 until TimeshiftPolicy.TS_PACKET_SIZE) start else -1
            }
            else -> -1
        }
    }

    fun hasRandomAccessIndicator(packet: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + TimeshiftPolicy.TS_PACKET_SIZE > packet.size) return false
        val afc = (packet[offset + 3].toInt() ushr 4) and 0x03
        if ((afc and 0x02) == 0) return false
        val afLen = packet[offset + 4].toInt() and 0xFF
        if (afLen < 1) return false
        return (packet[offset + 5].toInt() and 0x40) != 0
    }

    fun parsePatForPmtPid(packet: ByteArray, offset: Int): Int {
        if (pidOf(packet, offset) != 0 || !isPayloadUnitStart(packet, offset)) return -1
        val relStart = payloadStartOffset(packet, offset)
        if (relStart < 0) return -1
        val payloadPos = offset + relStart
        val packetEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
        if (payloadPos >= packetEnd) return -1
        val pointerField = packet[payloadPos].toInt() and 0xFF
        val tableStart = payloadPos + 1 + pointerField
        if (tableStart + 8 > packetEnd) return -1
        val tableId = packet[tableStart].toInt() and 0xFF
        if (tableId != 0x00) return -1
        val sectionLen = ((packet[tableStart + 1].toInt() and 0x0F) shl 8) or
            (packet[tableStart + 2].toInt() and 0xFF)
        if (sectionLen < 9) return -1
        val sectionEnd = minOf(packetEnd, tableStart + 3 + sectionLen - 4)
        var pos = tableStart + 8
        while (pos + 4 <= sectionEnd) {
            val programNum = ((packet[pos].toInt() and 0xFF) shl 8) or (packet[pos + 1].toInt() and 0xFF)
            val pid = ((packet[pos + 2].toInt() and 0x1F) shl 8) or (packet[pos + 3].toInt() and 0xFF)
            if (programNum != 0) {
                return pid
            }
            pos += 4
        }
        return -1
    }

    fun parsePmtForVideoTrack(packet: ByteArray, offset: Int): Pair<Int, Int>? {
        if (!isPayloadUnitStart(packet, offset)) return null
        val relStart = payloadStartOffset(packet, offset)
        if (relStart < 0) return null
        val payloadPos = offset + relStart
        val packetEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
        if (payloadPos >= packetEnd) return null
        val pointerField = packet[payloadPos].toInt() and 0xFF
        val tableStart = payloadPos + 1 + pointerField
        if (tableStart >= packetEnd) return null
        return parsePmtSectionForVideoTrack(packet, tableStart, packetEnd - tableStart)
    }

    internal fun parsePmtSectionForVideoTrack(
        buf: ByteArray,
        tableStart: Int,
        availableLength: Int
    ): Pair<Int, Int>? {
        if (tableStart < 0 || availableLength < 12 || tableStart + availableLength > buf.size) return null
        val tableId = buf[tableStart].toInt() and 0xFF
        if (tableId != 0x02) return null
        val sectionLen = ((buf[tableStart + 1].toInt() and 0x0F) shl 8) or
            (buf[tableStart + 2].toInt() and 0xFF)
        if (sectionLen < 13) return null
        val maxEnd = tableStart + availableLength
        val sectionEnd = minOf(maxEnd, tableStart + 3 + sectionLen - 4)
        if (tableStart + 12 > sectionEnd) return null
        val progInfoLen = ((buf[tableStart + 10].toInt() and 0x0F) shl 8) or
            (buf[tableStart + 11].toInt() and 0xFF)
        var pos = tableStart + 12 + progInfoLen
        if (pos < tableStart + 12) return null
        while (pos + 5 <= sectionEnd) {
            val streamType = buf[pos].toInt() and 0xFF
            val elemPid = ((buf[pos + 1].toInt() and 0x1F) shl 8) or (buf[pos + 2].toInt() and 0xFF)
            val esInfoLen = ((buf[pos + 3].toInt() and 0x0F) shl 8) or (buf[pos + 4].toInt() and 0xFF)
            if (isVideoStreamType(streamType)) {
                return elemPid to streamType
            }
            pos += 5 + esInfoLen
        }
        return null
    }

    fun isVideoStreamType(streamType: Int): Boolean {
        return streamType == STREAM_TYPE_H264 ||
            streamType == STREAM_TYPE_H265 ||
            streamType == STREAM_TYPE_MPEG2_VIDEO ||
            streamType == STREAM_TYPE_MPEG1_VIDEO ||
            streamType == STREAM_TYPE_DIGICIPHER_MPEG2
    }

    fun parsePesPts90kHz(packet: ByteArray, offset: Int, payloadRelStart: Int): Long {
        if (payloadRelStart < 4 || offset < 0) return -1L
        val packetEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
        if (packetEnd > packet.size) return -1L
        val p = offset + payloadRelStart
        if (p + 14 > packetEnd) return -1L
        if (packet[p] != 0.toByte() || packet[p + 1] != 0.toByte() || packet[p + 2] != 1.toByte()) {
            return -1L
        }
        val streamId = packet[p + 3].toInt() and 0xFF
        if (streamId < 0xBD || streamId == 0xBE || streamId == 0xBF ||
            streamId == 0xF0 || streamId == 0xF1 || streamId == 0xF2 || streamId == 0xF8
        ) {
            return -1L
        }
        val pesHeaderFlags1 = packet[p + 6].toInt() and 0xC0
        if (pesHeaderFlags1 != 0x80) return -1L
        val ptsDtsFlags = packet[p + 7].toInt() and 0xC0
        if ((ptsDtsFlags and 0x80) == 0) return -1L
        val headerDataLen = packet[p + 8].toInt() and 0xFF
        if (headerDataLen < 5 || p + 9 + 5 > packetEnd) return -1L

        val b9 = packet[p + 9].toLong() and 0xFFL
        val b10 = packet[p + 10].toLong() and 0xFFL
        val b11 = packet[p + 11].toLong() and 0xFFL
        val b12 = packet[p + 12].toLong() and 0xFFL
        val b13 = packet[p + 13].toLong() and 0xFFL

        return ((b9 and 0x0EL) shl 29) or
            ((b10 and 0xFFL) shl 22) or
            ((b11 and 0xFEL) shl 14) or
            ((b12 and 0xFFL) shl 7) or
            ((b13 and 0xFEL) ushr 1)
    }

    fun isVideoKeyframePes(
        packet: ByteArray,
        offset: Int,
        payloadRelStart: Int,
        videoStreamType: Int
    ): Boolean {
        if (hasRandomAccessIndicator(packet, offset)) return true
        if (payloadRelStart < 4 || offset < 0) return false
        val packetEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
        if (packetEnd > packet.size) return false
        val p = offset + payloadRelStart
        if (p + 9 > packetEnd) return false
        if (packet[p] != 0.toByte() || packet[p + 1] != 0.toByte() || packet[p + 2] != 1.toByte()) {
            return false
        }
        val headerDataLen = packet[p + 8].toInt() and 0xFF
        val esStart = p + 9 + headerDataLen
        if (esStart + 4 > packetEnd) return false

        val carry = ByteArray(3)
        val carryLen = IntArray(1)
        return scanEsBytesForKeyframe(
            data = packet,
            offset = esStart,
            length = packetEnd - esStart,
            videoStreamType = videoStreamType,
            carry = carry,
            carryLen = carryLen
        )
    }

    /** Returns true if [headerByte] immediately following a 0x000001 start code is an IDR/SPS/Sequence header. */
    fun isKeyframeStartCodeHeader(headerByte: Int, videoStreamType: Int): Boolean {
        return when (videoStreamType) {
            STREAM_TYPE_H264 -> {
                val nalType = headerByte and 0x1F
                nalType == 5 || nalType == 7
            }
            STREAM_TYPE_H265 -> {
                val nalType = (headerByte ushr 1) and 0x3F
                nalType == 19 || nalType == 20 || nalType == 21 || nalType == 32 || nalType == 33
            }
            STREAM_TYPE_MPEG2_VIDEO, STREAM_TYPE_MPEG1_VIDEO, STREAM_TYPE_DIGICIPHER_MPEG2 -> {
                headerByte == 0xB3
            }
            else -> false
        }
    }

    /**
     * Scans Elementary Stream bytes `[offset, offset + length)` together with up to 3 trailing bytes
     * saved in [carry] / [carryLen] from previous packets of the same PES for a keyframe start code.
     * Always updates [carry] and [carryLen] with the trailing bytes of this chunk.
     */
    fun scanEsBytesForKeyframe(
        data: ByteArray,
        offset: Int,
        length: Int,
        videoStreamType: Int,
        carry: ByteArray = ByteArray(3),
        carryLen: IntArray = IntArray(1)
    ): Boolean {
        if (length <= 0) return false
        val cLen = carryLen[0].coerceIn(0, 3)
        val totalLen = cLen + length
        var found = false

        // 1) Check start codes straddling the boundary between previous carry bytes and data.
        var k = 0
        while (k < cLen && k + 3 < totalLen) {
            val b0 = carry[k]
            val b1 = if (k + 1 < cLen) carry[k + 1] else data[offset + k + 1 - cLen]
            val b2 = if (k + 2 < cLen) carry[k + 2] else data[offset + k + 2 - cLen]
            val b3 = data[offset + k + 3 - cLen]
            if (b0 == 0.toByte() && b1 == 0.toByte() && b2 == 1.toByte()) {
                if (isKeyframeStartCodeHeader(b3.toInt() and 0xFF, videoStreamType)) {
                    found = true
                    break
                }
            }
            k++
        }

        // 2) Scan strictly within data[offset ..< offset + length].
        if (!found) {
            var i = offset
            val scanLimit = offset + length - 4
            while (i <= scanLimit) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 1.toByte()) {
                    val headerByte = data[i + 3].toInt() and 0xFF
                    if (isKeyframeStartCodeHeader(headerByte, videoStreamType)) {
                        found = true
                        break
                    }
                    i += 3
                } else {
                    i++
                }
            }
        }

        // 3) Save the trailing min(3, totalLen) bytes into carry in-place (srcIdx >= j always holds).
        val newLen = minOf(3, totalLen)
        val base = totalLen - newLen
        for (j in 0 until newLen) {
            val srcIdx = base + j
            carry[j] = if (srcIdx < cLen) carry[srcIdx] else data[offset + srcIdx - cLen]
        }
        carryLen[0] = newLen
        return found
    }

    fun ptsDiffMs(startPts90k: Long, endPts90k: Long): Long {
        if (startPts90k < 0L || endPts90k < 0L) return -1L
        val diff = (endPts90k - startPts90k) and PTS_MASK_33
        if (diff >= PTS_HALF_RANGE) return -1L
        return (diff * 1000L) / 90_000L
    }
}

class TsTimeshiftSegmenter(
    private val sessionDir: File,
    private val maxDurationMs: Long,
    private val maxDiskBytesProvider: () -> Long,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val minSegmentBytes: Long = TimeshiftPolicy.DEFAULT_MIN_SEGMENT_BYTES,
    private val onPlaybackReady: () -> Unit = {},
    private val onUnsupportedStream: (String) -> Unit = {}
) {
    private val ringLock = Any()
    private val ring = ArrayDeque<TimeshiftSegmentMeta>()
    private val segmentFilesBySeq = HashMap<Long, File>()
    private var totalRingBytes: Long = 0L
    private var totalRingDurationMs: Long = 0L
    private var evictedDiscontinuities: Long = 0L

    @Volatile private var closed = false
    @Volatile private var readyFired = false
    @Volatile private var unsupportedSignaled = false

    private val carryBuf = ByteArray(CARRY_BUFFER_CAPACITY)
    private var carryLen = 0

    private var nextSequence = 0L
    private var pmtPid = -1
    private var videoPid = -1
    private var videoStreamType = -1

    private var cachedPatPacket: ByteArray? = null
    private val cachedPmtPackets = ArrayList<ByteArray>(4)
    private val collectingPmtBuffer = ByteArray(1024)
    private var collectingPmtLen = 0
    private var isCollectingPmt = false

    private var waitingForInitialPsi = true
    private val prePsiBuffer = ArrayList<ByteArray>(512)
    private var prePsiBytes = 0

    // Phase 1: after PAT+PMT+videoPid, discard mid-GOP packets until the first real video keyframe PES
    private var waitingForFirstKeyframe = true
    private var keyframeWaitStartedAtMs = 0L
    private var keyframeWaitBytes = 0L

    // Phase 1 & 2 lookahead: hold up to 4 video packets (32 total mux packets) starting at a video PUSI
    // so multi-packet PES headers (e.g., long CEA-608 SEI before SPS/IDR) still start cleanly on packet #1
    private var lookaheadActive = false
    private val lookaheadPackets = ArrayList<ByteArray>(MAX_LOOKAHEAD_TOTAL_PACKETS)
    private var lookaheadVideoPackets = 0
    private var lookaheadFirstPts90k = -1L
    private var lookaheadIsKeyframe = false
    private val lookaheadEsCarry = ByteArray(3)
    private val lookaheadEsCarryLen = IntArray(1)

    private var activeTempFile: File? = null
    private var activeOutput: BufferedOutputStream? = null
    private var activeSeq = -1L
    private var activeSegBytes = 0L
    private var activeSegStartClockMs = 0L
    private var activeFirstPts90k = -1L
    private var activeLastPts90k = -1L
    private var activePtsInitializedFromVideo = false
    private var pendingDiscontinuity = false

    init {
        sessionDir.mkdirs()
    }

    @Synchronized
    fun feed(bytes: ByteArray, length: Int = bytes.size) {
        if (closed || unsupportedSignaled || length <= 0) return
        val safeLen = minOf(length, bytes.size)
        var srcOffset = 0

        while (srcOffset < safeLen && !closed && !unsupportedSignaled) {
            val copyLen = minOf(safeLen - srcOffset, carryBuf.size - carryLen)
            System.arraycopy(bytes, srcOffset, carryBuf, carryLen, copyLen)
            carryLen += copyLen
            srcOffset += copyLen
            processCarryBuffer()
        }
    }

    private fun processCarryBuffer() {
        var pos = 0
        while (pos + TimeshiftPolicy.TS_PACKET_SIZE <= carryLen && !closed && !unsupportedSignaled) {
            if (carryBuf[pos] != TimeshiftPolicy.TS_SYNC_BYTE) {
                val synced = TsPacketInspector.findSyncOffset(carryBuf, pos, carryLen - pos)
                if (synced < 0) {
                    carryLen = 0
                    return
                }
                pos = synced
                if (pos + TimeshiftPolicy.TS_PACKET_SIZE > carryLen) break
            }
            processTsPacket(carryBuf, pos)
            pos += TimeshiftPolicy.TS_PACKET_SIZE
        }
        val remaining = carryLen - pos
        if (remaining > 0 && pos > 0) {
            System.arraycopy(carryBuf, pos, carryBuf, 0, remaining)
        }
        carryLen = remaining
    }

    private fun processTsPacket(buf: ByteArray, offset: Int) {
        val pid = TsPacketInspector.pidOf(buf, offset)
        val pusi = TsPacketInspector.isPayloadUnitStart(buf, offset)
        val payloadRel = TsPacketInspector.payloadStartOffset(buf, offset)

        if (isCollectingPmt && pid != pmtPid) {
            finishCollectedPmt()
        }

        // PSI tracking: PAT + PMT
        if (pid == 0 && pusi) {
            val foundPmt = TsPacketInspector.parsePatForPmtPid(buf, offset)
            if (foundPmt > 0) {
                pmtPid = foundPmt
                cachedPatPacket = buf.copyOfRange(offset, offset + TimeshiftPolicy.TS_PACKET_SIZE)
            }
        } else if (pmtPid > 0 && pid == pmtPid && payloadRel > 0) {
            handlePmtPacket(buf, offset, pusi, payloadRel)
        }

        if (waitingForInitialPsi) {
            if (cachedPatPacket != null && cachedPmtPackets.isNotEmpty() && !isCollectingPmt && videoPid > 0) {
                waitingForInitialPsi = false
                enterKeyframeWait(clockMs())
                flushPrePsiBuffer()
                if (unsupportedSignaled) return
            } else {
                if (pid != NULL_PID) {
                    val pktCopy = buf.copyOfRange(offset, offset + TimeshiftPolicy.TS_PACKET_SIZE)
                    prePsiBuffer.add(pktCopy)
                }
                prePsiBytes += TimeshiftPolicy.TS_PACKET_SIZE
                if (prePsiBytes >= MAX_PRE_PSI_BYTES) {
                    if (videoPid <= 0) {
                        triggerUnsupportedStream("No supported video PID after $prePsiBytes bytes")
                        return
                    }
                    waitingForInitialPsi = false
                    enterKeyframeWait(clockMs())
                    flushPrePsiBuffer()
                    if (unsupportedSignaled) return
                } else {
                    return
                }
            }
        }

        if (pid == NULL_PID) return
        processPostPsiPacket(buf, offset, pid, pusi, payloadRel, clockMs())
    }

    private fun processPostPsiPacket(
        buf: ByteArray,
        offset: Int,
        pid: Int,
        pusi: Boolean,
        payloadRel: Int,
        now: Long
    ) {
        if (unsupportedSignaled || closed) return
        val isVideo = videoPid > 0 && pid == videoPid

        if (isVideo && pusi && payloadRel > 0) {
            // New video PES starts: flush any prior unresolved lookahead as non-keyframe first
            if (lookaheadActive) {
                commitLookahead(isKeyframe = false, nowMs = now)
                if (unsupportedSignaled) return
            }

            val packetPts = TsPacketInspector.parsePesPts90kHz(buf, offset, payloadRel)
            val rai = TsPacketInspector.hasRandomAccessIndicator(buf, offset)
            val pktEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
            val esStart = esPayloadStart(buf, offset, payloadRel)
            lookaheadEsCarryLen[0] = 0
            val immediateEsKf = if (esStart in (offset + 1)..<pktEnd) {
                TsPacketInspector.scanEsBytesForKeyframe(
                    data = buf,
                    offset = esStart,
                    length = pktEnd - esStart,
                    videoStreamType = videoStreamType,
                    carry = lookaheadEsCarry,
                    carryLen = lookaheadEsCarryLen
                )
            } else {
                false
            }
            val immediateKf = rai || immediateEsKf

            if (immediateKf) {
                if (waitingForFirstKeyframe) {
                    waitingForFirstKeyframe = false
                    openNewSegment(incomingStartsWithPat = false)
                } else {
                    maybeCutBeforeVideoPes(
                        isKeyframe = true,
                        incomingPts90k = packetPts,
                        nowMs = now
                    )
                }
                writeCommittedMediaPacket(buf, offset, pid, true, payloadRel, now)
                return
            }

            // Hold this video PUSI in lookahead in case SPS/IDR sits in continuation packets 2..4
            lookaheadActive = true
            lookaheadVideoPackets = 1
            lookaheadFirstPts90k = packetPts
            lookaheadIsKeyframe = false
            lookaheadPackets.clear()
            lookaheadPackets.add(buf.copyOfRange(offset, offset + TimeshiftPolicy.TS_PACKET_SIZE))
            return
        }

        if (lookaheadActive) {
            val pktCopy = buf.copyOfRange(offset, offset + TimeshiftPolicy.TS_PACKET_SIZE)
            lookaheadPackets.add(pktCopy)
            if (isVideo) {
                lookaheadVideoPackets++
                val pktEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
                val payloadStart = if (payloadRel > 0) offset + payloadRel else pktEnd
                val esKf = if (payloadStart < pktEnd) {
                    TsPacketInspector.scanEsBytesForKeyframe(
                        data = buf,
                        offset = payloadStart,
                        length = pktEnd - payloadStart,
                        videoStreamType = videoStreamType,
                        carry = lookaheadEsCarry,
                        carryLen = lookaheadEsCarryLen
                    )
                } else {
                    false
                }
                if (esKf || TsPacketInspector.hasRandomAccessIndicator(buf, offset)) {
                    lookaheadIsKeyframe = true
                    commitLookahead(isKeyframe = true, nowMs = now)
                    return
                }
            }
            if (lookaheadVideoPackets >= MAX_LOOKAHEAD_VIDEO_PACKETS ||
                lookaheadPackets.size >= MAX_LOOKAHEAD_TOTAL_PACKETS
            ) {
                commitLookahead(isKeyframe = false, nowMs = now)
            }
            return
        }

        if (waitingForFirstKeyframe) {
            keyframeWaitBytes += TimeshiftPolicy.TS_PACKET_SIZE.toLong()
            checkInitialKeyframeTimeout(now)
            return
        }

        // Phase 2 outside lookahead (continuation / audio / PSI): only cut on hard safety limits
        if (activeOutput == null) {
            openNewSegment(incomingStartsWithPat = (pid == 0))
        } else {
            val effectiveDurMs = computeEffectiveSegmentDurationMs(-1L, false, now)
            if (activeSegBytes >= minSegmentBytes &&
                (effectiveDurMs >= TimeshiftPolicy.HARD_CUT_DURATION_MS ||
                    activeSegBytes >= TimeshiftPolicy.HARD_MAX_SEGMENT_BYTES)
            ) {
                finalizeCurrentSegment(effectiveDurMs.coerceAtLeast(100L))
                openNewSegment(incomingStartsWithPat = (pid == 0))
            }
        }
        writeCommittedMediaPacket(buf, offset, pid, pusi, payloadRel, now)
    }

    private fun enterKeyframeWait(nowMs: Long) {
        waitingForFirstKeyframe = true
        keyframeWaitStartedAtMs = nowMs
        keyframeWaitBytes = 0L
        resetLookahead()
    }

    private fun resetLookahead() {
        lookaheadActive = false
        lookaheadPackets.clear()
        lookaheadVideoPackets = 0
        lookaheadFirstPts90k = -1L
        lookaheadIsKeyframe = false
        lookaheadEsCarryLen[0] = 0
    }

    private fun checkInitialKeyframeTimeout(nowMs: Long) {
        if (!waitingForFirstKeyframe || unsupportedSignaled) return
        val elapsedMs = if (keyframeWaitStartedAtMs > 0L) (nowMs - keyframeWaitStartedAtMs).coerceAtLeast(0L) else 0L
        if (keyframeWaitBytes >= TimeshiftPolicy.MAX_INITIAL_KEYFRAME_WAIT_BYTES ||
            elapsedMs >= TimeshiftPolicy.MAX_INITIAL_KEYFRAME_WAIT_MS
        ) {
            triggerUnsupportedStream("No initial video keyframe within $keyframeWaitBytes bytes / ${elapsedMs}ms")
        }
    }

    private fun triggerUnsupportedStream(reason: String) {
        if (unsupportedSignaled || closed) return
        unsupportedSignaled = true
        prePsiBuffer.clear()
        prePsiBytes = 0
        resetLookahead()
        onUnsupportedStream(reason)
    }

    private fun esPayloadStart(packet: ByteArray, offset: Int, payloadRelStart: Int): Int {
        val packetEnd = offset + TimeshiftPolicy.TS_PACKET_SIZE
        val payloadStart = offset + payloadRelStart
        if (payloadStart + 9 > packetEnd) return packetEnd
        if (packet[payloadStart] != 0.toByte() || packet[payloadStart + 1] != 0.toByte() || packet[payloadStart + 2] != 1.toByte()) {
            return packetEnd
        }
        val pesHeaderDataLen = packet[payloadStart + 8].toInt() and 0xFF
        val esStart = payloadStart + 9 + pesHeaderDataLen
        return minOf(esStart, packetEnd)
    }

    private fun maybeCutBeforeVideoPes(
        isKeyframe: Boolean,
        incomingPts90k: Long,
        nowMs: Long
    ) {
        if (activeOutput == null) {
            openNewSegment(incomingStartsWithPat = false)
            return
        }
        val effectiveDurMs = computeEffectiveSegmentDurationMs(incomingPts90k, true, nowMs)
        val minCutDurMs = if (activeSeq == 0L) {
            TimeshiftPolicy.FIRST_SEGMENT_MIN_MS
        } else {
            TimeshiftPolicy.MIN_SEGMENT_DURATION_MS
        }
        val shouldCutBeforePacket = activeSegBytes >= minSegmentBytes && (
            (isKeyframe && effectiveDurMs >= minCutDurMs) ||
                (effectiveDurMs >= TimeshiftPolicy.FORCE_CUT_DURATION_MS) ||
                effectiveDurMs >= TimeshiftPolicy.HARD_CUT_DURATION_MS ||
                activeSegBytes >= TimeshiftPolicy.HARD_MAX_SEGMENT_BYTES
            )
        if (shouldCutBeforePacket) {
            finalizeCurrentSegment(effectiveDurMs.coerceAtLeast(100L))
            openNewSegment(incomingStartsWithPat = false)
        }
    }

    private fun commitLookahead(isKeyframe: Boolean, nowMs: Long) {
        if (!lookaheadActive) return
        val buffered = lookaheadPackets.toList()
        val headPts = lookaheadFirstPts90k
        resetLookahead()

        if (waitingForFirstKeyframe) {
            if (!isKeyframe) {
                keyframeWaitBytes += buffered.size.toLong() * TimeshiftPolicy.TS_PACKET_SIZE
                checkInitialKeyframeTimeout(nowMs)
                return
            }
            waitingForFirstKeyframe = false
            openNewSegment(incomingStartsWithPat = false)
        } else {
            maybeCutBeforeVideoPes(
                isKeyframe = isKeyframe,
                incomingPts90k = headPts,
                nowMs = nowMs
            )
        }

        for (pkt in buffered) {
            val pktPid = TsPacketInspector.pidOf(pkt, 0)
            val pktPusi = TsPacketInspector.isPayloadUnitStart(pkt, 0)
            val pktRel = TsPacketInspector.payloadStartOffset(pkt, 0)
            writeCommittedMediaPacket(pkt, 0, pktPid, pktPusi, pktRel, nowMs)
        }
    }

    private fun writeCommittedMediaPacket(
        buf: ByteArray,
        offset: Int,
        pid: Int,
        pusi: Boolean,
        payloadRel: Int,
        nowMs: Long
    ) {
        if (activeOutput == null) {
            openNewSegment(incomingStartsWithPat = (pid == 0))
        }
        if (activeSegStartClockMs == 0L) {
            activeSegStartClockMs = nowMs
        }
        val isVideo = videoPid > 0 && pid == videoPid
        if (isVideo && pusi && payloadRel > 0) {
            val packetPts = TsPacketInspector.parsePesPts90kHz(buf, offset, payloadRel)
            if (packetPts >= 0L) {
                if (activeFirstPts90k < 0L || !activePtsInitializedFromVideo) {
                    activeFirstPts90k = packetPts
                    activeLastPts90k = packetPts
                    activePtsInitializedFromVideo = true
                } else if (TsPacketInspector.ptsDiffMs(activeFirstPts90k, packetPts) >= 0L &&
                    (activeLastPts90k < 0L || TsPacketInspector.ptsDiffMs(activeLastPts90k, packetPts) >= 0L)
                ) {
                    activeLastPts90k = packetPts
                }
            }
        }
        writePacketToActive(buf, offset, TimeshiftPolicy.TS_PACKET_SIZE)
    }

    private fun handlePmtPacket(buf: ByteArray, offset: Int, pusi: Boolean, payloadRel: Int) {
        val pktCopy = buf.copyOfRange(offset, offset + TimeshiftPolicy.TS_PACKET_SIZE)
        if (pusi) {
            val singleTrack = TsPacketInspector.parsePmtForVideoTrack(buf, offset)
            if (singleTrack != null) {
                videoPid = singleTrack.first
                videoStreamType = singleTrack.second
            }
            cachedPmtPackets.clear()
            cachedPmtPackets.add(pktCopy)
            isCollectingPmt = true
            collectingPmtLen = 0
            val payloadStart = offset + payloadRel
            if (payloadStart < offset + TimeshiftPolicy.TS_PACKET_SIZE) {
                val pField = buf[payloadStart].toInt() and 0xFF
                val tableStart = payloadStart + 1 + pField
                val copyLen = (offset + TimeshiftPolicy.TS_PACKET_SIZE) - tableStart
                if (copyLen > 0 && copyLen <= collectingPmtBuffer.size) {
                    System.arraycopy(buf, tableStart, collectingPmtBuffer, 0, copyLen)
                    collectingPmtLen = copyLen
                }
            }
        } else if (isCollectingPmt) {
            if (cachedPmtPackets.size < 4) {
                cachedPmtPackets.add(pktCopy)
                val payloadStart = offset + payloadRel
                val copyLen = (offset + TimeshiftPolicy.TS_PACKET_SIZE) - payloadStart
                if (copyLen > 0 && collectingPmtLen + copyLen <= collectingPmtBuffer.size) {
                    System.arraycopy(buf, payloadStart, collectingPmtBuffer, collectingPmtLen, copyLen)
                    collectingPmtLen += copyLen
                }
            }
            if (cachedPmtPackets.size >= 4) {
                finishCollectedPmt()
            }
        }
    }

    private fun finishCollectedPmt() {
        isCollectingPmt = false
        if (collectingPmtLen >= 12) {
            val parsed = TsPacketInspector.parsePmtSectionForVideoTrack(collectingPmtBuffer, 0, collectingPmtLen)
            if (parsed != null) {
                videoPid = parsed.first
                videoStreamType = parsed.second
            }
        }
        collectingPmtLen = 0
    }

    private fun flushPrePsiBuffer() {
        if (prePsiBuffer.isEmpty()) return
        val now = clockMs()
        val snapshot = prePsiBuffer.toList()
        prePsiBuffer.clear()
        prePsiBytes = 0
        for (pkt in snapshot) {
            if (unsupportedSignaled || closed) return
            val pktPid = TsPacketInspector.pidOf(pkt, 0)
            if (pktPid == 0 || (pmtPid > 0 && pktPid == pmtPid) || pktPid == NULL_PID) {
                continue
            }
            val pktPusi = TsPacketInspector.isPayloadUnitStart(pkt, 0)
            val pktRel = TsPacketInspector.payloadStartOffset(pkt, 0)
            processPostPsiPacket(pkt, 0, pktPid, pktPusi, pktRel, now)
        }
    }

    private fun computeEffectiveSegmentDurationMs(
        incomingPts90k: Long,
        incomingIsTrackedMedia: Boolean,
        nowMs: Long
    ): Long {
        val ptsSpanMs = when {
            activeFirstPts90k >= 0L && incomingIsTrackedMedia && incomingPts90k >= 0L ->
                TsPacketInspector.ptsDiffMs(activeFirstPts90k, incomingPts90k)
            activeFirstPts90k >= 0L && activeLastPts90k >= 0L ->
                TsPacketInspector.ptsDiffMs(activeFirstPts90k, activeLastPts90k)
            else -> -1L
        }
        if (ptsSpanMs in 100L..15_000L) {
            return ptsSpanMs
        }
        return if (activeSegStartClockMs > 0L) (nowMs - activeSegStartClockMs).coerceAtLeast(0L) else 0L
    }

    private fun openNewSegment(incomingStartsWithPat: Boolean) {
        if (closed) return
        val seq = nextSequence++
        val tmpFile = File(sessionDir, "seg_$seq.ts.tmp")
        activeSeq = seq
        activeTempFile = tmpFile
        activeOutput = BufferedOutputStream(FileOutputStream(tmpFile), 32 * 1024)
        activeSegBytes = 0L
        activeSegStartClockMs = clockMs()
        activeFirstPts90k = -1L
        activeLastPts90k = -1L
        activePtsInitializedFromVideo = false

        if (!incomingStartsWithPat) {
            cachedPatPacket?.let { pat ->
                writePacketToActive(pat, 0, TimeshiftPolicy.TS_PACKET_SIZE)
            }
            for (pmt in cachedPmtPackets) {
                writePacketToActive(pmt, 0, TimeshiftPolicy.TS_PACKET_SIZE)
            }
        }
    }

    private fun writePacketToActive(buf: ByteArray, offset: Int, len: Int) {
        val out = activeOutput ?: return
        out.write(buf, offset, len)
        activeSegBytes += len.toLong()
    }

    private fun finalizeCurrentSegment(durationMs: Long) {
        val out = activeOutput ?: return
        val tmpFile = activeTempFile ?: return
        val seq = activeSeq
        activeOutput = null
        activeTempFile = null

        runCatching {
            out.flush()
            out.close()
        }

        if (closed || !tmpFile.exists() || activeSegBytes <= 0L) {
            runCatching { tmpFile.delete() }
            return
        }

        val finalFile = File(sessionDir, "seg_$seq.ts")
        if (!tmpFile.renameTo(finalFile)) {
            runCatching {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
        }
        if (!finalFile.exists()) return

        val finalSize = finalFile.length()
        val disc = pendingDiscontinuity
        pendingDiscontinuity = false

        val meta = TimeshiftSegmentMeta(
            sequence = seq,
            file = finalFile,
            durationMs = durationMs.coerceAtLeast(100L),
            sizeBytes = finalSize,
            discontinuity = disc
        )

        var fireReady = false
        synchronized(ringLock) {
            ring.addLast(meta)
            segmentFilesBySeq[seq] = finalFile
            totalRingBytes += finalSize
            totalRingDurationMs += meta.durationMs
            evictOverflowLocked()

            if (!readyFired &&
                (totalRingDurationMs >= TimeshiftPolicy.MIN_READY_DURATION_MS || ring.size >= 2)
            ) {
                readyFired = true
                fireReady = true
            }
        }

        if (fireReady) {
            onPlaybackReady()
        }
    }

    private fun evictOverflowLocked() {
        val maxBytes = maxDiskBytesProvider().coerceAtLeast(0L)
        while (ring.size > MIN_RETAINED_SEGMENTS) {
            val overDuration = totalRingDurationMs > maxDurationMs
            val overBytes = maxBytes > 0L && totalRingBytes > maxBytes
            if (!overDuration && !overBytes) break

            val evicted = ring.removeFirst()
            segmentFilesBySeq.remove(evicted.sequence)
            totalRingBytes = (totalRingBytes - evicted.sizeBytes).coerceAtLeast(0L)
            totalRingDurationMs = (totalRingDurationMs - evicted.durationMs).coerceAtLeast(0L)
            if (evicted.discontinuity) {
                evictedDiscontinuities++
            }
            runCatching { evicted.file.delete() }
        }
    }

    @Synchronized
    fun markDiscontinuity() {
        if (closed) return
        val now = clockMs()
        if (lookaheadActive && !waitingForFirstKeyframe) {
            commitLookahead(isKeyframe = false, nowMs = now)
        } else {
            resetLookahead()
        }
        val currentDurMs = computeEffectiveSegmentDurationMs(-1L, false, now)
        if (activeOutput != null && currentDurMs >= 500L && activeSegBytes >= MIN_PARTIAL_DISCONTINUITY_BYTES) {
            finalizeCurrentSegment(currentDurMs)
        } else {
            runCatching { activeOutput?.close() }
            activeOutput = null
            activeTempFile?.let { runCatching { it.delete() } }
            activeTempFile = null
            activeSegBytes = 0L
        }
        carryLen = 0
        activeSegStartClockMs = 0L
        activeFirstPts90k = -1L
        activeLastPts90k = -1L
        activePtsInitializedFromVideo = false
        pendingDiscontinuity = true
        if (!waitingForInitialPsi) {
            enterKeyframeWait(now)
        }
    }

    @Synchronized
    fun flushPartialForShutdown() {
        if (closed || unsupportedSignaled) return
        val now = clockMs()
        if (lookaheadActive && !waitingForFirstKeyframe) {
            commitLookahead(isKeyframe = false, nowMs = now)
        } else {
            resetLookahead()
        }
        if (activeOutput == null) return
        val dur = computeEffectiveSegmentDurationMs(-1L, false, now)
        if (dur >= 500L && activeSegBytes >= MIN_PARTIAL_DISCONTINUITY_BYTES) {
            finalizeCurrentSegment(dur)
        }
    }

    fun renderPlaylist(): String {
        synchronized(ringLock) {
            return TimeshiftPolicy.renderHlsPlaylist(
                segments = ring.toList(),
                discontinuitySequence = evictedDiscontinuities
            )
        }
    }

    fun getSegmentFile(sequence: Long): File? {
        synchronized(ringLock) {
            return segmentFilesBySeq[sequence]?.takeIf { it.exists() }
        }
    }

    fun getStats(): TimeshiftStats {
        synchronized(ringLock) {
            return TimeshiftStats(
                bufferedDurationMs = totalRingDurationMs,
                segmentCount = ring.size,
                totalBytes = totalRingBytes
            )
        }
    }

    @Synchronized
    fun closeAndDeleteAll() {
        if (closed) return
        closed = true
        runCatching { activeOutput?.close() }
        activeOutput = null
        activeTempFile?.let { runCatching { it.delete() } }
        activeTempFile = null
        prePsiBuffer.clear()
        resetLookahead()
        synchronized(ringLock) {
            ring.clear()
            segmentFilesBySeq.clear()
            totalRingBytes = 0L
            totalRingDurationMs = 0L
        }
        runCatching { sessionDir.deleteRecursively() }
    }

    companion object {
        private const val CARRY_BUFFER_CAPACITY = 128 * 1024
        private const val MAX_PRE_PSI_BYTES = 128 * 1024
        private const val MIN_PARTIAL_DISCONTINUITY_BYTES = 32 * 1024L
        private const val MIN_RETAINED_SEGMENTS = 3
        private const val MAX_LOOKAHEAD_VIDEO_PACKETS = 4
        private const val MAX_LOOKAHEAD_TOTAL_PACKETS = 32
        private const val NULL_PID = 0x1FFF
    }
}
