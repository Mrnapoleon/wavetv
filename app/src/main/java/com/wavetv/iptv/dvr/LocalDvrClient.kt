package com.wavetv.iptv.dvr

import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.RecordingEntity
import com.wavetv.iptv.drive.DriveRecordingItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class LocalDvrStatus(
    val active: ActiveRecordingStatus?,
    val scheduled: List<RecordingEntity>,
    val recordings: List<DriveRecordingItem>
)

data class LocalDvrStartResult(
    val recordingId: Long,
    val supportsLiveRelay: Boolean = false
)

class LocalDvrClient(
    httpClient: OkHttpClient,
    private val token: String = com.wavetv.iptv.BuildConfig.DEFAULT_LOCAL_DVR_TOKEN
) {

    private val client: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val original = chain.request()
            val authToken = token.trim()
            val request = if (authToken.isNotEmpty() && original.header(TOKEN_HEADER) == null) {
                original.newBuilder().header(TOKEN_HEADER, authToken).build()
            } else {
                original
            }
            chain.proceed(request)
        }
        .build()

    /** Playback URL for a completed recording; carries the token as `?t=` because ExoPlayer plays it by URL. */
    fun buildStreamUrl(baseUrl: String, id: String): String =
        Companion.buildStreamUrl(baseUrl, id, token)

    /** Live MPEG-TS relay URL for an actively recording Home DVR stream (1 upstream connection). */
    fun buildLiveUrl(baseUrl: String, id: String): String =
        Companion.buildLiveUrl(baseUrl, id, token)

    suspend fun fetchStatus(baseUrl: String): Result<LocalDvrStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${cleanBase(baseUrl)}/api/status")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(extractError(raw, "Local DVR server error (${resp.code})"))
                }
                parseStatusJson(raw)
            }
        }
    }

    suspend fun startRecording(
        baseUrl: String,
        channel: ChannelEntity,
        programTitle: String,
        programDescription: String,
        userAgent: String,
        durationMinutes: Int,
        maxRetentionHours: Int
    ): Result<LocalDvrStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            val json = JSONObject().apply {
                put("channelId", channel.id)
                put("channelName", channel.name)
                put("programTitle", programTitle.ifBlank { channel.name })
                put("programDescription", programDescription)
                put("streamUrl", channel.streamUrl)
                put("userAgent", userAgent)
                put("durationMinutes", durationMinutes.coerceIn(5, 240))
                put("maxRetentionHours", normalizeRetentionHours(maxRetentionHours))
            }
            val req = Request.Builder()
                .url("${cleanBase(baseUrl)}/api/recordings/start")
                .post(json.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(extractError(raw, "Could not start Home DVR (${resp.code})"))
                }
                val parsed = JSONObject(raw)
                val recId = parsed.optLong("id", 0L).takeIf { it > 0L }
                    ?: throw IOException("Home DVR did not return a recording ID")
                LocalDvrStartResult(
                    recordingId = recId,
                    supportsLiveRelay = parsed.optBoolean("live_relay", false)
                )
            }
        }
    }

    suspend fun scheduleRecording(
        baseUrl: String,
        channel: ChannelEntity,
        programTitle: String,
        programDescription: String,
        userAgent: String,
        startMs: Long,
        endMs: Long,
        maxRetentionHours: Int
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val json = JSONObject().apply {
                put("channelId", channel.id)
                put("channelName", channel.name)
                put("programTitle", programTitle.ifBlank { channel.name })
                put("programDescription", programDescription)
                put("streamUrl", channel.streamUrl)
                put("userAgent", userAgent)
                put("startMs", startMs)
                put("endMs", endMs)
                put("maxRetentionHours", normalizeRetentionHours(maxRetentionHours))
            }
            val req = Request.Builder()
                .url("${cleanBase(baseUrl)}/api/recordings/schedule")
                .post(json.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(extractError(raw, "Could not schedule Home DVR (${resp.code})"))
                }
                JSONObject(raw).optLong("id", 0L).takeIf { it > 0L }
                    ?: throw IOException("Home DVR did not return a schedule ID")
            }
        }
    }

    suspend fun stopRecording(baseUrl: String, recordingId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${cleanBase(baseUrl)}/api/recordings/$recordingId/stop")
                .post("{}".toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw IOException(extractError(raw, "Stop request failed (${resp.code})"))
                }
            }
        }
    }

    suspend fun deleteRecording(baseUrl: String, fileIdOrId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = fileIdOrId.trim()
            val req = Request.Builder()
                .url("${cleanBase(baseUrl)}/api/recordings/$cleanId")
                .delete()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw IOException(extractError(raw, "Delete failed (${resp.code})"))
                }
            }
        }
    }

    private fun cleanBase(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    private fun extractError(raw: String, fallback: String): String {
        return runCatching {
            JSONObject(raw).optString("error", "").takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback)
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        const val TOKEN_HEADER = "X-WaveTV-Token"
        const val DEFAULT_RETENTION_HOURS = 10
        const val MAX_RETENTION_HOURS = 500

        private fun buildRecordingUrl(baseUrl: String, fileIdOrId: String, suffix: String, token: String): String {
            val url = "${baseUrl.trim().trimEnd('/')}/api/recordings/${fileIdOrId.trim()}/$suffix"
            val t = token.trim()
            return if (t.isEmpty()) url else "$url?t=${URLEncoder.encode(t, "UTF-8")}"
        }

        fun buildStreamUrl(baseUrl: String, fileIdOrId: String, token: String = ""): String =
            buildRecordingUrl(baseUrl, fileIdOrId, "stream", token)

        fun buildLiveUrl(baseUrl: String, fileIdOrId: String, token: String = ""): String =
            buildRecordingUrl(baseUrl, fileIdOrId, "live", token)

        /** Server accepts 0 (unlimited, guarded by free-disk floor) or 1..500 h; invalid values fall back to 10 h. */
        fun normalizeRetentionHours(hours: Int): Int =
            if (hours in 0..MAX_RETENTION_HOURS) hours else DEFAULT_RETENTION_HOURS

        fun parseStatusJson(body: String): LocalDvrStatus {
            val root = JSONObject(body)

            val activeObj = root.optJSONObject("active")
            val active = if (activeObj != null && activeObj.optLong("id", 0L) > 0L) {
                ActiveRecordingStatus(
                    recordingId = activeObj.optLong("id", 0L),
                    channelId = activeObj.optLong("channel_id", 0L),
                    channelName = activeObj.optString("channel_name", ""),
                    programTitle = activeObj.optString("program_title", ""),
                    startedAtMs = activeObj.optLong("actual_start_ms", 0L)
                        .takeIf { it > 0L } ?: activeObj.optLong("scheduled_start_ms", 0L),
                    scheduledEndMs = activeObj.optLong("scheduled_end_ms", 0L),
                    bytesRecorded = activeObj.optLong("bytes_recorded", 0L),
                    bytesUploaded = activeObj.optLong("bytes_recorded", 0L),
                    isFinalizing = activeObj.optString("status", "") == DvrManager.STATUS_UPLOADING,
                    supportsLiveRelay = activeObj.optBoolean("live_relay", false)
                )
            } else {
                null
            }

            val schedArray = root.optJSONArray("scheduled")
            val scheduled = if (schedArray != null) {
                buildList(schedArray.length()) {
                    for (i in 0 until schedArray.length()) {
                        val o = schedArray.optJSONObject(i) ?: continue
                        add(
                            RecordingEntity(
                                id = o.optLong("id", 0L),
                                channelId = o.optLong("channel_id", 0L),
                                channelName = o.optString("channel_name", ""),
                                channelLogoUrl = "",
                                // Server no longer exposes stream_url/user_agent (they carry IPTV credentials).
                                streamUrl = "",
                                userAgent = "",
                                programTitle = o.optString("program_title", ""),
                                programDescription = o.optString("program_description", ""),
                                scheduledStartMs = o.optLong("scheduled_start_ms", 0L),
                                scheduledEndMs = o.optLong("scheduled_end_ms", 0L),
                                actualStartMs = o.optLong("actual_start_ms", 0L),
                                actualEndMs = o.optLong("actual_end_ms", 0L),
                                status = o.optString("status", DvrManager.STATUS_SCHEDULED)
                            )
                        )
                    }
                }
            } else {
                emptyList()
            }

            val recArray = root.optJSONArray("recordings")
            val recordings = if (recArray != null) {
                buildList(recArray.length()) {
                    for (i in 0 until recArray.length()) {
                        val o = recArray.optJSONObject(i) ?: continue
                        val id = o.optLong("id", 0L)
                        if (id <= 0L) continue
                        val chName = o.optString("channel_name", "")
                        val progTitle = o.optString("program_title", chName)
                        add(
                            DriveRecordingItem(
                                fileId = id.toString(),
                                fileName = o.optString("file_name", ""),
                                sizeBytes = o.optLong("bytes_recorded", 0L),
                                createdTimeIso = o.optString("created_iso", ""),
                                description = o.optString("program_description", ""),
                                channelName = chName,
                                programTitle = progTitle,
                                durationSec = o.optLong("duration_sec", 0L)
                            )
                        )
                    }
                }
            } else {
                emptyList()
            }

            return LocalDvrStatus(
                active = active,
                scheduled = scheduled,
                recordings = recordings
            )
        }
    }
}
