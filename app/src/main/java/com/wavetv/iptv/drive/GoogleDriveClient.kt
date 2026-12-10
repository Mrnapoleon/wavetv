package com.wavetv.iptv.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

data class DriveRecordingItem(
    val fileId: String,
    val fileName: String,
    val sizeBytes: Long,
    val createdTimeIso: String,
    val description: String,
    val channelName: String,
    val programTitle: String,
    val durationSec: Long
)

data class DeviceCodeSession(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int,
    val expiresAtMs: Long,
    val clientId: String,
    val clientSecret: String
)

sealed class DevicePollResult {
    data class Approved(val state: DriveAccountState) : DevicePollResult()
    data object Pending : DevicePollResult()
    data object SlowDown : DevicePollResult()
    data class Denied(val message: String) : DevicePollResult()
    data class Expired(val message: String) : DevicePollResult()
    data class Error(val message: String) : DevicePollResult()
}

class GoogleDriveClient(
    private val httpClient: OkHttpClient,
    private val authRepository: DriveAuthRepository
) {
    private val tokenMutex = Mutex()

    suspend fun requestDeviceCode(
        clientId: String = "",
        clientSecret: String = ""
    ): Result<DeviceCodeSession> = withContext(Dispatchers.IO) {
        try {
            val st = authRepository.state.value
            val cid = clientId.trim().ifBlank { st.tvDeviceClientId }
            val csec = clientSecret.trim().ifBlank { st.tvDeviceClientSecret }
            if (cid.isBlank() || csec.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("A TV & Limited Input Device OAuth Client ID and Client Secret are required")
                )
            }

            val form = FormBody.Builder()
                .add("client_id", cid)
                .add("scope", DEVICE_SCOPE)
                .build()
            val req = Request.Builder()
                .url(DEVICE_CODE_URL)
                .post(form)
                .build()

            val bodyStr = httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("Device code request failed (${resp.code}): ${extractOAuthError(raw)}")
                }
                raw
            }

            val session = parseDeviceCodeResponse(
                body = bodyStr,
                clientId = cid,
                clientSecret = csec,
                nowMs = System.currentTimeMillis()
            )
            Result.success(session)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pollDeviceToken(session: DeviceCodeSession): DevicePollResult = withContext(Dispatchers.IO) {
        try {
            val form = FormBody.Builder()
                .add("client_id", session.clientId)
                .add("client_secret", session.clientSecret)
                .add("device_code", session.deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()
            val req = Request.Builder()
                .url(TOKEN_URL)
                .post(form)
                .build()

            val (code, bodyStr) = httpClient.newCall(req).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }

            if (code !in 200..299) {
                val obj = runCatching { JSONObject(bodyStr) }.getOrNull()
                val err = obj?.optString("error").orEmpty()
                val desc = obj?.optString("error_description").orEmpty().ifBlank { bodyStr }
                return@withContext classifyDevicePollError(err, desc)
            }

            val json = JSONObject(bodyStr)
            val accessToken = json.optString("access_token")
            val refreshToken = json.optString("refresh_token")
            val expiresIn = json.optLong("expires_in", 3600L)
            if (accessToken.isBlank() || refreshToken.isBlank()) {
                return@withContext DevicePollResult.Error("Google did not return a refresh token. Please try again.")
            }
            val expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L

            tokenMutex.withLock {
                val email = fetchUserEmail(accessToken)
                val folderId = ensureRecordingsFolder(accessToken, authRepository.state.value.folderName)
                authRepository.saveCredentials(
                    clientId = session.clientId,
                    clientSecret = session.clientSecret,
                    refreshToken = refreshToken,
                    accessToken = accessToken,
                    expiresAtMs = expiresAtMs,
                    accountEmail = email,
                    folderId = folderId
                )
            }
            DevicePollResult.Approved(authRepository.state.value)
        } catch (e: Exception) {
            DevicePollResult.Error(e.message ?: "Network error while checking Google authorization")
        }
    }

    suspend fun exchangeCodeForTokens(
        clientId: String,
        clientSecret: String,
        code: String,
        codeVerifier: String,
        redirectUri: String = PkceOAuthHelper.DEFAULT_REDIRECT_URI
    ): Result<DriveAccountState> = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            try {
                val formBuilder = FormBody.Builder()
                    .add("client_id", clientId.trim())
                    .add("code", code.trim())
                    .add("code_verifier", codeVerifier)
                    .add("redirect_uri", redirectUri.trim())
                    .add("grant_type", "authorization_code")
                if (clientSecret.isNotBlank()) {
                    formBuilder.add("client_secret", clientSecret.trim())
                }
                val req = Request.Builder()
                    .url(TOKEN_URL)
                    .post(formBuilder.build())
                    .build()

                val json = httpClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException("OAuth token exchange failed (${resp.code}): ${extractOAuthError(bodyStr)}")
                    }
                    JSONObject(bodyStr)
                }

                val accessToken = json.optString("access_token")
                val refreshToken = json.optString("refresh_token")
                val expiresIn = json.optLong("expires_in", 3600L)
                if (accessToken.isBlank() || refreshToken.isBlank()) {
                    throw IOException("Google did not return a refresh token. Ensure consent prompt was approved.")
                }
                val expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L

                val email = fetchUserEmail(accessToken)
                val folderId = ensureRecordingsFolder(accessToken, authRepository.state.value.folderName)

                authRepository.saveCredentials(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    refreshToken = refreshToken,
                    accessToken = accessToken,
                    expiresAtMs = expiresAtMs,
                    accountEmail = email,
                    folderId = folderId
                )
                Result.success(authRepository.state.value)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun connectWithRefreshToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String
    ): Result<DriveAccountState> = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            try {
                val (accessToken, expiresAtMs, updatedRefresh) = refreshTokenRequest(
                    clientId = clientId.trim(),
                    clientSecret = clientSecret.trim(),
                    refreshToken = refreshToken.trim()
                )
                val email = fetchUserEmail(accessToken)
                val folderId = ensureRecordingsFolder(accessToken, authRepository.state.value.folderName)
                authRepository.saveCredentials(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    refreshToken = updatedRefresh ?: refreshToken.trim(),
                    accessToken = accessToken,
                    expiresAtMs = expiresAtMs,
                    accountEmail = email,
                    folderId = folderId
                )
                Result.success(authRepository.state.value)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun getValidAccessToken(): String = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            val st = authRepository.state.value
            if (!st.isConnected) {
                throw IOException("Google Drive is not connected")
            }
            val now = System.currentTimeMillis()
            if (st.accessToken.isNotBlank() && now < st.accessTokenExpiresAtMs - 120_000L) {
                return@withLock st.accessToken
            }
            val (newAccess, newExpires, maybeNewRefresh) = refreshTokenRequest(
                clientId = st.clientId,
                clientSecret = st.clientSecret,
                refreshToken = st.refreshToken
            )
            authRepository.updateAccessToken(newAccess, newExpires, maybeNewRefresh)
            newAccess
        }
    }

    suspend fun ensureFolderId(): String = withContext(Dispatchers.IO) {
        val current = authRepository.state.value
        val token = getValidAccessToken()
        if (current.folderId.isNotBlank()) {
            // Confirm folder wasn't deleted/trashed
            val checkReq = Request.Builder()
                .url("$FILES_URL/${current.folderId}?fields=id,trashed")
                .header("Authorization", "Bearer $token")
                .build()
            val exists = httpClient.newCall(checkReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    !obj.optBoolean("trashed", false)
                } else {
                    false
                }
            }
            if (exists) return@withContext current.folderId
        }
        val newFolderId = ensureRecordingsFolder(token, current.folderName)
        authRepository.updateFolderId(newFolderId)
        newFolderId
    }

    suspend fun listRecordings(): Result<List<DriveRecordingItem>> = withContext(Dispatchers.IO) {
        try {
            val token = getValidAccessToken()
            val folderId = ensureFolderId()
            val query = "'$folderId' in parents and trashed=false and mimeType!='application/vnd.google-apps.folder'"
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val fields = URLEncoder.encode("files(id,name,size,createdTime,description,appProperties)", "UTF-8")
            val url = "$FILES_URL?q=$encodedQuery&fields=$fields&orderBy=createdTime%20desc&pageSize=100"

            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .build()

            val items = httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("Drive list failed (${resp.code}): $body")
                }
                val root = JSONObject(body)
                val files = root.optJSONArray("files") ?: return@use emptyList()
                val out = ArrayList<DriveRecordingItem>(files.length())
                for (i in 0 until files.length()) {
                    val f = files.getJSONObject(i)
                    val props = f.optJSONObject("appProperties")
                    val rawName = f.optString("name", "Recording.ts")
                    out.add(
                        DriveRecordingItem(
                            fileId = f.optString("id"),
                            fileName = rawName,
                            sizeBytes = f.optString("size", "0").toLongOrNull() ?: 0L,
                            createdTimeIso = f.optString("createdTime", ""),
                            description = f.optString("description", ""),
                            channelName = props?.optString("wavetv_channel").orEmpty(),
                            programTitle = props?.optString("wavetv_title").orEmpty()
                                .ifBlank { rawName.substringBeforeLast('.') },
                            durationSec = props?.optString("wavetv_duration_sec")?.toLongOrNull() ?: 0L
                        )
                    )
                }
                out
            }
            Result.success(items)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteFile(fileId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val token = getValidAccessToken()
            val req = Request.Builder()
                .url("$FILES_URL/$fileId")
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 404) {
                    throw IOException("Drive delete failed (${resp.code})")
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateFileDuration(fileId: String, durationSec: Long) = withContext(Dispatchers.IO) {
        runCatching {
            val token = getValidAccessToken()
            val payload = JSONObject().put(
                "appProperties",
                JSONObject().put("wavetv_duration_sec", durationSec.toString())
            ).toString()
            val req = Request.Builder()
                .url("$FILES_URL/$fileId")
                .header("Authorization", "Bearer $token")
                .patch(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(req).execute().close()
        }
    }

    private fun refreshTokenRequest(
        clientId: String,
        clientSecret: String,
        refreshToken: String
    ): Triple<String, Long, String?> {
        val formBuilder = FormBody.Builder()
            .add("client_id", clientId)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
        if (clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", clientSecret)
        }
        val req = Request.Builder()
            .url(TOKEN_URL)
            .post(formBuilder.build())
            .build()

        return httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Google Drive token refresh failed (${resp.code}): ${extractOAuthError(bodyStr)}")
            }
            val json = JSONObject(bodyStr)
            val accessToken = json.optString("access_token")
            if (accessToken.isBlank()) throw IOException("Empty access_token from Google")
            val expiresIn = json.optLong("expires_in", 3600L)
            val newRefresh = json.optString("refresh_token").takeIf { it.isNotBlank() }
            Triple(accessToken, System.currentTimeMillis() + expiresIn * 1000L, newRefresh)
        }
    }

    private fun fetchUserEmail(accessToken: String): String {
        return try {
            val req = Request.Builder()
                .url(USERINFO_URL)
                .header("Authorization", "Bearer $accessToken")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                JSONObject(resp.body?.string().orEmpty()).optString("email", "")
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun ensureRecordingsFolder(accessToken: String, folderName: String): String {
        val safeName = folderName.replace("'", "\\'")
        val query = "name='$safeName' and mimeType='application/vnd.google-apps.folder' and trashed=false"
        val searchUrl = "$FILES_URL?q=${URLEncoder.encode(query, "UTF-8")}&fields=files(id,name)&pageSize=5"
        val searchReq = Request.Builder()
            .url(searchUrl)
            .header("Authorization", "Bearer $accessToken")
            .build()
        httpClient.newCall(searchReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                if (arr != null && arr.length() > 0) {
                    val found = arr.getJSONObject(0).optString("id")
                    if (found.isNotBlank()) return found
                }
            }
        }

        val createJson = JSONObject()
            .put("name", folderName)
            .put("mimeType", "application/vnd.google-apps.folder")
            .toString()
        val createReq = Request.Builder()
            .url(FILES_URL)
            .header("Authorization", "Bearer $accessToken")
            .post(createJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return httpClient.newCall(createReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Failed to create '$folderName' folder on Drive (${resp.code}): $body")
            }
            JSONObject(body).getString("id")
        }
    }

    private fun extractOAuthError(body: String): String {
        return try {
            val obj = JSONObject(body)
            val desc = obj.optString("error_description")
            val err = obj.optString("error")
            desc.ifBlank { err.ifBlank { body } }
        } catch (_: Exception) {
            body
        }
    }

    companion object {
        private const val DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val USERINFO_URL = "https://www.googleapis.com/oauth2/v2/userinfo"
        private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val DEVICE_SCOPE = "email https://www.googleapis.com/auth/drive.file"

        fun parseDeviceCodeResponse(
            body: String,
            clientId: String,
            clientSecret: String,
            nowMs: Long = System.currentTimeMillis()
        ): DeviceCodeSession {
            val json = JSONObject(body)
            val deviceCode = json.getString("device_code")
            val userCode = json.getString("user_code")
            val verificationUrl = json.optString("verification_url")
                .ifBlank { json.optString("verification_uri") }
                .ifBlank { "https://www.google.com/device" }
            val expiresInSec = json.optInt("expires_in", 1800).coerceAtLeast(60)
            val intervalSec = json.optInt("interval", 5).coerceAtLeast(5)
            return DeviceCodeSession(
                deviceCode = deviceCode,
                userCode = userCode,
                verificationUrl = verificationUrl,
                expiresInSec = expiresInSec,
                intervalSec = intervalSec,
                expiresAtMs = nowMs + expiresInSec * 1000L,
                clientId = clientId,
                clientSecret = clientSecret
            )
        }

        fun classifyDevicePollError(
            errorCode: String,
            errorDescription: String = ""
        ): DevicePollResult {
            val detail = errorDescription.ifBlank { errorCode }
            return when (errorCode.trim().lowercase()) {
                "authorization_pending" -> DevicePollResult.Pending
                "slow_down" -> DevicePollResult.SlowDown
                "access_denied" -> DevicePollResult.Denied(
                    errorDescription.ifBlank { "Authorization was denied on Google Sign-In." }
                )
                "expired_token" -> DevicePollResult.Expired(
                    errorDescription.ifBlank { "Sign-in code expired. Generate a new code to try again." }
                )
                else -> DevicePollResult.Error(detail.ifBlank { "Unknown Google OAuth error" })
            }
        }

        fun mediaDownloadUrl(fileId: String): String =
            "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
    }
}
