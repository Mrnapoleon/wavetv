package com.wavetv.iptv.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class WatchEvent(
    val channelId: Long,
    val channelName: String,
    val groupTitle: String,
    val tvgId: String,
    val programTitle: String = "",
    val programCategory: String = "",
    val startedAtMs: Long,
    val durationSec: Long = 0L
)

class WatchHistoryRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val _events = MutableStateFlow(
        pruneEvents(decodeEvents(prefs.getString(KEY_EVENTS, null)))
    )
    val events: StateFlow<List<WatchEvent>> = _events.asStateFlow()

    fun recordWatchStart(
        channel: ChannelEntity,
        programTitle: String = "",
        programCategory: String = "",
        startedAtMs: Long = System.currentTimeMillis()
    ): WatchEvent {
        val event = WatchEvent(
            channelId = channel.id,
            channelName = channel.name,
            groupTitle = channel.groupTitle,
            tvgId = channel.tvgId,
            programTitle = programTitle,
            programCategory = programCategory,
            startedAtMs = startedAtMs,
            durationSec = 0L
        )
        synchronized(lock) {
            val updated = pruneEvents(_events.value + event, referenceNowMs = startedAtMs)
            _events.value = updated
            prefs.edit().putString(KEY_EVENTS, encodeEvents(updated)).apply()
        }
        return event
    }

    fun updateWatchDuration(
        channelId: Long,
        startedAtMs: Long,
        durationSec: Long,
        programTitle: String? = null,
        programCategory: String? = null
    ) {
        val clampedDuration = durationSec.coerceAtLeast(0L)
        synchronized(lock) {
            val current = _events.value.toMutableList()
            val index = current.indexOfLast {
                it.channelId == channelId && it.startedAtMs == startedAtMs
            }
            if (index < 0) return
            val existing = current[index]
            current[index] = existing.copy(
                durationSec = clampedDuration,
                programTitle = if (!programTitle.isNullOrBlank()) programTitle else existing.programTitle,
                programCategory = if (!programCategory.isNullOrBlank()) programCategory else existing.programCategory
            )
            val updated = pruneEvents(current)
            _events.value = updated
            prefs.edit().putString(KEY_EVENTS, encodeEvents(updated)).apply()
        }
    }

    fun clearHistory() {
        synchronized(lock) {
            _events.value = emptyList()
            prefs.edit().remove(KEY_EVENTS).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "wavetv_watch_history"
        private const val KEY_EVENTS = "watch_events_json"
        private const val MAX_EVENTS = 250
        private const val RETENTION_MS = 45L * 24L * 60L * 60L * 1000L

        fun pruneEvents(
            events: List<WatchEvent>,
            referenceNowMs: Long? = null
        ): List<WatchEvent> {
            if (events.isEmpty()) return emptyList()
            val anchorMs = referenceNowMs ?: events.maxOf { it.startedAtMs }
            val cutoffMs = anchorMs - RETENTION_MS
            return events
                .filter { it.startedAtMs >= cutoffMs }
                .takeLast(MAX_EVENTS)
        }

        fun encodeEvents(events: List<WatchEvent>): String {
            val array = JSONArray()
            for (event in events) {
                val obj = JSONObject()
                obj.put("channelId", event.channelId)
                obj.put("channelName", event.channelName)
                obj.put("groupTitle", event.groupTitle)
                obj.put("tvgId", event.tvgId)
                obj.put("programTitle", event.programTitle)
                obj.put("programCategory", event.programCategory)
                obj.put("startedAtMs", event.startedAtMs)
                obj.put("durationSec", event.durationSec)
                array.put(obj)
            }
            return array.toString()
        }

        fun decodeEvents(json: String?): List<WatchEvent> {
            if (json.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(json)
                buildList(array.length()) {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val startedAtMs = obj.optLong("startedAtMs", 0L)
                        if (startedAtMs <= 0L) continue
                        add(
                            WatchEvent(
                                channelId = obj.optLong("channelId", 0L),
                                channelName = obj.optString("channelName", ""),
                                groupTitle = obj.optString("groupTitle", ""),
                                tvgId = obj.optString("tvgId", ""),
                                programTitle = obj.optString("programTitle", ""),
                                programCategory = obj.optString("programCategory", ""),
                                startedAtMs = startedAtMs,
                                durationSec = obj.optLong("durationSec", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
