package com.wavetv.iptv

import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.ui.screens.buildTimelineSegments
import com.wavetv.iptv.ui.screens.nowScrollTargetDp
import com.wavetv.iptv.ui.screens.timelineCellWidthDp
import com.wavetv.iptv.ui.screens.timelineOffsetDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTimelineLayoutTest {

    private val start = 1_700_000_000_000L
    private val min = 60_000L
    private val end = start + 4 * 60 * min

    private fun prog(title: String, fromMin: Int, toMin: Int) = EpgProgramEntity(
        playlistId = 1,
        channelTvgId = "ch",
        title = title,
        startTimeMs = start + fromMin * min,
        endTimeMs = start + toMin * min
    )

    @Test
    fun shortShowsDoNotShiftLaterCells() {
        val segs = buildTimelineSegments(
            listOf(prog("A", 0, 5), prog("B", 5, 7), prog("C", 7, 60), prog("D", 60, 240)),
            start, end, "Ch"
        )
        val real = segs.filter { !it.isPlaceholder }
        assertEquals(listOf("A", "B", "C", "D"), real.map { it.title })
        // Each cell starts at its true time.
        assertEquals(start + 60 * min, real[3].startMs)
        assertEquals(timelineOffsetDp(start + 60 * min, start), timelineOffsetDp(real[3].startMs, start), 0.001f)
        // Durations are real (2 min show stays 2 min).
        assertEquals(2f, real[1].durationMin, 0.001f)
        // Total duration equals window -> row width matches header.
        assertEquals(240f, segs.sumOf { it.durationMin.toDouble() }.toFloat(), 0.01f)
    }

    @Test
    fun tinyCellsKeepMinimumFocusableWidth() {
        val segs = buildTimelineSegments(listOf(prog("A", 0, 1), prog("B", 1, 240)), start, end, "Ch")
        assertTrue(timelineCellWidthDp(segs.first()) >= 6f)
    }

    @Test
    fun gapsBecomePlaceholdersAtTrueOffsets() {
        val segs = buildTimelineSegments(listOf(prog("A", 30, 90)), start, end, "Ch")
        assertTrue(segs.first().isPlaceholder)
        assertEquals(start + 30 * min, segs[1].startMs)
        assertTrue(segs.last().isPlaceholder)
        assertEquals(start + 90 * min, segs.last().startMs)
    }

    @Test
    fun nowAnchorsThirtyMinutesFromLeft() {
        assertEquals(0f, nowScrollTargetDp(start + 10 * min, start), 0.001f)
        val target = nowScrollTargetDp(start + 90 * min, start)
        assertEquals(timelineOffsetDp(start + 60 * min, start), target, 0.001f)
    }
}
