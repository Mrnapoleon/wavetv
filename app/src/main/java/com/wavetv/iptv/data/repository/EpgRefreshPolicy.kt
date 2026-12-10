package com.wavetv.iptv.data.repository

enum class EpgRefreshReason {
    NONE,
    NO_ACTIVE_PROGRAMS,
    LOW_FUTURE_COVERAGE,
    STALE_TIMESTAMP
}

object EpgRefreshPolicy {
    const val IMPORT_PAST_MS: Long = 2L * 3600_000L
    const val IMPORT_FUTURE_MS: Long = 48L * 3600_000L
    const val MIN_FUTURE_COVERAGE_MS: Long = 6L * 3600_000L
    const val PRUNE_OLDER_THAN_MS: Long = 6L * 3600_000L
    const val PERIODIC_CHECK_INTERVAL_MS: Long = 15L * 60_000L
    const val MIN_FAILURE_BACKOFF_MS: Long = 2L * 60_000L
    const val MIN_COVERAGE_RETRY_INTERVAL_MS: Long = 60L * 60_000L

    fun evaluate(
        nowMs: Long,
        epgLastUpdatedMs: Long,
        autoRefreshHours: Int,
        activeOrUpcomingProgramCount: Int,
        maxProgramEndTimeMs: Long?
    ): EpgRefreshReason {
        if (autoRefreshHours <= 0) {
            return EpgRefreshReason.NONE
        }
        if (activeOrUpcomingProgramCount <= 0) {
            return EpgRefreshReason.NO_ACTIVE_PROGRAMS
        }
        if (maxProgramEndTimeMs == null || maxProgramEndTimeMs < nowMs + MIN_FUTURE_COVERAGE_MS) {
            val recentlySynced = epgLastUpdatedMs > 0L &&
                (nowMs - epgLastUpdatedMs) in 0L until MIN_COVERAGE_RETRY_INTERVAL_MS
            if (!recentlySynced) {
                return EpgRefreshReason.LOW_FUTURE_COVERAGE
            }
        }
        val staleMs = autoRefreshHours * 3600_000L
        if (epgLastUpdatedMs <= 0L || (nowMs - epgLastUpdatedMs) >= staleMs) {
            return EpgRefreshReason.STALE_TIMESTAMP
        }
        return EpgRefreshReason.NONE
    }
}
