package com.wavetv.iptv

import com.wavetv.iptv.data.parser.EpgTimeUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class EpgTimeUtilsTest {

    @Test
    fun progressClampsAndHalfHourFloorsCorrectly() {
        assertEquals(0f, EpgTimeUtils.progressFraction(1000L, 2000L, 500L), 0.001f)
        assertEquals(0.5f, EpgTimeUtils.progressFraction(1000L, 2000L, 1500L), 0.001f)
        assertEquals(1f, EpgTimeUtils.progressFraction(1000L, 2000L, 2500L), 0.001f)
        assertEquals(0f, EpgTimeUtils.progressFraction(2000L, 1000L, 1500L), 0.001f)

        val zdt = ZonedDateTime.of(2026, 11, 24, 19, 44, 12, 0, ZoneOffset.UTC)
        val floored = EpgTimeUtils.floorToHalfHourMs(zdt.toInstant().toEpochMilli(), ZoneOffset.UTC)
        val expected = ZonedDateTime.of(2026, 11, 24, 19, 30, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(expected, floored)

        assertEquals("30m left", EpgTimeUtils.formatRemaining(1000L + 30 * 60_000L, 1000L))
        assertEquals("1h 15m left", EpgTimeUtils.formatRemaining(1000L + 75 * 60_000L, 1000L))
        assertEquals("1h 30m", EpgTimeUtils.formatDurationMinutes(0L, 90 * 60_000L))
    }
}
