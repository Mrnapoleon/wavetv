package com.wavetv.iptv.data.local

import android.content.Context
import android.content.SharedPreferences
import com.wavetv.iptv.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BufferProfile(
    val label: String,
    val description: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int
) {
    FAST(
        label = "Fast Zapping",
        description = "Lowest channel switch delay (~1s)",
        minBufferMs = 2500,
        maxBufferMs = 15000,
        bufferForPlaybackMs = 1000,
        bufferForPlaybackAfterRebufferMs = 2000
    ),
    BALANCED(
        label = "Balanced",
        description = "Recommended for everyday Live TV",
        minBufferMs = 5000,
        maxBufferMs = 25000,
        bufferForPlaybackMs = 1500,
        bufferForPlaybackAfterRebufferMs = 3000
    ),
    LARGE(
        label = "Large Buffer",
        description = "Extra smoothing for unstable streams",
        minBufferMs = 10000,
        maxBufferMs = 45000,
        bufferForPlaybackMs = 2500,
        bufferForPlaybackAfterRebufferMs = 5000
    )
}

enum class VideoResizeMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    ZOOM_16_9("Zoom 16:9"),
    ZOOM_4_3("4:3")
}

enum class TimeshiftBufferOption(
    val minutes: Int,
    val label: String,
    val description: String,
    val maxDiskMb: Int
) {
    OFF(0, "Off", "Direct live playback (fastest zap)", 0),
    MIN_5(5, "5 min", "~150–300 MB temp cache", 350),
    MIN_10(10, "10 min", "Recommended (~300–600 MB)", 650),
    MIN_15(15, "15 min", "Extended pause (~450–900 MB)", 950)
}

data class AppSettings(
    val guideLivePreviewEnabled: Boolean = false,
    val previewDelayMs: Long = 650L,
    val invertZapKeys: Boolean = false,
    val confirmExitOnBack: Boolean = false,
    val bufferProfile: BufferProfile = BufferProfile.FAST,
    val timeshiftMinutes: Int = 10,
    val defaultResizeMode: VideoResizeMode = VideoResizeMode.FIT,
    val epgAutoRefreshHours: Int = 12,
    val lastPlayedChannelId: Long? = null,
    val previousChannelId: Long? = null,
    val showRemoteHints: Boolean = true,
    val hasSeededDefaultPlaylist: Boolean = false,
    val usSanDiegoFilterEnabled: Boolean = true,
    val appliedFilterMigrationVersion: Int = 0,
    val dvrMaxRetentionHours: Int = 10,
    val appliedStreamAccountTag: String = "",
    val localDvrServerUrl: String = BuildConfig.DEFAULT_LOCAL_DVR_URL,
    val customStreamHost: String = "",
    val customStreamUsername: String = "",
    val customStreamPassword: String = ""
)

class PreferencesRepository(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("wavetv_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun loadSettings(): AppSettings {
        val bufferName = prefs.getString(KEY_BUFFER_PROFILE, BufferProfile.FAST.name)
        val buffer = BufferProfile.entries.firstOrNull { it.name == bufferName } ?: BufferProfile.FAST

        val resizeName = prefs.getString(KEY_RESIZE_MODE, VideoResizeMode.FIT.name)
        val resize = VideoResizeMode.entries.firstOrNull { it.name == resizeName } ?: VideoResizeMode.FIT

        val rawTimeshift = prefs.getInt(KEY_TIMESHIFT_MINUTES, 10)
        val timeshiftMinutes = TimeshiftBufferOption.entries
            .firstOrNull { it.minutes == rawTimeshift }?.minutes ?: 10

        val lastId = if (prefs.contains(KEY_LAST_CHANNEL_ID)) prefs.getLong(KEY_LAST_CHANNEL_ID, -1L).takeIf { it > 0 } else null
        val prevId = if (prefs.contains(KEY_PREV_CHANNEL_ID)) prefs.getLong(KEY_PREV_CHANNEL_ID, -1L).takeIf { it > 0 } else null

        return AppSettings(
            guideLivePreviewEnabled = prefs.getBoolean(KEY_AUTO_TUNE_ON_FOCUS, false),
            previewDelayMs = prefs.getLong(KEY_PREVIEW_DELAY_MS, 650L),
            invertZapKeys = prefs.getBoolean(KEY_INVERT_ZAP, false),
            confirmExitOnBack = prefs.getBoolean(KEY_CONFIRM_EXIT, false),
            bufferProfile = buffer,
            timeshiftMinutes = timeshiftMinutes,
            defaultResizeMode = resize,
            epgAutoRefreshHours = prefs.getInt(KEY_EPG_REFRESH_HOURS, 12),
            lastPlayedChannelId = lastId,
            previousChannelId = prevId,
            showRemoteHints = prefs.getBoolean(KEY_SHOW_HINTS, true),
            hasSeededDefaultPlaylist = prefs.getBoolean(KEY_SEEDED_DEFAULT_PLAYLIST, false),
            usSanDiegoFilterEnabled = prefs.getBoolean(KEY_US_SD_FILTER, true),
            appliedFilterMigrationVersion = prefs.getInt(KEY_FILTER_MIGRATION_VER, 0),
            dvrMaxRetentionHours = prefs.getInt(KEY_DVR_RETENTION_HOURS, 10),
            appliedStreamAccountTag = prefs.getString(KEY_STREAM_ACCOUNT_TAG, "").orEmpty(),
            localDvrServerUrl = prefs.getString(KEY_LOCAL_DVR_URL, null)
                ?.trim()
                ?.ifBlank { BuildConfig.DEFAULT_LOCAL_DVR_URL }
                ?: BuildConfig.DEFAULT_LOCAL_DVR_URL,
            customStreamHost = prefs.getString(KEY_CUSTOM_STREAM_HOST, "").orEmpty(),
            customStreamUsername = prefs.getString(KEY_CUSTOM_STREAM_USERNAME, "").orEmpty(),
            customStreamPassword = prefs.getString(KEY_CUSTOM_STREAM_PASSWORD, "").orEmpty()
        )
    }

    fun setGuideLivePreviewEnabled(enabled: Boolean) = update {
        prefs.edit().putBoolean(KEY_AUTO_TUNE_ON_FOCUS, enabled).apply()
        it.copy(guideLivePreviewEnabled = enabled)
    }

    fun setDvrMaxRetentionHours(hours: Int) = update {
        val safeHours = hours.coerceAtLeast(0)
        prefs.edit().putInt(KEY_DVR_RETENTION_HOURS, safeHours).apply()
        it.copy(dvrMaxRetentionHours = safeHours)
    }

    fun setInvertZapKeys(invert: Boolean) = update {
        prefs.edit().putBoolean(KEY_INVERT_ZAP, invert).apply()
        it.copy(invertZapKeys = invert)
    }

    fun setConfirmExitOnBack(confirm: Boolean) = update {
        prefs.edit().putBoolean(KEY_CONFIRM_EXIT, confirm).apply()
        it.copy(confirmExitOnBack = confirm)
    }

    fun setBufferProfile(profile: BufferProfile) = update {
        prefs.edit().putString(KEY_BUFFER_PROFILE, profile.name).apply()
        it.copy(bufferProfile = profile)
    }

    fun setTimeshiftMinutes(minutes: Int) = update {
        val valid = TimeshiftBufferOption.entries
            .firstOrNull { opt -> opt.minutes == minutes }?.minutes ?: 10
        prefs.edit().putInt(KEY_TIMESHIFT_MINUTES, valid).apply()
        it.copy(timeshiftMinutes = valid)
    }

    fun setDefaultResizeMode(mode: VideoResizeMode) = update {
        prefs.edit().putString(KEY_RESIZE_MODE, mode.name).apply()
        it.copy(defaultResizeMode = mode)
    }

    fun setEpgAutoRefreshHours(hours: Int) = update {
        prefs.edit().putInt(KEY_EPG_REFRESH_HOURS, hours).apply()
        it.copy(epgAutoRefreshHours = hours)
    }

    fun setShowRemoteHints(show: Boolean) = update {
        prefs.edit().putBoolean(KEY_SHOW_HINTS, show).apply()
        it.copy(showRemoteHints = show)
    }

    fun markDefaultPlaylistSeeded() = update {
        prefs.edit().putBoolean(KEY_SEEDED_DEFAULT_PLAYLIST, true).apply()
        it.copy(hasSeededDefaultPlaylist = true)
    }

    fun setUsSanDiegoFilterEnabled(enabled: Boolean) = update {
        prefs.edit().putBoolean(KEY_US_SD_FILTER, enabled).apply()
        it.copy(usSanDiegoFilterEnabled = enabled)
    }

    fun markFilterMigrationApplied(version: Int) = update {
        prefs.edit().putInt(KEY_FILTER_MIGRATION_VER, version).apply()
        it.copy(appliedFilterMigrationVersion = version)
    }

    fun markStreamAccountTagApplied(tag: String) = update {
        prefs.edit().putString(KEY_STREAM_ACCOUNT_TAG, tag).apply()
        it.copy(appliedStreamAccountTag = tag)
    }

    fun setLocalDvrServerUrl(url: String) = update {
        val clean = url.trim().trimEnd('/')
        prefs.edit().putString(KEY_LOCAL_DVR_URL, clean).apply()
        it.copy(localDvrServerUrl = clean)
    }

    fun setCustomStreamAccount(host: String, username: String, password: String) = update {
        val cleanHost = host.trim()
        val cleanUser = username.trim()
        val cleanPass = password.trim()
        prefs.edit()
            .putString(KEY_CUSTOM_STREAM_HOST, cleanHost)
            .putString(KEY_CUSTOM_STREAM_USERNAME, cleanUser)
            .putString(KEY_CUSTOM_STREAM_PASSWORD, cleanPass)
            .apply()
        it.copy(
            customStreamHost = cleanHost,
            customStreamUsername = cleanUser,
            customStreamPassword = cleanPass
        )
    }

    fun clearCustomStreamAccount() = update {
        prefs.edit()
            .remove(KEY_CUSTOM_STREAM_HOST)
            .remove(KEY_CUSTOM_STREAM_USERNAME)
            .remove(KEY_CUSTOM_STREAM_PASSWORD)
            .apply()
        it.copy(
            customStreamHost = "",
            customStreamUsername = "",
            customStreamPassword = ""
        )
    }

    fun recordChannelPlayed(channelId: Long) = update { current ->
        val prev = if (current.lastPlayedChannelId != null && current.lastPlayedChannelId != channelId) {
            current.lastPlayedChannelId
        } else {
            current.previousChannelId
        }
        val editor = prefs.edit().putLong(KEY_LAST_CHANNEL_ID, channelId)
        if (prev != null) editor.putLong(KEY_PREV_CHANNEL_ID, prev)
        editor.apply()
        current.copy(lastPlayedChannelId = channelId, previousChannelId = prev)
    }

    private val lock = Any()

    private inline fun update(transform: (AppSettings) -> AppSettings) {
        synchronized(lock) {
            _settings.value = transform(_settings.value)
        }
    }

    private companion object {
        const val KEY_AUTO_TUNE_ON_FOCUS = "auto_tune_on_focus"
        const val KEY_PREVIEW_DELAY_MS = "preview_delay_ms"
        const val KEY_INVERT_ZAP = "invert_zap_keys"
        const val KEY_CONFIRM_EXIT = "confirm_exit_on_back"
        const val KEY_BUFFER_PROFILE = "buffer_profile"
        const val KEY_TIMESHIFT_MINUTES = "timeshift_buffer_minutes"
        const val KEY_RESIZE_MODE = "default_resize_mode"
        const val KEY_EPG_REFRESH_HOURS = "epg_auto_refresh_hours"
        const val KEY_LAST_CHANNEL_ID = "last_played_channel_id"
        const val KEY_PREV_CHANNEL_ID = "previous_channel_id"
        const val KEY_SHOW_HINTS = "show_remote_hints"
        const val KEY_SEEDED_DEFAULT_PLAYLIST = "has_seeded_default_playlist"
        const val KEY_US_SD_FILTER = "us_san_diego_filter_enabled"
        const val KEY_FILTER_MIGRATION_VER = "applied_filter_migration_version"
        const val KEY_DVR_RETENTION_HOURS = "dvr_max_retention_hours"
        const val KEY_STREAM_ACCOUNT_TAG = "applied_stream_account_tag"
        const val KEY_LOCAL_DVR_URL = "local_dvr_server_url"
        const val KEY_CUSTOM_STREAM_HOST = "custom_stream_host"
        const val KEY_CUSTOM_STREAM_USERNAME = "custom_stream_username"
        const val KEY_CUSTOM_STREAM_PASSWORD = "custom_stream_password"
    }
}
