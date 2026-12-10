package com.wavetv.iptv.network

import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.data.repository.IptvRepository
import com.wavetv.iptv.drive.DeviceCodeSession
import com.wavetv.iptv.drive.DevicePollResult
import com.wavetv.iptv.drive.DriveAuthRepository
import com.wavetv.iptv.drive.GoogleDriveClient
import com.wavetv.iptv.drive.PkceOAuthHelper
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LanSetupServer(
    private val repository: IptvRepository,
    private val driveAuthRepository: DriveAuthRepository,
    private val googleDriveClient: GoogleDriveClient,
    port: Int = 8787
) : NanoHTTPD(port) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val setupToken: String = UUID.randomUUID().toString()

    @Volatile private var pendingClientId: String = ""
    @Volatile private var pendingClientSecret: String = ""
    @Volatile private var pendingCodeVerifier: String = ""
    @Volatile private var pendingRedirectUri: String = PkceOAuthHelper.DEFAULT_REDIRECT_URI
    @Volatile private var pendingDeviceSession: DeviceCodeSession? = null

    fun stopServer() {
        runCatching { stop() }
        scope.cancel()
    }

    private fun isAllowedHost(session: IHTTPSession): Boolean {
        val rawHost = session.headers["host"]?.trim().orEmpty()
        if (rawHost.isEmpty()) return true
        val hostOnly = rawHost.substringBefore(':').trim().lowercase()
        if (hostOnly == "localhost" || hostOnly == "127.0.0.1") return true
        // Accept IPv4 literals (e.g. 192.168.1.x); reject external domain names to block DNS rebinding
        return IPV4_HOST_REGEX.matches(hostOnly)
    }

    private fun hasValidSetupToken(session: IHTTPSession): Boolean {
        val provided = session.headers[SETUP_TOKEN_HEADER]?.trim().orEmpty()
        return provided.isNotEmpty() && provided == setupToken
    }

    override fun serve(session: IHTTPSession): Response {
        if (!isAllowedHost(session)) {
            return jsonError(Response.Status.FORBIDDEN, "Forbidden host header")
        }
        val uri = session.uri ?: "/"
        if (uri.startsWith("/api/") && !hasValidSetupToken(session)) {
            return jsonError(Response.Status.FORBIDDEN, "Missing or expired setup session token — reload the page")
        }
        return try {
            when {
                uri == "/" && session.method == Method.GET ->
                    newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", buildSetupHtml())

                uri == "/api/playlists" && session.method == Method.GET ->
                    handleGetPlaylists()

                uri == "/api/status" && session.method == Method.GET ->
                    handleGetStatus()

                uri == "/api/playlists" && session.method == Method.POST ->
                    handleAddPlaylist(session)

                uri == "/api/playlists/xtream" && session.method == Method.POST ->
                    handleAddXtreamPlaylist(session)

                uri == "/api/playlists/upload" && session.method == Method.POST ->
                    handleUploadPlaylist(session)

                uri == "/api/playlists/refresh" && session.method == Method.POST ->
                    handleRefreshPlaylist(session)

                uri == "/api/playlists/delete" && session.method == Method.POST ->
                    handleDeletePlaylist(session)

                uri == "/api/drive/status" && session.method == Method.GET ->
                    handleDriveStatus()

                uri == "/api/drive/save-tv-client" && session.method == Method.POST ->
                    handleSaveTvClient(session)

                uri == "/api/drive/start-device-flow" && session.method == Method.POST ->
                    handleStartDeviceFlow(session)

                uri == "/api/drive/poll-device-flow" && session.method == Method.POST ->
                    handlePollDeviceFlow()

                uri == "/api/drive/start-oauth" && session.method == Method.POST ->
                    handleDriveStartOAuth(session)

                uri == "/api/drive/complete-oauth" && session.method == Method.POST ->
                    handleDriveCompleteOAuth(session)

                uri == "/api/drive/connect-refresh-token" && session.method == Method.POST ->
                    handleDriveRefreshToken(session)

                uri == "/api/drive/disconnect" && session.method == Method.POST ->
                    handleDriveDisconnect()

                uri == "/api/curated-account" && session.method == Method.GET ->
                    handleGetCuratedAccount()

                uri == "/api/curated-account" && session.method == Method.POST ->
                    handlePostCuratedAccount(session)

                else ->
                    jsonError(Response.Status.NOT_FOUND, "Not found")
            }
        } catch (e: Exception) {
            jsonError(Response.Status.INTERNAL_ERROR, e.message ?: "Server error")
        }
    }

    private fun handleGetPlaylists(): Response {
        val list = runBlocking { repository.playlists.first() }
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("m3uUrl", XtreamUrlBuilder.redactPasswordForDisplay(p.m3uUrl))
                    put("epgUrl", XtreamUrlBuilder.redactPasswordForDisplay(p.epgUrl))
                    put("channelCount", p.channelCount)
                    put("lastUpdated", EpgTimeUtils.formatLastUpdated(p.lastUpdatedMs))
                    put("epgLastUpdated", EpgTimeUtils.formatLastUpdated(p.epgLastUpdatedMs))
                }
            )
        }
        return jsonOk(JSONObject().put("playlists", arr))
    }

    private fun handleGetStatus(): Response {
        val status = repository.syncStatus.value
        val obj = JSONObject().apply {
            put("isSyncing", status.isSyncing)
            put("message", status.message)
            put("error", status.error ?: JSONObject.NULL)
            put("lastSuccessMs", status.lastSuccessMs)
        }
        return jsonOk(obj)
    }

    private fun handleAddPlaylist(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val name = json.optString("name", "My IPTV").trim()
        val m3uUrl = json.optString("m3uUrl", "").trim()
        val epgUrl = json.optString("epgUrl", "").trim()
        val userAgent = json.optString("userAgent", "").trim()
        val epgOffsetMinutes = json.optInt("epgOffsetMinutes", 0)

        if (m3uUrl.isBlank()) {
            return jsonError(Response.Status.BAD_REQUEST, "M3U URL is required")
        }

        scope.launch {
            repository.addPlaylist(
                name = name,
                m3uUrl = m3uUrl,
                epgUrl = epgUrl,
                userAgent = userAgent,
                epgOffsetMinutes = epgOffsetMinutes
            )
        }
        return jsonOk(JSONObject().put("ok", true).put("message", "Import started on TV"))
    }

    private fun handleAddXtreamPlaylist(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val name = json.optString("name", "Xtream IPTV").trim()
        val serverUrl = XtreamUrlBuilder.normalizeServerUrl(json.optString("serverUrl", ""))
        val username = json.optString("username", "").trim()
        val password = json.optString("password", "").trim()
        val outputFormat = json.optString("outputFormat", "ts").trim()
        val epgUrl = json.optString("epgUrl", "").trim()
        val userAgent = json.optString("userAgent", "").trim()
        val epgOffsetMinutes = json.optInt("epgOffsetMinutes", 0)

        if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) {
            return jsonError(Response.Status.BAD_REQUEST, "Server URL, Username, and Password are required")
        }

        val m3uUrl = XtreamUrlBuilder.buildM3uUrl(serverUrl, username, password, outputFormat)
        val finalEpgUrl = epgUrl.ifBlank { XtreamUrlBuilder.buildEpgUrl(serverUrl, username, password) }

        scope.launch {
            repository.addPlaylist(
                name = name.ifBlank { "Xtream IPTV" },
                m3uUrl = m3uUrl,
                epgUrl = finalEpgUrl,
                userAgent = userAgent,
                epgOffsetMinutes = epgOffsetMinutes
            )
        }
        return jsonOk(
            JSONObject()
                .put("ok", true)
                .put("message", "Xtream Codes login sent to TV — importing channels...")
        )
    }

    private fun handleUploadPlaylist(session: IHTTPSession): Response {
        val contentLen = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLen > MAX_UPLOAD_BYTES) {
            return jsonError(Response.Status.BAD_REQUEST, "M3U file is too large (max 25 MB)")
        }
        val files = HashMap<String, String>()
        session.parseBody(files)

        val tempPath = files["file"]
            ?: return jsonError(Response.Status.BAD_REQUEST, "No M3U file uploaded")
        val uploadedFile = File(tempPath)
        if (!uploadedFile.exists() || uploadedFile.length() == 0L) {
            return jsonError(Response.Status.BAD_REQUEST, "Uploaded file is empty")
        }
        if (uploadedFile.length() > MAX_UPLOAD_BYTES) {
            return jsonError(Response.Status.BAD_REQUEST, "Uploaded file exceeds 25 MB limit")
        }

        val bytes = uploadedFile.readBytes()
        val name = session.parameters["name"]?.firstOrNull()?.trim().orEmpty()
            .ifBlank { session.parameters["file"]?.firstOrNull()?.substringBeforeLast('.') ?: "Uploaded M3U" }
        val epgUrl = session.parameters["epgUrl"]?.firstOrNull()?.trim().orEmpty()
        val userAgent = session.parameters["userAgent"]?.firstOrNull()?.trim().orEmpty()
        val epgOffsetMinutes = session.parameters["epgOffsetMinutes"]?.firstOrNull()?.toIntOrNull() ?: 0

        scope.launch {
            repository.importRawM3u(
                name = name,
                m3uBytes = bytes,
                epgUrl = epgUrl,
                userAgent = userAgent,
                epgOffsetMinutes = epgOffsetMinutes
            )
        }
        return jsonOk(JSONObject().put("ok", true).put("message", "File uploaded, importing channels..."))
    }

    private fun handleRefreshPlaylist(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val id = json.optLong("id", -1L)
        if (id <= 0L) return jsonError(Response.Status.BAD_REQUEST, "Invalid playlist id")
        scope.launch {
            repository.refreshPlaylistAndEpg(id)
        }
        return jsonOk(JSONObject().put("ok", true))
    }

    private fun handleDeletePlaylist(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val id = json.optLong("id", -1L)
        if (id <= 0L) return jsonError(Response.Status.BAD_REQUEST, "Invalid playlist id")
        scope.launch { repository.deletePlaylist(id) }
        return jsonOk(JSONObject().put("ok", true))
    }

    private fun handleDriveStatus(): Response {
        val st = driveAuthRepository.state.value
        return jsonOk(
            JSONObject()
                .put("isConnected", st.isConnected)
                .put("email", st.accountEmail)
                .put("folderName", st.folderName)
                .put("clientId", st.clientId)
                .put("hasTvDeviceClient", st.hasTvDeviceClient)
                .put("tvClientId", st.tvDeviceClientId)
        )
    }

    private fun handleSaveTvClient(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val clientId = json.optString("clientId", "").trim()
        val clientSecret = json.optString("clientSecret", "").trim()
        if (clientId.isBlank() || clientSecret.isBlank()) {
            return jsonError(Response.Status.BAD_REQUEST, "TV Client ID and Client Secret are required")
        }
        driveAuthRepository.saveTvDeviceClient(clientId, clientSecret)
        return jsonOk(JSONObject().put("ok", true).put("tvClientId", clientId))
    }

    private fun handleStartDeviceFlow(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val clientId = json.optString("clientId", "").trim()
        val clientSecret = json.optString("clientSecret", "").trim()
        if (clientId.isNotBlank() && clientSecret.isNotBlank()) {
            driveAuthRepository.saveTvDeviceClient(clientId, clientSecret)
        }
        val res = runBlocking {
            googleDriveClient.requestDeviceCode(clientId, clientSecret)
        }
        if (res.isFailure) {
            return jsonError(
                Response.Status.BAD_REQUEST,
                res.exceptionOrNull()?.message ?: "Could not start Google TV sign-in"
            )
        }
        val dev = res.getOrThrow()
        pendingDeviceSession = dev
        return jsonOk(
            JSONObject()
                .put("ok", true)
                .put("userCode", dev.userCode)
                .put("verificationUrl", dev.verificationUrl)
                .put("expiresInSec", dev.expiresInSec)
                .put("intervalSec", dev.intervalSec)
        )
    }

    private fun handlePollDeviceFlow(): Response {
        val sess = pendingDeviceSession
            ?: return jsonError(Response.Status.BAD_REQUEST, "No active sign-in code. Generate a code first.")
        return when (val poll = runBlocking { googleDriveClient.pollDeviceToken(sess) }) {
            is DevicePollResult.Approved -> {
                pendingDeviceSession = null
                jsonOk(
                    JSONObject()
                        .put("ok", true)
                        .put("status", "approved")
                        .put("email", poll.state.accountEmail)
                        .put("folderName", poll.state.folderName)
                )
            }
            DevicePollResult.Pending ->
                jsonOk(JSONObject().put("ok", true).put("status", "pending"))
            DevicePollResult.SlowDown ->
                jsonOk(JSONObject().put("ok", true).put("status", "slow_down"))
            is DevicePollResult.Denied -> {
                pendingDeviceSession = null
                jsonOk(JSONObject().put("ok", true).put("status", "denied").put("error", poll.message))
            }
            is DevicePollResult.Expired -> {
                pendingDeviceSession = null
                jsonOk(JSONObject().put("ok", true).put("status", "expired").put("error", poll.message))
            }
            is DevicePollResult.Error ->
                jsonOk(JSONObject().put("ok", true).put("status", "error").put("error", poll.message))
        }
    }

    private fun handleDriveStartOAuth(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val clientId = json.optString("clientId", "").trim()
        val clientSecret = json.optString("clientSecret", "").trim()
        if (clientId.isBlank()) {
            return jsonError(Response.Status.BAD_REQUEST, "Google OAuth Client ID is required")
        }
        val verifier = PkceOAuthHelper.generateCodeVerifier()
        val challenge = PkceOAuthHelper.generateCodeChallengeS256(verifier)
        pendingClientId = clientId
        pendingClientSecret = clientSecret
        pendingCodeVerifier = verifier
        pendingRedirectUri = PkceOAuthHelper.DEFAULT_REDIRECT_URI

        val authUrl = PkceOAuthHelper.buildAuthorizationUrl(
            clientId = clientId,
            redirectUri = pendingRedirectUri,
            codeChallenge = challenge,
            state = UUID.randomUUID().toString()
        )
        return jsonOk(
            JSONObject()
                .put("ok", true)
                .put("authUrl", authUrl)
                .put("redirectUri", pendingRedirectUri)
        )
    }

    private fun handleDriveCompleteOAuth(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val codeOrUrl = json.optString("codeOrUrl", "").trim()
        val clientId = json.optString("clientId", "").trim().ifBlank { pendingClientId }
        val clientSecret = json.optString("clientSecret", "").trim().ifBlank { pendingClientSecret }

        if (clientId.isBlank() || pendingCodeVerifier.isBlank()) {
            return jsonError(Response.Status.BAD_REQUEST, "Click '1. Open Google Sign-In' first")
        }
        val code = PkceOAuthHelper.extractAuthorizationCode(codeOrUrl)
            ?: return jsonError(Response.Status.BAD_REQUEST, "Could not find an authorization code in what you pasted")

        val res = runBlocking {
            googleDriveClient.exchangeCodeForTokens(
                clientId = clientId,
                clientSecret = clientSecret,
                code = code,
                codeVerifier = pendingCodeVerifier,
                redirectUri = pendingRedirectUri
            )
        }
        return if (res.isSuccess) {
            val st = res.getOrThrow()
            jsonOk(
                JSONObject()
                    .put("ok", true)
                    .put("email", st.accountEmail)
                    .put("folderName", st.folderName)
            )
        } else {
            jsonError(Response.Status.BAD_REQUEST, res.exceptionOrNull()?.message ?: "Google Drive link failed")
        }
    }

    private fun handleDriveRefreshToken(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val clientId = json.optString("clientId", "").trim()
        val clientSecret = json.optString("clientSecret", "").trim()
        val refreshToken = json.optString("refreshToken", "").trim()
        if (clientId.isBlank() || refreshToken.isBlank()) {
            return jsonError(Response.Status.BAD_REQUEST, "Client ID and Refresh Token are required")
        }
        val res = runBlocking {
            googleDriveClient.connectWithRefreshToken(clientId, clientSecret, refreshToken)
        }
        return if (res.isSuccess) {
            val st = res.getOrThrow()
            jsonOk(
                JSONObject()
                    .put("ok", true)
                    .put("email", st.accountEmail)
                    .put("folderName", st.folderName)
            )
        } else {
            jsonError(Response.Status.BAD_REQUEST, res.exceptionOrNull()?.message ?: "Token check failed")
        }
    }

    private fun handleDriveDisconnect(): Response {
        driveAuthRepository.disconnect()
        return jsonOk(JSONObject().put("ok", true))
    }

    private fun handleGetCuratedAccount(): Response {
        val summary = repository.getCuratedAccountSummary()
        return jsonOk(
            JSONObject()
                .put("ok", true)
                .put("host", summary.host)
                .put("username", summary.username)
                .put("source", summary.source.name)
                .put("hasCustomOverride", summary.hasCustomOverride)
                .put("hasBuiltInOverride", summary.hasBuiltInOverride)
                .put("defaultHost", StreamMirrorResolver.DEFAULT_CURATED_HOST)
        )
    }

    private fun handlePostCuratedAccount(session: IHTTPSession): Response {
        val json = readJsonBody(session)
        val action = json.optString("action", "save").trim()
        if (action.equals("clear", ignoreCase = true)) {
            repository.clearCustomStreamAccountOnly()
            scope.launch {
                repository.restoreDefaultPlaylist()
            }
            return jsonOk(
                JSONObject()
                    .put("ok", true)
                    .put("message", "Cleared saved IPTV login — enter username & password when ready.")
            )
        }

        val host = json.optString("host", "").trim()
        val username = json.optString("username", "").trim()
        val password = json.optString("password", "").trim()
        val res = runBlocking {
            repository.verifyAndSaveCuratedStreamAccount(host, username, password)
        }
        if (res.isFailure) {
            return jsonError(
                Response.Status.BAD_REQUEST,
                res.exceptionOrNull()?.message ?: "Could not verify curated account"
            )
        }
        val msg = res.getOrThrow()
        scope.launch {
            repository.restoreDefaultPlaylist()
        }
        return jsonOk(
            JSONObject()
                .put("ok", true)
                .put("message", msg)
        )
    }

    private fun readJsonBody(session: IHTTPSession): JSONObject {
        val contentLen = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLen > MAX_JSON_BODY_BYTES) {
            throw IllegalArgumentException("Request body too large")
        }
        val files = HashMap<String, String>()
        session.parseBody(files)
        val raw = files["postData"] ?: "{}"
        if (raw.length > MAX_JSON_BODY_BYTES) {
            throw IllegalArgumentException("Request body too large")
        }
        return if (raw.isBlank()) JSONObject() else JSONObject(raw)
    }

    private fun jsonOk(obj: JSONObject): Response {
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", obj.toString())
    }

    private fun jsonError(status: Response.Status, message: String): Response {
        return newFixedLengthResponse(
            status,
            "application/json; charset=utf-8",
            JSONObject().put("ok", false).put("error", message).toString()
        )
    }

    private fun buildSetupHtml(): String = """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <title>WaveTV Playlist Setup</title>
          <style>
            :root {
              --bg: #0f0f0f; --card: #181818; --input: #222222;
              --border: #303030; --text: #f1f1f1; --muted: #aaaaaa; --red: #ff0033;
            }
            * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
            body { margin: 0; background: var(--bg); color: var(--text); padding: 18px; }
            .wrap { max-width: 560px; margin: 0 auto; }
            .header { display: flex; align-items: center; gap: 12px; margin-bottom: 18px; }
            .badge { background: var(--red); color: #fff; font-weight: 800; padding: 6px 12px; border-radius: 10px; font-size: 16px; }
            h1 { margin: 0; font-size: 22px; }
            .sub { color: var(--muted); font-size: 13px; margin-top: 2px; }
            .card { background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 16px; margin-bottom: 16px; }
            .tabs { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 14px; }
            .tab { flex: 1 1 110px; padding: 10px 8px; border-radius: 10px; border: 1px solid var(--border); background: var(--input); color: var(--muted); font-size: 13px; font-weight: 600; cursor: pointer; }
            .tab.active { background: #fff; color: #0f0f0f; border-color: #fff; }
            label { display: block; font-size: 13px; color: var(--muted); margin: 10px 0 6px; }
            input, select { width: 100%; padding: 12px; border-radius: 10px; border: 1px solid var(--border); background: var(--input); color: var(--text); font-size: 15px; }
            .btn { width: 100%; margin-top: 16px; padding: 13px; border-radius: 999px; border: none; background: var(--red); color: #fff; font-size: 15px; font-weight: 700; cursor: pointer; }
            .btn-sec { background: #2c2c2c; color: #f1f1f1; padding: 8px 14px; border-radius: 999px; border: none; font-size: 13px; font-weight: 600; cursor: pointer; }
            .btn-del { background: #3b171c; color: #ff6b7b; }
            .status { display: none; padding: 12px 14px; border-radius: 10px; margin-bottom: 16px; font-size: 14px; }
            .status.show { display: block; background: #1d2838; border: 1px solid #355070; }
            .status.err { background: #3a161b; border-color: #7d2530; color: #ff9da6; }
            .status.ok { background: #153322; border-color: #266041; color: #9cf2bf; }
            .pl-row { display: flex; justify-content: space-between; align-items: center; gap: 10px; padding: 12px 0; border-bottom: 1px solid var(--border); }
            .pl-row:last-child { border-bottom: none; }
            .pl-name { font-weight: 700; font-size: 15px; }
            .pl-meta { color: var(--muted); font-size: 12px; margin-top: 3px; }
            .actions { display: flex; gap: 6px; flex-shrink: 0; }
            .hidden { display: none; }
          </style>
        </head>
        <body>
          <div class="wrap">
            <div class="header">
              <div class="badge">WaveTV</div>
              <div>
                <h1>TV Playlist Setup</h1>
                <div class="sub">Paste your IPTV playlist from your phone — syncs directly to your TV</div>
              </div>
            </div>

            <div id="statusBox" class="status"></div>

            <div class="card">
              <div class="tabs">
                <button id="tabCurated" class="tab active" onclick="switchTab('curated')">Curated Account</button>
                <button id="tabXtream" class="tab" onclick="switchTab('xtream')">Xtream Codes</button>
                <button id="tabUrl" class="tab" onclick="switchTab('url')">M3U URL</button>
                <button id="tabFile" class="tab" onclick="switchTab('file')">Upload .m3u</button>
                <button id="tabDrive" class="tab" onclick="switchTab('drive')">Google Drive DVR</button>
              </div>

              <div id="paneCurated">
                <div id="curatedStatusBanner" style="padding:12px;border-radius:10px;background:#202024;margin-bottom:12px;font-size:13px;">
                  Checking Curated Playlist account...
                </div>
                <div style="font-size:12px;color:var(--muted);line-height:1.5;margin-bottom:10px;">
                  Update your own <b>Server Host, Username &amp; Password</b> on the curated <b>My Live TV</b> lineup (keeps your channel groups, TV Guide, Favorites, and DVR intact).
                </div>
                <label>Server Host or URL *</label>
                <input id="curHost" placeholder="e.g. provider.example.com or http://host:8080" autocapitalize="none" autocorrect="off" />
                <label>Username *</label>
                <input id="curUser" placeholder="Your IPTV username" autocapitalize="none" autocorrect="off" />
                <label>Password *</label>
                <input id="curPass" type="password" placeholder="Your IPTV password" />
                <button class="btn" onclick="saveCuratedAccount()">Verify, Save &amp; Sync Curated Channels</button>
                <button id="btnCuratedReset" class="btn btn-del hidden" onclick="resetCuratedAccount()">Clear Saved Login</button>
              </div>

              <div id="paneXtream" class="hidden">
                <label>Playlist Name</label>
                <input id="xtName" placeholder="e.g. Main IPTV" />
                <label>Server URL *</label>
                <input id="xtServer" type="url" placeholder="http://server.example:8080" autocapitalize="none" autocorrect="off" />
                <label>Username *</label>
                <input id="xtUser" placeholder="Username" autocapitalize="none" autocorrect="off" />
                <label>Password *</label>
                <input id="xtPass" type="password" placeholder="Password" />
                <label>Stream Format</label>
                <select id="xtOutput">
                  <option value="ts">MPEG-TS (.ts) — Recommended</option>
                  <option value="m3u8">HLS (.m3u8)</option>
                </select>
                <label>XMLTV EPG URL (optional — auto-uses server xmltv.php if blank)</label>
                <input id="xtEpg" type="url" placeholder="Leave blank for server EPG" />
                <label>User-Agent Preset (optional)</label>
                <select id="xtUaPreset" onchange="applyXtUaPreset()">
                  <option value="">Default (WaveTV / VLC)</option>
                  <option value="TiviMate/4.7.0 (Linux; Android)">TiviMate</option>
                  <option value="VLC/3.0.18 LibVLC/3.0.18">VLC Media Player</option>
                  <option value="CUSTOM">Custom User-Agent...</option>
                </select>
                <input id="xtUa" class="hidden" style="margin-top:8px" placeholder="Enter custom User-Agent" />
                <label>EPG Time Offset (minutes)</label>
                <input id="xtOffset" type="number" value="0" />
                <button class="btn" onclick="submitXtream()">Connect Xtream &amp; Send to TV</button>
              </div>

              <div id="paneUrl" class="hidden">
                <label>Playlist Name</label>
                <input id="plName" placeholder="e.g. Living Room TV" />
                <label>M3U / M3U8 Playlist URL *</label>
                <input id="plM3u" type="url" placeholder="https://example.com/playlist.m3u8" />
                <label>XMLTV EPG URL (optional — auto-detected from #EXTM3U if blank)</label>
                <input id="plEpg" type="url" placeholder="https://example.com/epg.xml.gz" />
                <label>User-Agent Preset (optional)</label>
                <select id="uaPreset" onchange="applyUaPreset()">
                  <option value="">Default (WaveTV)</option>
                  <option value="TiviMate/4.7.0 (Linux; Android)">TiviMate</option>
                  <option value="VLC/3.0.18 LibVLC/3.0.18">VLC Media Player</option>
                  <option value="CUSTOM">Custom User-Agent...</option>
                </select>
                <input id="plUa" class="hidden" style="margin-top:8px" placeholder="Enter custom User-Agent" />
                <label>EPG Time Offset (minutes)</label>
                <input id="plOffset" type="number" value="0" />
                <button class="btn" onclick="submitUrl()">Send Playlist to TV</button>
              </div>

              <div id="paneFile" class="hidden">
                <label>Playlist Name</label>
                <input id="fileName" placeholder="e.g. Home IPTV" />
                <label>Choose .m3u or .m3u8 file *</label>
                <input id="m3uFile" type="file" accept=".m3u,.m3u8,text/plain" />
                <label>XMLTV EPG URL (optional)</label>
                <input id="fileEpg" type="url" placeholder="https://example.com/epg.xml.gz" />
                <button class="btn" onclick="submitFile()">Upload M3U to TV</button>
              </div>

              <div id="paneDrive" class="hidden">
                <div id="driveStatusBanner" style="padding:12px;border-radius:10px;background:#202024;margin-bottom:12px;font-size:13px;">
                  Checking Google Drive DVR status...
                </div>

                <div style="border:1px solid #355070;background:#141b24;border-radius:12px;padding:14px;margin-bottom:14px;">
                  <div style="font-weight:700;font-size:15px;margin-bottom:6px;">Quick TV Sign-In (Recommended — google.com/device)</div>
                  <div style="font-size:12px;color:var(--muted);line-height:1.5;margin-bottom:10px;">
                    Create a <b>TVs and Limited Input devices</b> OAuth Client ID once in Google Cloud Console (Drive API enabled, OAuth consent set to <b>Production</b> or add users as Test Users) so anyone can link their Google Drive without copying redirect URLs.
                  </div>
                  <label>TV Device OAuth Client ID <span id="tvClientSavedHint" style="color:#2ecc71"></span></label>
                  <input id="drvTvClientId" placeholder="1234567890-xxxx.apps.googleusercontent.com" />
                  <label>TV Device Client Secret</label>
                  <input id="drvTvClientSecret" type="password" placeholder="GOCSPX-... (leave blank if already saved on TV)" />
                  <div style="display:flex;gap:8px;margin-top:12px;">
                    <button class="btn" style="margin-top:0;flex:2;" onclick="startDeviceFlow()">Generate Sign-In Code</button>
                    <button class="btn" style="margin-top:0;flex:1;background:#2c2c2c;" onclick="saveTvClientOnly()">Save Client</button>
                  </div>
                  <div id="deviceCodeBox" class="hidden" style="margin-top:14px;padding:14px;border-radius:10px;background:#10141c;border:1px solid #2e4057;text-align:center;">
                    <div style="font-size:12px;color:var(--muted);">1. Tap the link below and sign in with the Google Drive account you want to record to:</div>
                    <div style="margin:10px 0;">
                      <a id="deviceAuthLink" href="https://www.google.com/device" target="_blank" style="display:inline-block;padding:10px 18px;border-radius:999px;background:#ffffff;color:#0f0f0f;font-weight:700;text-decoration:none;">Open google.com/device</a>
                    </div>
                    <div style="font-size:12px;color:var(--muted);">2. Enter this code:</div>
                    <div id="deviceUserCode" style="font-size:28px;font-weight:800;letter-spacing:4px;color:#ffffff;margin:6px 0;user-select:all;"></div>
                    <div id="devicePollStatus" style="font-size:12px;color:#8cc2ff;">Waiting for approval...</div>
                  </div>
                </div>

                <details style="margin-top:8px">
                  <summary style="font-size:13px;color:var(--muted);cursor:pointer;font-weight:600;">Fallback: Desktop OAuth (127.0.0.1 Redirect) or Refresh Token</summary>
                  <div style="padding-top:10px;">
                    <div style="font-size:12px;color:var(--muted);line-height:1.5;margin-bottom:10px;">
                      Use this fallback with a <b>Desktop app</b> OAuth Client ID: sign in with Google, approve Drive access, then copy the final <code>http://127.0.0.1:8787/...</code> address bar URL and paste it below.
                    </div>
                    <label>Google OAuth Client ID (Desktop App) *</label>
                    <input id="drvClientId" placeholder="1234567890-xxxx.apps.googleusercontent.com" />
                    <label>Client Secret (if provided by Google Console)</label>
                    <input id="drvClientSecret" placeholder="GOCSPX-..." />
                    <button class="btn" style="background:#2c2c2c" onclick="startDriveOAuth()">1. Open Google Sign-In</button>

                    <label style="margin-top:16px">2. Paste Redirect URL (http://127.0.0.1:8787/...) or Auth Code</label>
                    <input id="drvCodeUrl" placeholder="http://127.0.0.1:8787/oauth/callback?code=4/0A..." />
                    <button class="btn" onclick="completeDriveOAuth()">2. Link Google Drive</button>

                    <details style="margin-top:14px">
                      <summary style="font-size:13px;color:var(--muted);cursor:pointer">Or connect directly with an existing Refresh Token</summary>
                      <label>Refresh Token</label>
                      <input id="drvRefreshToken" placeholder="1//04..." />
                      <button class="btn" style="background:#2c2c2c" onclick="connectWithRefreshToken()">Save Refresh Token</button>
                    </details>
                  </div>
                </details>

                <button id="btnDriveDisconnect" class="btn btn-del hidden" onclick="disconnectDrive()">Disconnect Google Drive</button>
              </div>
            </div>

            <div class="card">
              <div style="font-weight:700; margin-bottom:8px;">Saved Playlists on TV</div>
              <div id="playlistsWrap" style="color:var(--muted); font-size:14px;">Loading...</div>
            </div>
          </div>

          <script>
            const SETUP_TOKEN = "$setupToken";
            const origFetch = window.fetch.bind(window);
            window.fetch = function(input, init) {
              const opts = Object.assign({}, init || {});
              const hdrs = new Headers(opts.headers || {});
              if (typeof input === 'string' && input.startsWith('/api/')) {
                hdrs.set('X-WaveTV-Setup-Token', SETUP_TOKEN);
              }
              opts.headers = hdrs;
              return origFetch(input, opts);
            };
            function switchTab(mode) {
              document.getElementById('tabCurated').classList.toggle('active', mode === 'curated');
              document.getElementById('tabXtream').classList.toggle('active', mode === 'xtream');
              document.getElementById('tabUrl').classList.toggle('active', mode === 'url');
              document.getElementById('tabFile').classList.toggle('active', mode === 'file');
              document.getElementById('tabDrive').classList.toggle('active', mode === 'drive');
              document.getElementById('paneCurated').classList.toggle('hidden', mode !== 'curated');
              document.getElementById('paneXtream').classList.toggle('hidden', mode !== 'xtream');
              document.getElementById('paneUrl').classList.toggle('hidden', mode !== 'url');
              document.getElementById('paneFile').classList.toggle('hidden', mode !== 'file');
              document.getElementById('paneDrive').classList.toggle('hidden', mode !== 'drive');
            }
            let curatedFormInitialized = false;
            async function loadCuratedAccount() {
              try {
                const res = await fetch('/api/curated-account');
                const d = await res.json();
                const banner = document.getElementById('curatedStatusBanner');
                const resetBtn = document.getElementById('btnCuratedReset');
                if (banner) {
                  if (d.source === 'CUSTOM_OVERRIDE') {
                    banner.innerHTML = '<b style="color:#2ecc71">Signed In:</b> ' + escapeHtml(d.username || '') + ' @ ' + escapeHtml(d.host || '');
                  } else if (d.source === 'BUILD_DEFAULT') {
                    banner.innerHTML = '<b style="color:#8cc2ff">Pre-Configured Login:</b> ' + escapeHtml(d.username || '') + ' @ ' + escapeHtml(d.host || '');
                  } else {
                    banner.innerHTML = '<b style="color:#ffb74d">Account Login Required</b> &mdash; enter your IPTV server host, username &amp; password below.';
                  }
                }
                if (resetBtn) {
                  if (d.hasCustomOverride) resetBtn.classList.remove('hidden');
                  else resetBtn.classList.add('hidden');
                }
                if (!curatedFormInitialized) {
                  curatedFormInitialized = true;
                  document.getElementById('curHost').value = d.host || d.defaultHost || '';
                  if (d.hasCustomOverride && d.username) {
                    document.getElementById('curUser').value = d.username;
                  }
                }
              } catch (_) {}
            }
            async function saveCuratedAccount() {
              const host = document.getElementById('curHost').value.trim();
              const username = document.getElementById('curUser').value.trim();
              const password = document.getElementById('curPass').value.trim();
              if (!host || !username || !password) {
                return showMsg('Please enter Server Host, Username, and Password.', true);
              }
              showMsg('Verifying credentials with provider...', false);
              const res = await fetch('/api/curated-account', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ action: 'save', host, username, password })
              });
              const data = await res.json();
              if (!data.ok) {
                return showMsg(data.error || 'Could not verify credentials', true);
              }
              document.getElementById('curPass').value = '';
              showMsg(data.message || 'Saved! Syncing curated channels on TV...', false);
              loadCuratedAccount();
              setTimeout(pollStatus, 400);
            }
            async function resetCuratedAccount() {
              const res = await fetch('/api/curated-account', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ action: 'clear' })
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed to reset', true);
              document.getElementById('curUser').value = '';
              document.getElementById('curPass').value = '';
              curatedFormInitialized = false;
              showMsg(data.message || 'Cleared saved IPTV login...', false);
              loadCuratedAccount();
              setTimeout(pollStatus, 400);
            }
            let devicePollTimer = null;
            let devicePollIntervalMs = 5000;
            function stopDevicePoll() {
              if (devicePollTimer) { clearTimeout(devicePollTimer); devicePollTimer = null; }
            }
            async function loadDriveStatus() {
              try {
                const res = await fetch('/api/drive/status');
                const d = await res.json();
                const banner = document.getElementById('driveStatusBanner');
                const disc = document.getElementById('btnDriveDisconnect');
                const hint = document.getElementById('tvClientSavedHint');
                if (d.clientId && !document.getElementById('drvClientId').value) {
                  document.getElementById('drvClientId').value = d.clientId;
                }
                if (d.tvClientId && !document.getElementById('drvTvClientId').value) {
                  document.getElementById('drvTvClientId').value = d.tvClientId;
                }
                if (hint) {
                  hint.textContent = d.hasTvDeviceClient ? '(Saved on TV)' : '';
                }
                if (d.isConnected) {
                  banner.innerHTML = '<b style="color:#2ecc71">Connected:</b> ' + escapeHtml(d.email || 'Google Drive Linked') + '<br/><span style="color:#aaa">Folder: ' + escapeHtml(d.folderName || 'WaveTV Recordings') + '</span>';
                  disc.classList.remove('hidden');
                } else {
                  banner.innerHTML = '<b style="color:#ff8c94">Not Connected</b> — Link your Google Drive below to enable Cloud DVR.';
                  disc.classList.add('hidden');
                }
              } catch (_) {}
            }
            async function saveTvClientOnly() {
              const clientId = document.getElementById('drvTvClientId').value.trim();
              const clientSecret = document.getElementById('drvTvClientSecret').value.trim();
              if (!clientId || !clientSecret) return showMsg('Enter both TV Client ID and Client Secret to save.', true);
              const res = await fetch('/api/drive/save-tv-client', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ clientId, clientSecret })
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Could not save TV Client', true);
              showMsg('Saved TV Device OAuth Client on TV! Future sign-ins work in 1 click from the TV.', false);
              loadDriveStatus();
            }
            async function startDeviceFlow() {
              stopDevicePoll();
              const clientId = document.getElementById('drvTvClientId').value.trim();
              const clientSecret = document.getElementById('drvTvClientSecret').value.trim();
              showMsg('Requesting TV sign-in code from Google...', false);
              const res = await fetch('/api/drive/start-device-flow', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ clientId, clientSecret })
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed to generate TV sign-in code', true);
              document.getElementById('deviceCodeBox').classList.remove('hidden');
              document.getElementById('deviceAuthLink').href = data.verificationUrl || 'https://www.google.com/device';
              document.getElementById('deviceUserCode').textContent = data.userCode || '';
              document.getElementById('devicePollStatus').textContent = 'Waiting for approval... Tap "Open google.com/device" above and enter this code.';
              showMsg('Code generated! Open google.com/device above and enter ' + data.userCode, false);
              devicePollIntervalMs = Math.max(5, parseInt(data.intervalSec || '5', 10) || 5) * 1000;
              loadDriveStatus();
              scheduleNextDevicePoll();
            }
            function scheduleNextDevicePoll() {
              stopDevicePoll();
              devicePollTimer = setTimeout(pollDeviceFlowOnce, devicePollIntervalMs);
            }
            async function pollDeviceFlowOnce() {
              try {
                const res = await fetch('/api/drive/poll-device-flow', { method: 'POST' });
                const data = await res.json();
                const ps = document.getElementById('devicePollStatus');
                if (!data.ok) {
                  if (ps) ps.textContent = data.error || 'Polling stopped';
                  return;
                }
                if (data.status === 'approved') {
                  stopDevicePoll();
                  if (ps) ps.textContent = 'Approved! Connected ' + (data.email || 'Google Drive');
                  showMsg('Connected Google Drive: ' + (data.email || 'Success') + ' (' + (data.folderName || 'WaveTV Recordings') + ')', false);
                  loadDriveStatus();
                  return;
                }
                if (data.status === 'slow_down') {
                  devicePollIntervalMs += 5000;
                  scheduleNextDevicePoll();
                  return;
                }
                if (data.status === 'pending') {
                  scheduleNextDevicePoll();
                  return;
                }
                stopDevicePoll();
                if (ps) ps.textContent = data.error || ('Stopped: ' + data.status);
                showMsg(data.error || 'Sign-in did not complete', true);
              } catch (_) {
                scheduleNextDevicePoll();
              }
            }
            async function startDriveOAuth() {
              const clientId = document.getElementById('drvClientId').value.trim();
              const clientSecret = document.getElementById('drvClientSecret').value.trim();
              if (!clientId) return showMsg('Paste your Google OAuth Client ID first.', true);
              const res = await fetch('/api/drive/start-oauth', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ clientId, clientSecret })
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed to build Google Sign-In link', true);
              window.open(data.authUrl, '_blank');
              showMsg('Google Sign-In opened! Approve access with your Google account, then paste the 127.0.0.1 redirect URL in Step 2.', false);
            }
            async function completeDriveOAuth() {
              const codeOrUrl = document.getElementById('drvCodeUrl').value.trim();
              const clientId = document.getElementById('drvClientId').value.trim();
              const clientSecret = document.getElementById('drvClientSecret').value.trim();
              if (!codeOrUrl) return showMsg('Paste the redirect URL or authorization code first.', true);
              showMsg('Linking Google Drive...', false);
              const res = await fetch('/api/drive/complete-oauth', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ codeOrUrl, clientId, clientSecret })
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed to link Drive', true);
              document.getElementById('drvCodeUrl').value = '';
              showMsg('Connected Google Drive: ' + (data.email || 'Success') + ' (' + data.folderName + ')', false);
              loadDriveStatus();
            }
            async function connectWithRefreshToken() {
              const clientId = document.getElementById('drvClientId').value.trim();
              const clientSecret = document.getElementById('drvClientSecret').value.trim();
              const refreshToken = document.getElementById('drvRefreshToken').value.trim();
              if (!clientId || !refreshToken) return showMsg('Enter Client ID and Refresh Token.', true);
              const res = await fetch('/api/drive/connect-refresh-token', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ clientId, clientSecret, refreshToken })
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed', true);
              showMsg('Connected Google Drive: ' + (data.email || 'Success'), false);
              loadDriveStatus();
            }
            async function disconnectDrive() {
              await fetch('/api/drive/disconnect', { method: 'POST' });
              showMsg('Disconnected Google Drive.', false);
              loadDriveStatus();
            }
            function applyXtUaPreset() {
              const sel = document.getElementById('xtUaPreset').value;
              const custom = document.getElementById('xtUa');
              if (sel === 'CUSTOM') { custom.classList.remove('hidden'); custom.value = ''; }
              else { custom.classList.add('hidden'); custom.value = sel; }
            }
            async function submitXtream() {
              const body = {
                name: document.getElementById('xtName').value.trim() || 'Xtream IPTV',
                serverUrl: document.getElementById('xtServer').value.trim(),
                username: document.getElementById('xtUser').value.trim(),
                password: document.getElementById('xtPass').value.trim(),
                outputFormat: document.getElementById('xtOutput').value,
                epgUrl: document.getElementById('xtEpg').value.trim(),
                userAgent: document.getElementById('xtUa').value.trim(),
                epgOffsetMinutes: parseInt(document.getElementById('xtOffset').value || '0', 10) || 0
              };
              if (!body.serverUrl || !body.username || !body.password) {
                return showMsg('Please enter Server URL, Username, and Password.', true);
              }
              const res = await fetch('/api/playlists/xtream', {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed', true);
              showMsg(data.message || 'Sent to TV!', false);
              document.getElementById('xtPass').value = '';
              setTimeout(pollStatus, 400);
            }
            function applyUaPreset() {
              const sel = document.getElementById('uaPreset').value;
              const custom = document.getElementById('plUa');
              if (sel === 'CUSTOM') { custom.classList.remove('hidden'); custom.value = ''; }
              else { custom.classList.add('hidden'); custom.value = sel; }
            }
            async function submitUrl() {
              const body = {
                name: document.getElementById('plName').value || 'My IPTV',
                m3uUrl: document.getElementById('plM3u').value.trim(),
                epgUrl: document.getElementById('plEpg').value.trim(),
                userAgent: document.getElementById('plUa').value.trim(),
                epgOffsetMinutes: parseInt(document.getElementById('plOffset').value || '0', 10) || 0
              };
              if (!body.m3uUrl) return showMsg('Please enter an M3U URL.', true);
              const res = await fetch('/api/playlists', {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
              });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Failed', true);
              showMsg(data.message || 'Sent to TV!', false);
              document.getElementById('plM3u').value = '';
              setTimeout(pollStatus, 400);
            }
            async function submitFile() {
              const fileInput = document.getElementById('m3uFile');
              if (!fileInput.files || !fileInput.files[0]) return showMsg('Select an .m3u file first.', true);
              const fd = new FormData();
              fd.append('file', fileInput.files[0]);
              fd.append('name', document.getElementById('fileName').value || fileInput.files[0].name.replace(/\.m3u8?$/i, ''));
              fd.append('epgUrl', document.getElementById('fileEpg').value.trim());
              const res = await fetch('/api/playlists/upload', { method: 'POST', body: fd });
              const data = await res.json();
              if (!data.ok) return showMsg(data.error || 'Upload failed', true);
              showMsg(data.message || 'Uploaded!', false);
              setTimeout(pollStatus, 400);
            }
            async function refreshPl(id) {
              await fetch('/api/playlists/refresh', {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ id })
              });
              pollStatus();
            }
            async function deletePl(id) {
              await fetch('/api/playlists/delete', {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ id })
              });
              loadPlaylists();
            }
            function showMsg(msg, isErr) {
              const el = document.getElementById('statusBox');
              el.textContent = msg;
              el.className = 'status show ' + (isErr ? 'err' : 'ok');
            }
            async function pollStatus() {
              try {
                const res = await fetch('/api/status');
                const s = await res.json();
                const el = document.getElementById('statusBox');
                if (s.isSyncing) {
                  el.textContent = s.message || 'Syncing on TV...';
                  el.className = 'status show';
                } else if (s.error) {
                  showMsg('Error: ' + s.error, true);
                } else if (s.message) {
                  showMsg(s.message, false);
                  loadPlaylists();
                }
              } catch (_) {}
            }
            async function loadPlaylists() {
              const res = await fetch('/api/playlists');
              const data = await res.json();
              const wrap = document.getElementById('playlistsWrap');
              if (!data.playlists || data.playlists.length === 0) {
                wrap.textContent = 'No playlists saved yet.';
                return;
              }
              wrap.innerHTML = data.playlists.map(p => `
                <div class="pl-row">
                  <div>
                    <div class="pl-name">${'$'}{escapeHtml(p.name)}</div>
                    <div class="pl-meta">${'$'}{p.channelCount} channels &bull; Guide: ${'$'}{escapeHtml(p.epgLastUpdated)}</div>
                  </div>
                  <div class="actions">
                    <button class="btn-sec" onclick="refreshPl(${'$'}{p.id})">Refresh</button>
                    <button class="btn-sec btn-del" onclick="deletePl(${'$'}{p.id})">Delete</button>
                  </div>
                </div>
              `).join('');
            }
            function escapeHtml(s) {
              return String(s).replace(/[&<>"']/g, m => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[m]));
            }
            loadPlaylists();
            loadDriveStatus();
            loadCuratedAccount();
            setInterval(() => { pollStatus(); loadPlaylists(); loadDriveStatus(); loadCuratedAccount(); }, 2500);
          </script>
        </body>
        </html>
    """.trimIndent()

    companion object {
        private const val SETUP_TOKEN_HEADER = "x-wavetv-setup-token"
        private const val MAX_JSON_BODY_BYTES = 64 * 1024
        private const val MAX_UPLOAD_BYTES = 25L * 1024L * 1024L
        private val IPV4_HOST_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    }
}
