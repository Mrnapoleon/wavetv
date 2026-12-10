package com.wavetv.iptv

import com.wavetv.iptv.data.repository.EpgRefreshPolicy
import com.wavetv.iptv.data.repository.EpgRefreshReason
import org.junit.Assert.assertEquals
import org.junit.Test

class EpgRefreshPolicyTest {

    private val nowMs = 1_795_747_000_000L

    @Test
    fun triggersNoActiveProgramsEvenWhenTimestampLooksFresh() {
        val reason = EpgRefreshPolicy.evaluate(
            nowMs = nowMs,
            epgLastUpdatedMs = nowMs - 30 * 60_000L, // only 30 min ago
            autoRefreshHours = 12,
            activeOrUpcomingProgramCount = 0,
            maxProgramEndTimeMs = null
        )
        assertEquals(EpgRefreshReason.NO_ACTIVE_PROGRAMS, reason)
    }

    @Test
    fun triggersLowFutureCoverageWhenScheduleEndsWithinSixHoursAndNotJustSynced() {
        val reason = EpgRefreshPolicy.evaluate(
            nowMs = nowMs,
            epgLastUpdatedMs = nowMs - 2 * 3600_000L,
            autoRefreshHours = 12,
            activeOrUpcomingProgramCount = 150,
            maxProgramEndTimeMs = nowMs + 4 * 3600_000L // less than 6h buffer
        )
        assertEquals(EpgRefreshReason.LOW_FUTURE_COVERAGE, reason)

        // Avoids 15-minute re-download loops when provider feed genuinely ends <6h ahead
        val suppressedDuringCooldown = EpgRefreshPolicy.evaluate(
            nowMs = nowMs,
            epgLastUpdatedMs = nowMs - 15 * 60_000L,
            autoRefreshHours = 12,
            activeOrUpcomingProgramCount = 150,
            maxProgramEndTimeMs = nowMs + 4 * 3600_000L
        )
        assertEquals(EpgRefreshReason.NONE, suppressedDuringCooldown)
    }

    @Test
    fun triggersStaleTimestampWhenRefreshIntervalElapsed() {
        val reason = EpgRefreshPolicy.evaluate(
            nowMs = nowMs,
            epgLastUpdatedMs = nowMs - 13 * 3600_000L, // > 12h
            autoRefreshHours = 12,
            activeOrUpcomingProgramCount = 500,
            maxProgramEndTimeMs = nowMs + 36 * 3600_000L
        )
        assertEquals(EpgRefreshReason.STALE_TIMESTAMP, reason)
    }

    @Test
    fun returnsNoneWhenProgramsCoverageAndTimestampAreHealthy() {
        val reason = EpgRefreshPolicy.evaluate(
            nowMs = nowMs,
            epgLastUpdatedMs = nowMs - 3 * 3600_000L,
            autoRefreshHours = 12,
            activeOrUpcomingProgramCount = 2400,
            maxProgramEndTimeMs = nowMs + 40 * 3600_000L
        )
        assertEquals(EpgRefreshReason.NONE, reason)
    }

    @Test
    fun returnsNoneWhenAutoRefreshIsManual() {
        val reason = EpgRefreshPolicy.evaluate(
            nowMs = nowMs,
            epgLastUpdatedMs = 0L,
            autoRefreshHours = 0,
            activeOrUpcomingProgramCount = 0,
            maxProgramEndTimeMs = null
        )
        assertEquals(EpgRefreshReason.NONE, reason)
    }
}
