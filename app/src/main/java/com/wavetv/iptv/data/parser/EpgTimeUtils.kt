package com.wavetv.iptv.data.parser

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object EpgTimeUtils {

    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    private val dateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US)

    fun floorToHalfHourMs(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zoneId)
        val flooredMin = if (zdt.minute < 30) 0 else 30
        return zdt.withMinute(flooredMin)
            .withSecond(0)
            .withNano(0)
            .toInstant()
            .toEpochMilli()
    }

    fun progressFraction(startMs: Long, endMs: Long, nowMs: Long): Float {
        if (endMs <= startMs) return 0f
        return ((nowMs - startMs).toDouble() / (endMs - startMs).toDouble())
            .toFloat()
            .coerceIn(0f, 1f)
    }

    fun formatTime(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).format(timeFormatter)
    }

    fun formatTimeRange(startMs: Long, endMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return "${formatTime(startMs, zoneId)} – ${formatTime(endMs, zoneId)}"
    }

    fun formatRemaining(endMs: Long, nowMs: Long): String {
        val remainingMin = ((endMs - nowMs) / 60_000L).coerceAtLeast(0L)
        return when {
            remainingMin >= 60L -> {
                val h = remainingMin / 60L
                val m = remainingMin % 60L
                if (m == 0L) "${h}h left" else "${h}h ${m}m left"
            }
            remainingMin > 0L -> "${remainingMin}m left"
            else -> "Ending"
        }
    }

    fun formatDurationMinutes(startMs: Long, endMs: Long): String {
        val mins = ((endMs - startMs) / 60_000L).coerceAtLeast(1L)
        return if (mins >= 60L) {
            val h = mins / 60L
            val m = mins % 60L
            if (m == 0L) "${h}h" else "${h}h ${m}m"
        } else {
            "${mins}m"
        }
    }

    fun formatLastUpdated(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0L) return "Never"
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).format(dateTimeFormatter)
    }
}
