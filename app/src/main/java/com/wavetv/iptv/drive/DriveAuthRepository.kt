package com.wavetv.iptv.drive

import android.content.Context
import android.content.SharedPreferences
import com.wavetv.iptv.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DriveAccountState(
    val clientId: String = "",
    val clientSecret: String = "",
    val refreshToken: String = "",
    val accessToken: String = "",
    val accessTokenExpiresAtMs: Long = 0L,
    val accountEmail: String = "",
    val folderId: String = "",
    val folderName: String = "WaveTV Recordings",
    val isConnected: Boolean = false,
    val tvDeviceClientId: String = "",
    val tvDeviceClientSecret: String = "",
    val hasTvDeviceClient: Boolean = false
)

class DriveAuthRepository(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("wavetv_drive_auth", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<DriveAccountState> = _state.asStateFlow()

    private fun load(): DriveAccountState {
        val clientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        val clientSecret = prefs.getString(KEY_CLIENT_SECRET, "").orEmpty()
        val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, "").orEmpty()
        val accessToken = prefs.getString(KEY_ACCESS_TOKEN, "").orEmpty()
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val email = prefs.getString(KEY_EMAIL, "").orEmpty()
        val folderId = prefs.getString(KEY_FOLDER_ID, "").orEmpty()
        val folderName = prefs.getString(KEY_FOLDER_NAME, "WaveTV Recordings").orEmpty()
        val connected = clientId.isNotBlank() && refreshToken.isNotBlank()

        val savedTvClientId = prefs.getString(KEY_TV_CLIENT_ID, "").orEmpty().trim()
        val savedTvClientSecret = prefs.getString(KEY_TV_CLIENT_SECRET, "").orEmpty().trim()
        val effectiveTvClientId = savedTvClientId.ifBlank { BuildConfig.DRIVE_TV_CLIENT_ID.trim() }
        val effectiveTvClientSecret = savedTvClientSecret.ifBlank { BuildConfig.DRIVE_TV_CLIENT_SECRET.trim() }
        val hasTvClient = effectiveTvClientId.isNotBlank() && effectiveTvClientSecret.isNotBlank()

        return DriveAccountState(
            clientId = clientId,
            clientSecret = clientSecret,
            refreshToken = refreshToken,
            accessToken = accessToken,
            accessTokenExpiresAtMs = expiresAt,
            accountEmail = email,
            folderId = folderId,
            folderName = folderName.ifBlank { "WaveTV Recordings" },
            isConnected = connected,
            tvDeviceClientId = effectiveTvClientId,
            tvDeviceClientSecret = effectiveTvClientSecret,
            hasTvDeviceClient = hasTvClient
        )
    }

    fun saveTvDeviceClient(clientId: String, clientSecret: String) {
        prefs.edit()
            .putString(KEY_TV_CLIENT_ID, clientId.trim())
            .putString(KEY_TV_CLIENT_SECRET, clientSecret.trim())
            .apply()
        _state.value = load()
    }

    fun saveCredentials(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
        accessToken: String,
        expiresAtMs: Long,
        accountEmail: String,
        folderId: String
    ) {
        prefs.edit()
            .putString(KEY_CLIENT_ID, clientId.trim())
            .putString(KEY_CLIENT_SECRET, clientSecret.trim())
            .putString(KEY_REFRESH_TOKEN, refreshToken.trim())
            .putString(KEY_ACCESS_TOKEN, accessToken.trim())
            .putLong(KEY_EXPIRES_AT, expiresAtMs)
            .putString(KEY_EMAIL, accountEmail.trim())
            .putString(KEY_FOLDER_ID, folderId.trim())
            .apply()
        _state.value = load()
    }

    fun updateAccessToken(accessToken: String, expiresAtMs: Long, newRefreshToken: String? = null) {
        val editor = prefs.edit()
            .putString(KEY_ACCESS_TOKEN, accessToken.trim())
            .putLong(KEY_EXPIRES_AT, expiresAtMs)
        if (!newRefreshToken.isNullOrBlank()) {
            editor.putString(KEY_REFRESH_TOKEN, newRefreshToken.trim())
        }
        editor.apply()
        _state.value = load()
    }

    fun updateAccountDetails(email: String, folderId: String) {
        prefs.edit()
            .putString(KEY_EMAIL, email.trim())
            .putString(KEY_FOLDER_ID, folderId.trim())
            .apply()
        _state.value = load()
    }

    fun updateFolderId(folderId: String) {
        prefs.edit().putString(KEY_FOLDER_ID, folderId.trim()).apply()
        _state.value = load()
    }

    fun disconnect() {
        prefs.edit()
            .remove(KEY_CLIENT_ID)
            .remove(KEY_CLIENT_SECRET)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_EMAIL)
            .remove(KEY_FOLDER_ID)
            .apply()
        _state.value = load()
    }

    private companion object {
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_CLIENT_SECRET = "client_secret"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_EXPIRES_AT = "access_token_expires_at"
        const val KEY_EMAIL = "account_email"
        const val KEY_FOLDER_ID = "folder_id"
        const val KEY_FOLDER_NAME = "folder_name"
        const val KEY_TV_CLIENT_ID = "tv_device_client_id"
        const val KEY_TV_CLIENT_SECRET = "tv_device_client_secret"
    }
}
