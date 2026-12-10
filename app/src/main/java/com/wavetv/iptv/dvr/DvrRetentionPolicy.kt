package com.wavetv.iptv.dvr

import com.wavetv.iptv.drive.DriveRecordingItem

/**
 * Pure retention helper for WaveTV Cloud DVR so total recorded duration on Google Drive
 * stays within the configured rolling hour limit (default 10 hours) by pruning oldest items first.
 */
object DvrRetentionPolicy {
    const val DEFAULT_RETENTION_HOURS = 10
    private const val FALLBACK_BYTES_PER_SEC = 500_000L // ~4 Mbps fallback estimate when durationSec == 0

    fun effectiveDurationSec(item: DriveRecordingItem): Long {
        if (item.durationSec > 0L) return item.durationSec
        if (item.sizeBytes > 0L) {
            return (item.sizeBytes / FALLBACK_BYTES_PER_SEC).coerceAtLeast(60L)
        }
        return 60L
    }

    fun totalDurationSec(recordings: List<DriveRecordingItem>): Long {
        return recordings.sumOf { effectiveDurationSec(it) }
    }

    fun selectOldestToDelete(
        recordings: List<DriveRecordingItem>,
        maxRetentionHours: Int,
        reserveSec: Long = 0L,
        protectedFileIds: Set<String> = emptySet()
    ): List<DriveRecordingItem> {
        if (maxRetentionHours <= 0) return emptyList()
        val limitSec = maxRetentionHours.toLong() * 3600L
        val oldestFirst = recordings.sortedBy { it.createdTimeIso }
        var currentTotal = totalDurationSec(recordings) + reserveSec.coerceAtLeast(0L)
        if (currentTotal <= limitSec) return emptyList()

        val toDelete = ArrayList<DriveRecordingItem>()
        for (item in oldestFirst) {
            if (currentTotal <= limitSec) break
            if (item.fileId in protectedFileIds) continue
            toDelete.add(item)
            currentTotal -= effectiveDurationSec(item)
        }
        return toDelete
    }

    fun formatDurationCompact(totalSec: Long): String {
        val safeSec = totalSec.coerceAtLeast(0L)
        val totalMinutes = safeSec / 60L
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return when {
            hours <= 0L -> "${mins}m"
            mins == 0L -> "${hours}h"
            else -> "${hours}h ${mins}m"
        }
    }
}
