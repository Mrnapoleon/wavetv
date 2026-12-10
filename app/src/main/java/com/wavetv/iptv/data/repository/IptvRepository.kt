package com.wavetv.iptv.data.repository

import android.content.Context
import com.wavetv.iptv.BuildConfig
import com.wavetv.iptv.data.local.ChannelDao
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgDao
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.local.HiddenGroupDao
import com.wavetv.iptv.data.local.HiddenGroupEntity
import com.wavetv.iptv.data.local.PlaylistDao
import com.wavetv.iptv.data.local.PlaylistEntity
import com.wavetv.iptv.data.local.PreferencesRepository
import com.wavetv.iptv.data.local.ProgramSearchResult
import com.wavetv.iptv.data.local.WaveTvDatabase
import com.wavetv.iptv.data.parser.M3uParser
import com.wavetv.iptv.data.parser.ParsedM3uChannel
import com.wavetv.iptv.data.parser.UsSanDiegoPlaylistFilter
import com.wavetv.iptv.data.parser.XmltvParser
import com.wavetv.iptv.network.StreamMirrorResolver
import com.wavetv.iptv.network.XtreamUrlBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SyncStatus(
    val isSyncing: Boolean = false,
    val message: String = "",
    val error: String? = null,
    val lastSuccessMs: Long = 0L
)

data class CuratedAccountSummary(
    val host: String,
    val username: String,
    val source: StreamMirrorResolver.CredentialSource,
    val hasCustomOverride: Boolean,
    val hasBuiltInOverride: Boolean
)

class IptvRepository(
    private val context: Context,
    private val database: WaveTvDatabase,
    private val playlistDao: PlaylistDao,
    private val channelDao: ChannelDao,
    private val epgDao: EpgDao,
    private val hiddenGroupDao: HiddenGroupDao,
    private val preferencesRepository: PreferencesRepository
) {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val syncMutex = Mutex()
    private val staleCheckMutex = Mutex()
    private val lastEpgFailureMs = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val _epgRevision = MutableStateFlow(0L)
    val epgRevision: StateFlow<Long> = _epgRevision.asStateFlow()
    private val _syncStatus = MutableStateFlow(SyncStatus())
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    val playlists: Flow<List<PlaylistEntity>> = playlistDao.observeAll()
    val visibleChannels: Flow<List<ChannelEntity>> = channelDao.observeVisibleChannels()
    val favoriteChannels: Flow<List<ChannelEntity>> = channelDao.observeFavorites()
    val recentChannels: Flow<List<ChannelEntity>> = channelDao.observeRecents()
    val visibleGroups: Flow<List<GroupCount>> = channelDao.observeVisibleGroups()
    val allGroups: Flow<List<GroupCount>> = channelDao.observeAllGroups()
    val hiddenGroups: Flow<List<HiddenGroupEntity>> = hiddenGroupDao.observeAll()
    val hiddenChannels: Flow<List<ChannelEntity>> = channelDao.observeHiddenChannels()
    val totalChannelCount: Flow<Int> = channelDao.observeTotalChannelCount()
    val totalProgramCount: Flow<Int> = epgDao.observeTotalProgramCount()

    suspend fun addPlaylist(
        name: String,
        m3uUrl: String,
        epgUrl: String = "",
        userAgent: String = "",
        epgOffsetMinutes: Int = 0
    ): Result<Long> = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { "My IPTV Playlist" }
        val cleanM3u = m3uUrl.trim()
        if (cleanM3u.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("M3U URL cannot be empty"))
        }
        val entity = PlaylistEntity(
            name = cleanName,
            m3uUrl = cleanM3u,
            epgUrl = epgUrl.trim(),
            userAgent = userAgent.trim(),
            epgOffsetMinutes = epgOffsetMinutes,
            autoRefreshHours = preferencesRepository.settings.value.epgAutoRefreshHours
        )
        val id = playlistDao.insert(entity)
        val refreshRes = refreshPlaylistAndEpg(id)
        if (refreshRes.isFailure) {
            Result.failure(refreshRes.exceptionOrNull() ?: IOException("Failed to import playlist"))
        } else {
            Result.success(id)
        }
    }

    suspend fun importRawM3u(
        name: String,
        m3uBytes: ByteArray,
        epgUrl: String = "",
        userAgent: String = "",
        epgOffsetMinutes: Int = 0
    ): Result<Long> = withContext(Dispatchers.IO) {
        if (m3uBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Uploaded M3U file is empty"))
        }
        val dir = File(context.filesDir, "playlists").apply { mkdirs() }
        val tempEntity = PlaylistEntity(
            name = name.trim().ifBlank { "Uploaded Playlist" },
            m3uUrl = "local://uploaded.m3u",
            epgUrl = epgUrl.trim(),
            userAgent = userAgent.trim(),
            epgOffsetMinutes = epgOffsetMinutes,
            autoRefreshHours = preferencesRepository.settings.value.epgAutoRefreshHours
        )
        val id = playlistDao.insert(tempEntity)
        val targetFile = File(dir, "playlist_$id.m3u")
        targetFile.writeBytes(m3uBytes)
        playlistDao.update(
            tempEntity.copy(
                id = id,
                m3uUrl = "local://${targetFile.name}",
                localFilePath = targetFile.absolutePath
            )
        )
        val refreshRes = refreshPlaylistAndEpg(id)
        if (refreshRes.isFailure) {
            Result.failure(refreshRes.exceptionOrNull() ?: IOException("Failed to parse M3U file"))
        } else {
            Result.success(id)
        }
    }

    suspend fun updatePlaylist(playlist: PlaylistEntity) = withContext(Dispatchers.IO) {
        playlistDao.update(playlist)
    }

    suspend fun deletePlaylist(id: Long) = withContext(Dispatchers.IO) {
        val existing = playlistDao.getById(id)
        if (existing != null && existing.localFilePath.isNotBlank()) {
            runCatching { File(existing.localFilePath).delete() }
        }
        playlistDao.deleteById(id)
    }

    suspend fun refreshPlaylistAndEpg(
        playlistId: Long,
        allowLargeDrop: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                var playlist = playlistDao.getById(playlistId)
                    ?: return@withLock Result.failure(IllegalStateException("Playlist not found"))
                if (playlist.localFilePath.isBlank() && playlist.m3uUrl in LEGACY_DEFAULT_PLAYLIST_URLS) {
                    playlist = playlist.copy(
                        m3uUrl = DEFAULT_PLAYLIST_URL,
                        epgUrl = playlist.epgUrl.ifBlank { DEFAULT_EPG_URL },
                        enabled = true
                    )
                    playlistDao.update(playlist)
                }

                _syncStatus.value = SyncStatus(
                    isSyncing = true,
                    message = "Downloading playlist '${playlist.name}'..."
                )

                val existingSnapshots = channelDao.getSnapshotForPlaylist(playlistId)
                val previousCount = existingSnapshots.size
                val snapshotByKey = HashMap<String, com.wavetv.iptv.data.local.ChannelStateSnapshot>(existingSnapshots.size)
                val snapshotByIdentity = HashMap<String, com.wavetv.iptv.data.local.ChannelStateSnapshot>(existingSnapshots.size)
                for (snap in existingSnapshots) {
                    snapshotByKey.putIfAbsent(StreamMirrorResolver.stableStreamKey(snap.streamUrl), snap)
                    snapshotByIdentity.putIfAbsent("${snap.tvgId}|${snap.name}", snap)
                }
                val usedSnapshotIds = HashSet<Long>(existingSnapshots.size)
                fun matchPrevious(
                    resolvedUrl: String,
                    rawUrl: String,
                    canonicalTvgId: String,
                    name: String
                ): com.wavetv.iptv.data.local.ChannelStateSnapshot? {
                    val candidate = snapshotByKey[StreamMirrorResolver.stableStreamKey(resolvedUrl)]
                        ?: snapshotByKey[StreamMirrorResolver.stableStreamKey(rawUrl)]
                        ?: snapshotByIdentity["$canonicalTvgId|$name"]
                    return candidate?.takeIf { usedSnapshotIds.add(it.id) }
                }
                val curatedCreds = currentCuratedCredentials()

                var detectedEpgUrl = ""
                var parsedTotal = 0
                val now = System.currentTimeMillis()

                val ua = playlist.userAgent.ifBlank { DEFAULT_USER_AGENT }
                var xtreamMaxConns = ""
                if (playlist.localFilePath.isBlank()) {
                    val xtreamCreds = XtreamUrlBuilder.parseXtreamM3uUrl(playlist.m3uUrl)
                    if (xtreamCreds != null) {
                        val apiUrl = XtreamUrlBuilder.buildPlayerApiUrl(
                            xtreamCreds.serverUrl,
                            xtreamCreds.username,
                            xtreamCreds.password
                        )
                        val apiClient = httpClient.newBuilder()
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(10, TimeUnit.SECONDS)
                            .build()
                        val userInfo = runCatching {
                            val apiReq = Request.Builder()
                                .url(apiUrl)
                                .header("User-Agent", ua)
                                .build()
                            apiClient.newCall(apiReq).execute().use { resp ->
                                if (resp.isSuccessful) {
                                    val bodyText = resp.body?.string().orEmpty()
                                    if (bodyText.isNotBlank()) {
                                        JSONObject(bodyText).optJSONObject("user_info")
                                    } else {
                                        null
                                    }
                                } else {
                                    null
                                }
                            }
                        }.getOrNull()

                        if (userInfo != null) {
                            if (userInfo.optInt("auth", 1) == 0) {
                                throw IOException("Invalid Xtream username or password")
                            }
                            val status = userInfo.optString("status", "").trim()
                            if (status.isNotBlank() && !status.equals("Active", ignoreCase = true)) {
                                throw IOException("Xtream account status: $status")
                            }
                            xtreamMaxConns = userInfo.optString("max_connections", "").trim()
                        }
                    }
                }

                // Download remote M3U outside the SQLite write transaction so slow/large playlists
                // never block concurrent favorites, watch-history, or DVR status writes.
                var tempM3uFile: File? = null
                val sourceFile: File = if (playlist.localFilePath.isNotBlank()) {
                    val file = File(playlist.localFilePath)
                    if (!file.exists()) throw IOException("Saved playlist file not found")
                    file
                } else {
                    val tmp = File(context.cacheDir, "m3u_sync_${playlistId}_${System.nanoTime()}.tmp")
                    tempM3uFile = tmp
                    val req = Request.Builder()
                        .url(playlist.m3uUrl)
                        .header("User-Agent", ua)
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code} while fetching playlist")
                        }
                        val body = resp.body ?: throw IOException("Empty response from playlist URL")
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(tmp).use { output ->
                                input.copyTo(output, bufferSize = 32 * 1024)
                            }
                        }
                    }
                    tmp
                }

                val streamAction: ((java.io.InputStream) -> Unit) -> Unit = { handler ->
                    try {
                        FileInputStream(sourceFile).use(handler)
                    } finally {
                        tempM3uFile?.let { runCatching { it.delete() } }
                    }
                }

                val filterEnabled = preferencesRepository.settings.value.usSanDiegoFilterEnabled &&
                    playlist.localFilePath.isBlank() &&
                    isCuratedDefaultPlaylistUrl(playlist.m3uUrl)

                var sortIdx = 0
                streamAction { stream ->
                    if (filterEnabled) {
                        val localMarket = UsSanDiegoPlaylistFilter.LocalMarket.fromCode(BuildConfig.DEFAULT_LOCAL_MARKET)
                        val filter = UsSanDiegoPlaylistFilter(localMarket)
                        val filteredEntries = ArrayList<ParsedM3uChannel>(700)
                        val unfilteredFallback = ArrayList<ParsedM3uChannel>()
                        var rawSeen = 0

                        M3uParser.parse(
                            inputStream = stream,
                            chunkSize = 1500,
                            onHeader = { header ->
                                if (header.epgUrl.isNotBlank()) {
                                    detectedEpgUrl = header.epgUrl
                                }
                            },
                            onChunk = { chunk ->
                                for (entry in chunk) {
                                    rawSeen++
                                    val accepted = filter.accept(entry)
                                    if (accepted != null) {
                                        if (unfilteredFallback.isNotEmpty()) {
                                            unfilteredFallback.clear()
                                        }
                                        filteredEntries.add(accepted)
                                    } else if (filteredEntries.isEmpty() && unfilteredFallback.size < 5000) {
                                        unfilteredFallback.add(entry)
                                    }
                                }
                                _syncStatus.value = SyncStatus(
                                    isSyncing = true,
                                    message = "Scanned $rawSeen channels (${filteredEntries.size} US & ${localMarket.shortLabel})..."
                                )
                            }
                        )

                        if (filteredEntries.isEmpty() && isDisabledOrErrorStub(unfilteredFallback)) {
                            throw IOException("Playlist source returned a disabled/error stub — kept your existing lineup")
                        }
                        val finalEntries = filter.finalizeEntries(filteredEntries)
                            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }
                        validateChannelCount(
                            newCount = finalEntries.size,
                            previousCount = previousCount,
                            allowLargeDrop = allowLargeDrop,
                            isCuratedDefault = true
                        )

                        database.runInTransaction {
                            channelDao.deleteByPlaylistSync(playlistId)
                            val entities = finalEntries.mapIndexed { idx, entry ->
                                val canonicalTvgId = entry.tvgId.ifBlank {
                                    "name:${XmltvParser.normalizeChannelKey(entry.tvgName.ifBlank { entry.name })}"
                                }
                                val resolvedUrl = resolveStreamUrlForPlaylist(playlist, entry.streamUrl, curatedCreds)
                                val prev = matchPrevious(resolvedUrl, entry.streamUrl, canonicalTvgId, entry.name)
                                ChannelEntity(
                                    id = prev?.id ?: 0L,
                                    playlistId = playlistId,
                                    channelNumber = if (filteredEntries.isNotEmpty()) idx + 1 else entry.channelNumber,
                                    name = entry.name,
                                    tvgId = canonicalTvgId,
                                    tvgName = entry.tvgName,
                                    logoUrl = entry.logoUrl,
                                    groupTitle = entry.groupTitle,
                                    streamUrl = resolvedUrl,
                                    userAgentOverride = entry.userAgentOverride,
                                    isFavorite = prev?.isFavorite ?: false,
                                    isHidden = prev?.isHidden ?: false,
                                    lastWatchedMs = prev?.lastWatchedMs ?: 0L,
                                    sortOrder = idx
                                )
                            }
                            for (batch in entities.chunked(1500)) {
                                channelDao.insertAllSync(batch)
                            }
                            parsedTotal = entities.size
                        }
                    } else {
                        database.runInTransaction {
                            channelDao.deleteByPlaylistSync(playlistId)
                            M3uParser.parse(
                                inputStream = stream,
                                chunkSize = 1500,
                                onHeader = { header ->
                                    if (header.epgUrl.isNotBlank()) {
                                        detectedEpgUrl = header.epgUrl
                                    }
                                },
                                onChunk = { chunk ->
                                    val entities = chunk.map { entry ->
                                        val canonicalTvgId = entry.tvgId.ifBlank {
                                            "name:${XmltvParser.normalizeChannelKey(entry.tvgName.ifBlank { entry.name })}"
                                        }
                                        val resolvedUrl = resolveStreamUrlForPlaylist(playlist, entry.streamUrl, curatedCreds)
                                        val prev = matchPrevious(resolvedUrl, entry.streamUrl, canonicalTvgId, entry.name)
                                        ChannelEntity(
                                            id = prev?.id ?: 0L,
                                            playlistId = playlistId,
                                            channelNumber = entry.channelNumber,
                                            name = entry.name,
                                            tvgId = canonicalTvgId,
                                            tvgName = entry.tvgName,
                                            logoUrl = entry.logoUrl,
                                            groupTitle = entry.groupTitle,
                                            streamUrl = resolvedUrl,
                                            userAgentOverride = entry.userAgentOverride,
                                            isFavorite = prev?.isFavorite ?: false,
                                            isHidden = prev?.isHidden ?: false,
                                            lastWatchedMs = prev?.lastWatchedMs ?: 0L,
                                            sortOrder = sortIdx++
                                        )
                                    }
                                    channelDao.insertAllSync(entities)
                                    parsedTotal += entities.size
                                    _syncStatus.value = SyncStatus(
                                        isSyncing = true,
                                        message = "Imported $parsedTotal channels for '${playlist.name}'..."
                                    )
                                }
                            )
                            // Throwing here rolls back the delete, keeping the previous lineup intact
                            validateChannelCount(
                                newCount = parsedTotal,
                                previousCount = previousCount,
                                allowLargeDrop = allowLargeDrop,
                                isCuratedDefault = playlist.localFilePath.isBlank() && isCuratedDefaultPlaylistUrl(playlist.m3uUrl)
                            )
                        }
                    }
                }

                playlistDao.updateSyncMeta(playlistId, now, parsedTotal)
                val finalEpgUrl = playlist.epgUrl.ifBlank { detectedEpgUrl }
                if (finalEpgUrl.isNotBlank() && finalEpgUrl != playlist.epgUrl) {
                    playlistDao.updateEpgUrl(playlistId, finalEpgUrl)
                }

                var epgWarning: String? = null
                if (finalEpgUrl.isNotBlank()) {
                    runCatching {
                        refreshEpgInternal(
                            playlist.copy(epgUrl = finalEpgUrl)
                        )
                    }.onFailure { err ->
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        epgWarning = err.message ?: "EPG failed"
                    }
                }

                val connNote = if (xtreamMaxConns.isNotBlank()) " · max $xtreamMaxConns conn" else ""
                val epgNote = if (epgWarning != null) " (guide unavailable: $epgWarning)" else ""
                _syncStatus.value = SyncStatus(
                    isSyncing = false,
                    message = "Synced '${playlist.name}' ($parsedTotal channels$connNote)$epgNote",
                    error = null,
                    lastSuccessMs = System.currentTimeMillis()
                )
                Result.success(Unit)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                _syncStatus.value = SyncStatus(
                    isSyncing = false,
                    message = "",
                    error = e.message ?: "Playlist sync failed"
                )
                Result.failure(e)
            }
        }
    }

    suspend fun refreshEpg(playlistId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                val playlist = playlistDao.getById(playlistId)
                    ?: return@withLock Result.failure(IllegalStateException("Playlist not found"))
                refreshEpgInternal(playlist)
                _syncStatus.value = SyncStatus(
                    isSyncing = false,
                    message = "Guide updated for '${playlist.name}'",
                    lastSuccessMs = System.currentTimeMillis()
                )
                Result.success(Unit)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                _syncStatus.value = SyncStatus(
                    isSyncing = false,
                    message = "",
                    error = e.message ?: "EPG update failed"
                )
                Result.failure(e)
            }
        }
    }

    private suspend fun refreshEpgInternal(playlist: PlaylistEntity) {
        val epgUrl = playlist.epgUrl.trim()
        if (epgUrl.isBlank()) return

        _syncStatus.value = SyncStatus(
            isSyncing = true,
            message = "Updating TV guide for '${playlist.name}'..."
        )

        val identities = channelDao.getChannelIdentityForPlaylist(playlist.id)
        if (identities.isEmpty()) return

        val knownTvgIds = HashSet<String>(identities.size)
        val normalizedMap = HashMap<String, MutableList<String>>(identities.size)
        for (ch in identities) {
            if (ch.tvgId.isNotBlank()) {
                knownTvgIds.add(ch.tvgId)
            }
            val n1 = XmltvParser.normalizeChannelKey(ch.name)
            if (n1.isNotEmpty()) {
                normalizedMap.getOrPut(n1) { ArrayList(2) }.add(ch.tvgId)
            }
            val n2 = XmltvParser.normalizeChannelKey(ch.tvgName)
            if (n2.isNotEmpty() && n2 != n1) {
                normalizedMap.getOrPut(n2) { ArrayList(2) }.add(ch.tvgId)
            }
        }

        val now = System.currentTimeMillis()
        val windowStart = now - EpgRefreshPolicy.IMPORT_PAST_MS
        val windowEnd = now + EpgRefreshPolicy.IMPORT_FUTURE_MS

        val ua = playlist.userAgent.ifBlank { DEFAULT_USER_AGENT }
        val req = Request.Builder()
            .url(epgUrl)
            .header("User-Agent", ua)
            .build()

        val tempFile = File(context.cacheDir, "epg_sync_${playlist.id}_${System.nanoTime()}.tmp")
        var insertedPrograms = 0
        try {
            var downloadError: IOException? = null
            var downloaded = false
            for (attempt in 1..2) {
                try {
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code} while fetching XMLTV EPG")
                        }
                        val body = resp.body ?: throw IOException("Empty XMLTV response")
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(tempFile).use { output ->
                                input.copyTo(output, bufferSize = 32 * 1024)
                            }
                        }
                    }
                    downloaded = true
                    break
                } catch (e: IOException) {
                    downloadError = e
                    runCatching { tempFile.delete() }
                    if (attempt < 2) {
                        kotlinx.coroutines.delay(2500L)
                    }
                }
            }
            if (!downloaded) {
                throw (downloadError ?: IOException("Failed to download XMLTV EPG"))
            }

            var clearedOld = false
            database.runInTransaction {
                FileInputStream(tempFile).use { stream ->
                    XmltvParser.parse(
                        inputStream = stream,
                        epgOffsetMinutes = playlist.epgOffsetMinutes,
                        knownTvgIds = knownTvgIds,
                        normalizedNameToTvgIds = normalizedMap,
                        windowStartMs = windowStart,
                        windowEndMs = windowEnd,
                        chunkSize = 2500,
                        onChunk = { chunk ->
                            if (chunk.isNotEmpty()) {
                                if (!clearedOld) {
                                    epgDao.deleteByPlaylistSync(playlist.id)
                                    clearedOld = true
                                }
                                val entities = chunk.map { p ->
                                    EpgProgramEntity(
                                        playlistId = playlist.id,
                                        channelTvgId = p.channelTvgId,
                                        title = p.title,
                                        description = p.description,
                                        category = p.category,
                                        iconUrl = p.iconUrl,
                                        startTimeMs = p.startTimeMs,
                                        endTimeMs = p.endTimeMs
                                    )
                                }
                                epgDao.insertAllSync(entities)
                                insertedPrograms += entities.size
                                _syncStatus.value = SyncStatus(
                                    isSyncing = true,
                                    message = "Loaded $insertedPrograms guide programs..."
                                )
                            }
                        }
                    )
                }
            }

            if (insertedPrograms == 0) {
                throw IOException("XMLTV guide returned 0 matching programs for '${playlist.name}'")
            }
            playlistDao.updateEpgSyncMeta(playlist.id, now)
            lastEpgFailureMs.remove(playlist.id)
            _epgRevision.value = _epgRevision.value + 1L
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    suspend fun refreshAll(allowLargeDrop: Boolean = false) = withContext(Dispatchers.IO) {
        val list = playlistDao.getAll()
        for (p in list) {
            if (p.enabled) {
                refreshPlaylistAndEpg(p.id, allowLargeDrop)
            }
        }
    }

    suspend fun refreshEpgAll() = withContext(Dispatchers.IO) {
        val list = playlistDao.getAll()
        for (p in list) {
            if (p.enabled && p.epgUrl.isNotBlank()) {
                refreshEpg(p.id)
            }
        }
        epgDao.pruneOlderThan(System.currentTimeMillis() - EpgRefreshPolicy.PRUNE_OLDER_THAN_MS)
    }

    suspend fun refreshIfStale(forceIgnoreBackoff: Boolean = false) = withContext(Dispatchers.IO) {
        val hours = preferencesRepository.settings.value.epgAutoRefreshHours
        if (hours <= 0) return@withContext
        if (_syncStatus.value.isSyncing) return@withContext
        if (!staleCheckMutex.tryLock()) return@withContext
        try {
            val now = System.currentTimeMillis()
            epgDao.pruneOlderThan(now - EpgRefreshPolicy.PRUNE_OLDER_THAN_MS)
            for (p in playlistDao.getAll()) {
                if (!p.enabled || p.epgUrl.isBlank()) continue
                val activeCount = epgDao.countActiveOrUpcomingForPlaylist(p.id, now)
                val maxEnd = epgDao.getMaxEndTimeForPlaylist(p.id, now)
                val reason = EpgRefreshPolicy.evaluate(
                    nowMs = now,
                    epgLastUpdatedMs = p.epgLastUpdatedMs,
                    autoRefreshHours = hours,
                    activeOrUpcomingProgramCount = activeCount,
                    maxProgramEndTimeMs = maxEnd
                )
                if (reason == EpgRefreshReason.NONE) continue
                val lastFail = lastEpgFailureMs[p.id] ?: 0L
                if (!forceIgnoreBackoff && (now - lastFail) < EpgRefreshPolicy.MIN_FAILURE_BACKOFF_MS) {
                    continue
                }
                val res = refreshEpg(p.id)
                if (res.isFailure) {
                    lastEpgFailureMs[p.id] = System.currentTimeMillis()
                }
            }
        } finally {
            staleCheckMutex.unlock()
        }
    }

    suspend fun clearEpgCache() = withContext(Dispatchers.IO) {
        epgDao.deleteAll()
        _epgRevision.value = _epgRevision.value + 1L
    }

    suspend fun getCurrentlyAiringPrograms(nowMs: Long): Map<String, EpgProgramEntity> =
        withContext(Dispatchers.IO) {
            val programs = epgDao.getCurrentlyAiringPrograms(nowMs)
            val result = LinkedHashMap<String, EpgProgramEntity>(programs.size)
            for (program in programs) {
                if (program.channelTvgId.isNotBlank() && program.channelTvgId !in result) {
                    result[program.channelTvgId] = program
                }
            }
            result
        }

    /**
     * Installs legal public HLS test streams + sample EPG programs so the user can
     * immediately experience the YouTube TV + TiviMate UI even before loading their own M3U.
     */
    suspend fun addSampleDemoPlaylist(): Result<Long> = withContext(Dispatchers.IO) {
        val demoM3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="demo.bbb" tvg-chno="101" tvg-name="Wave Showcase 4K" group-title="Featured Demo",Wave Showcase 4K
            https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8
            #EXTINF:-1 tvg-id="demo.bipbop" tvg-chno="102" tvg-name="Wave Tech Stream" group-title="Featured Demo",Wave Tech Stream
            https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8
            #EXTINF:-1 tvg-id="demo.tos" tvg-chno="103" tvg-name="Wave Cinema HD" group-title="Movies & Sci-Fi",Wave Cinema HD
            https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8
            #EXTINF:-1 tvg-id="demo.sintel" tvg-chno="104" tvg-name="Wave Animation" group-title="Movies & Sci-Fi",Wave Animation
            https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8
            #EXTINF:-1 tvg-id="demo.nasa" tvg-chno="105" tvg-name="NASA TV Public" group-title="Science & Docs",NASA TV Public
            https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8
            #EXTINF:-1 tvg-id="demo.nasa2" tvg-chno="106" tvg-name="NASA Media UHD" group-title="Science & Docs",NASA Media UHD
            https://ntv2.akamaized.net/hls/live/2013923/NASA-NTV2-HLS/master.m3u8
        """.trimIndent()

        val result = importRawM3u(
            name = "WaveTV Demo Streams",
            m3uBytes = demoM3u.toByteArray(Charsets.UTF_8)
        )
        val playlistId = result.getOrNull() ?: return@withContext result

        // Populate sample live EPG schedule across the next 8 hours
        val now = System.currentTimeMillis()
        val slotBase = com.wavetv.iptv.data.parser.EpgTimeUtils.floorToHalfHourMs(now) - 30 * 60_000L
        val shows = mapOf(
            "demo.bbb" to listOf(
                Triple("Big Buck Bunny: Director's Cut", "Comedy / Animation", "An oversized woodland creature confronts three mischievous bullies in vibrant HD."),
                Triple("Live Nature & Wildlife Panorama", "Documentary", "Ultra-crisp scenic landscapes and wildlife cinematography."),
                Triple("Evening Cinema Spotlight", "Featured", "Curated high-bitrate showcase presentation.")
            ),
            "demo.bipbop" to listOf(
                Triple("Broadcast Signal Lab", "Tech", "Multi-bitrate adaptive HLS engineering test feed with live timecodes."),
                Triple("Digital Video Calibration", "Tech", "Audio & frame-rate synchronization reference broadcast."),
                Triple("Late Night Telemetry", "Tech", "Continuous live stream resilience & ABR testing.")
            ),
            "demo.tos" to listOf(
                Triple("Tears of Steel (4K Remaster)", "Sci-Fi", "A group of warriors and scientists gather at Amsterdam's Oude Kerk to rescue Earth."),
                Triple("Sci-Fi VFX Breakdown", "Behind the Scenes", "Inside the open-movie visual effects pipeline."),
                Triple("Midnight Sci-Fi Feature", "Sci-Fi", "Full-length cyberpunk short feature.")
            ),
            "demo.sintel" to listOf(
                Triple("Sintel: The Dragon Quest", "Fantasy", "A lone wanderer embarks on a perilous journey across icy peaks to find a lost friend."),
                Triple("Animated Shorts Collection", "Animation", "Award-winning independent animated stories."),
                Triple("Nighttime Fantasy Hour", "Fantasy", "Epic orchestral score and fantasy worldbuilding.")
            ),
            "demo.nasa" to listOf(
                Triple("ISS Live Earth Views & Mission Updates", "Science", "Live operational coverage, station updates, and orbital views from NASA."),
                Triple("Spacewalk & Robotics Briefing", "Space", "Mission control briefing covering orbital maintenance."),
                Triple("Deep Space Horizon", "Documentary", "James Webb & Artemis mission highlights.")
            ),
            "demo.nasa2" to listOf(
                Triple("Artemis & Lunar Exploration", "Space", "High-definition telemetry and engineering broadcasts from NASA Media."),
                Triple("Planet Earth From Orbit", "Science", "Continuous ultra-crisp orbital imagery."),
                Triple("Hubble & Beyond", "Documentary", "Exploring nebulae and distant galaxies.")
            )
        )

        val epgEntities = ArrayList<EpgProgramEntity>()
        for ((tvgId, list) in shows) {
            var cursor = slotBase
            for (cycle in 0..3) {
                val item = list[cycle % list.size]
                val dur = if (cycle % 2 == 0) 60 * 60_000L else 90 * 60_000L
                epgEntities.add(
                    EpgProgramEntity(
                        playlistId = playlistId,
                        channelTvgId = tvgId,
                        title = item.first,
                        category = item.second,
                        description = item.third,
                        startTimeMs = cursor,
                        endTimeMs = cursor + dur
                    )
                )
                cursor += dur
            }
        }
        epgDao.insertAll(epgEntities)
        playlistDao.updateEpgSyncMeta(playlistId, now)
        _epgRevision.value = _epgRevision.value + 1L
        Result.success(playlistId)
    }

    suspend fun toggleFavorite(channel: ChannelEntity) = withContext(Dispatchers.IO) {
        channelDao.setFavorite(channel.id, !channel.isFavorite)
    }

    suspend fun setChannelHidden(channelId: Long, hidden: Boolean) = withContext(Dispatchers.IO) {
        channelDao.setHidden(channelId, hidden)
    }

    suspend fun hideGroup(groupTitle: String) = withContext(Dispatchers.IO) {
        hiddenGroupDao.hideByTitle(groupTitle)
    }

    suspend fun unhideGroup(groupTitle: String) = withContext(Dispatchers.IO) {
        hiddenGroupDao.unhideByTitle(groupTitle)
    }

    suspend fun markChannelWatched(channelId: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        channelDao.markWatched(channelId, now)
        preferencesRepository.recordChannelPlayed(channelId)
    }

    suspend fun getPlaylistUserAgent(playlistId: Long): String = withContext(Dispatchers.IO) {
        playlistDao.getById(playlistId)?.userAgent.orEmpty()
    }

    suspend fun getProgramsInWindow(
        channelTvgIds: List<String>,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<EpgProgramEntity> = withContext(Dispatchers.IO) {
        epgDao.getProgramsInWindow(channelTvgIds, windowStartMs, windowEndMs)
    }

    suspend fun searchChannels(query: String): List<ChannelEntity> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList() else channelDao.searchChannels(query.trim())
    }

    suspend fun searchPrograms(query: String): List<ProgramSearchResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList() else epgDao.searchPrograms(query.trim(), System.currentTimeMillis())
    }

    private fun currentCuratedCredentials(): StreamMirrorResolver.EffectiveStreamCredentials {
        val s = preferencesRepository.settings.value
        return StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = s.customStreamHost,
            customUsername = s.customStreamUsername,
            customPassword = s.customStreamPassword,
            buildHost = BuildConfig.DEFAULT_STREAM_HOST,
            buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
            buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
        )
    }

    private fun resolveStreamUrlForPlaylist(
        playlist: PlaylistEntity,
        rawUrl: String,
        creds: StreamMirrorResolver.EffectiveStreamCredentials = currentCuratedCredentials()
    ): String {
        if (playlist.localFilePath.isNotBlank() || !isCuratedDefaultPlaylistUrl(playlist.m3uUrl)) {
            return rawUrl
        }
        val effectiveHost = creds.host.trim()
        return if (creds.hasCredentials && effectiveHost.isNotBlank()) {
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = rawUrl,
                targetHost = effectiveHost,
                targetUsername = creds.username,
                targetPassword = creds.password
            )
        } else {
            StreamMirrorResolver.stripKnownMirrorCredentials(
                url = rawUrl,
                targetHost = effectiveHost.ifBlank { StreamMirrorResolver.PLACEHOLDER_CURATED_HOST }
            )
        }
    }

    fun getCuratedAccountSummary(): CuratedAccountSummary {
        val s = preferencesRepository.settings.value
        val effective = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = s.customStreamHost,
            customUsername = s.customStreamUsername,
            customPassword = s.customStreamPassword,
            buildHost = BuildConfig.DEFAULT_STREAM_HOST,
            buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
            buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
        )
        return CuratedAccountSummary(
            host = effective.host,
            username = effective.username,
            source = effective.source,
            hasCustomOverride = effective.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE,
            hasBuiltInOverride = BuildConfig.DEFAULT_STREAM_USERNAME.isNotBlank() &&
                BuildConfig.DEFAULT_STREAM_PASSWORD.isNotBlank()
        )
    }

    suspend fun verifyAndSaveCuratedStreamAccount(
        rawHost: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        fun failCurated(message: String, cause: Throwable? = null): Result<String> {
            _syncStatus.value = SyncStatus(isSyncing = false, message = "", error = message)
            return Result.failure(cause ?: IOException(message))
        }

        val cleanUser = username.trim()
        val cleanPass = password.trim()
        val cleanHost = StreamMirrorResolver.normalizeHostInput(rawHost)
        if (cleanHost.isEmpty() || cleanUser.isEmpty() || cleanPass.isEmpty()) {
            return@withContext failCurated(
                "Server host, username, and password are required",
                IllegalArgumentException("Server host, username, and password are required")
            )
        }
        _syncStatus.value = SyncStatus(
            isSyncing = true,
            message = "Verifying account '$cleanUser' on $cleanHost..."
        )

        val apiUrl = XtreamUrlBuilder.buildPlayerApiUrl("http://$cleanHost", cleanUser, cleanPass)
        val apiClient = httpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        val apiReq = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .build()

        var metaNote = ""
        try {
            apiClient.newCall(apiReq).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403 || resp.code == 404) {
                    return@withContext failCurated("Invalid server URL or credentials (HTTP ${resp.code})")
                }
                if (!resp.isSuccessful) {
                    return@withContext failCurated(
                        "Could not connect to '$cleanHost' — try another server host or check network"
                    )
                }
                val bodyText = resp.body?.string().orEmpty()
                val userInfo = runCatching { JSONObject(bodyText).optJSONObject("user_info") }.getOrNull()
                if (userInfo != null) {
                    if (userInfo.optInt("auth", 1) == 0) {
                        return@withContext failCurated("Invalid username or password on $cleanHost")
                    }
                    val status = userInfo.optString("status", "").trim()
                    if (status.isNotBlank() && !status.equals("Active", ignoreCase = true)) {
                        return@withContext failCurated("Account status on $cleanHost: $status")
                    }
                    val parts = ArrayList<String>(3)
                    if (status.isNotBlank()) parts.add(status)
                    val expSec = userInfo.optString("exp_date", "").trim().toLongOrNull() ?: 0L
                    if (expSec > 0L) {
                        val formattedExp = SimpleDateFormat("MMM d, yyyy", Locale.US)
                            .format(Date(expSec * 1000L))
                        parts.add("exp $formattedExp")
                    }
                    val maxConn = userInfo.optString("max_connections", "").trim()
                    if (maxConn.isNotBlank()) {
                        parts.add("max $maxConn conn")
                    }
                    if (parts.isNotEmpty()) {
                        metaNote = " (${parts.joinToString(" · ")})"
                    }
                }
            }
        } catch (e: UnknownHostException) {
            return@withContext failCurated("Server host '$cleanHost' could not be found — check spelling", e)
        } catch (e: IOException) {
            return@withContext failCurated(
                "Could not connect to '$cleanHost' — try another server host or check network",
                e
            )
        }

        preferencesRepository.setCustomStreamAccount(cleanHost, cleanUser, cleanPass)
        val msg = "Verified '$cleanUser' on $cleanHost$metaNote — syncing curated channels..."
        _syncStatus.value = SyncStatus(isSyncing = true, message = msg)
        Result.success(msg)
    }

    suspend fun updateCuratedStreamAccount(
        rawHost: String,
        username: String,
        password: String
    ): Result<String> {
        val verified = verifyAndSaveCuratedStreamAccount(rawHost, username, password)
        if (verified.isFailure) return verified
        val refreshRes = restoreDefaultPlaylist()
        return if (refreshRes.isSuccess) {
            Result.success(verified.getOrThrow())
        } else {
            Result.failure(refreshRes.exceptionOrNull() ?: IOException("Playlist sync failed"))
        }
    }

    fun clearCustomStreamAccountOnly() {
        preferencesRepository.clearCustomStreamAccount()
        _syncStatus.value = SyncStatus(
            isSyncing = true,
            message = "Cleared saved IPTV login — enter your username & password to stream."
        )
    }

    suspend fun clearCuratedStreamAccount(): Result<Unit> {
        clearCustomStreamAccountOnly()
        val res = restoreDefaultPlaylist()
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(res.exceptionOrNull() ?: IOException("Playlist refresh failed"))
    }

    private fun configuredAccountTag(): String {
        val hasStreamOverride = BuildConfig.DEFAULT_STREAM_USERNAME.isNotBlank()
        val hasNonDefaultMarket = !BuildConfig.DEFAULT_LOCAL_MARKET.equals("ALL", ignoreCase = true)
        return if (hasStreamOverride || hasNonDefaultMarket) {
            "${BuildConfig.DEFAULT_STREAM_HOST.trim()}|${BuildConfig.DEFAULT_STREAM_USERNAME.trim()}|${BuildConfig.DEFAULT_LOCAL_MARKET.trim()}"
        } else {
            ""
        }
    }

    suspend fun seedDefaultPlaylistIfNeeded() = withContext(Dispatchers.IO) {
        if (preferencesRepository.settings.value.hasSeededDefaultPlaylist) return@withContext
        if (playlistDao.getAll().isNotEmpty()) {
            preferencesRepository.markDefaultPlaylistSeeded()
            return@withContext
        }
        preferencesRepository.markDefaultPlaylistSeeded()
        val res = addPlaylist(
            name = DEFAULT_PLAYLIST_NAME,
            m3uUrl = DEFAULT_PLAYLIST_URL,
            epgUrl = DEFAULT_EPG_URL,
            userAgent = DEFAULT_USER_AGENT,
            epgOffsetMinutes = 0
        )
        val tag = configuredAccountTag()
        if (res.isSuccess && tag.isNotEmpty()) {
            preferencesRepository.markStreamAccountTagApplied(tag)
        }
        if (res.isSuccess) {
            // Fresh import already uses the current filter rules; avoid an immediate second download
            preferencesRepository.markFilterMigrationApplied(CURRENT_FILTER_MIGRATION_VERSION)
        }
    }

    fun resolveStreamUrlForRecording(rawUrl: String): String {
        val creds = currentCuratedCredentials()
        val effectiveHost = creds.host.trim()
        return if (creds.hasCredentials && effectiveHost.isNotBlank()) {
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = rawUrl,
                targetHost = effectiveHost,
                targetUsername = creds.username,
                targetPassword = creds.password
            )
        } else {
            StreamMirrorResolver.stripKnownMirrorCredentials(
                url = rawUrl,
                targetHost = effectiveHost.ifBlank { StreamMirrorResolver.PLACEHOLDER_CURATED_HOST }
            )
        }
    }

    suspend fun restoreDefaultPlaylist(allowLargeDrop: Boolean = false): Result<Long> = withContext(Dispatchers.IO) {
        val existing = playlistDao.getAll().firstOrNull {
            it.localFilePath.isBlank() && isCuratedDefaultPlaylistUrl(it.m3uUrl)
        }
        if (existing != null) {
            val migrated = if (existing.m3uUrl != DEFAULT_PLAYLIST_URL) {
                existing.copy(
                    m3uUrl = DEFAULT_PLAYLIST_URL,
                    epgUrl = existing.epgUrl.ifBlank { DEFAULT_EPG_URL },
                    enabled = true
                ).also { playlistDao.update(it) }
            } else {
                existing
            }
            val res = refreshPlaylistAndEpg(migrated.id, allowLargeDrop = allowLargeDrop)
            if (res.isSuccess) {
                val tag = configuredAccountTag()
                if (tag.isNotEmpty()) {
                    preferencesRepository.markStreamAccountTagApplied(tag)
                }
            }
            return@withContext if (res.isSuccess) Result.success(migrated.id)
            else Result.failure(res.exceptionOrNull() ?: IOException("Refresh failed"))
        }
        preferencesRepository.markDefaultPlaylistSeeded()
        val res = addPlaylist(
            name = DEFAULT_PLAYLIST_NAME,
            m3uUrl = DEFAULT_PLAYLIST_URL,
            epgUrl = DEFAULT_EPG_URL,
            userAgent = DEFAULT_USER_AGENT,
            epgOffsetMinutes = 0
        )
        val tag = configuredAccountTag()
        if (res.isSuccess && tag.isNotEmpty()) {
            preferencesRepository.markStreamAccountTagApplied(tag)
        }
        if (res.isSuccess) {
            // Fresh import already uses the current filter rules; avoid an immediate second download
            preferencesRepository.markFilterMigrationApplied(CURRENT_FILTER_MIGRATION_VERSION)
        }
        res
    }

    suspend fun applyFilterUpgradeIfNeeded() = withContext(Dispatchers.IO) {
        val prevVersion = preferencesRepository.settings.value.appliedFilterMigrationVersion
        val desiredTag = configuredAccountTag()
        val needsFilterMigration = prevVersion < CURRENT_FILTER_MIGRATION_VERSION
        val needsAccountMigration =
            desiredTag.isNotEmpty() && preferencesRepository.settings.value.appliedStreamAccountTag != desiredTag

        val allPlaylists = playlistDao.getAll()
        var needsUrlMigration = false
        for (pl in allPlaylists) {
            if (pl.localFilePath.isBlank() && pl.m3uUrl in LEGACY_DEFAULT_PLAYLIST_URLS) {
                playlistDao.update(
                    pl.copy(
                        m3uUrl = DEFAULT_PLAYLIST_URL,
                        epgUrl = pl.epgUrl.ifBlank { DEFAULT_EPG_URL },
                        enabled = true
                    )
                )
                needsUrlMigration = true
            }
        }

        if (!needsFilterMigration && !needsAccountMigration && !needsUrlMigration) {
            return@withContext
        }
        if (needsFilterMigration && prevVersion < 1) {
            preferencesRepository.setUsSanDiegoFilterEnabled(true)
        }

        val currentPlaylists = if (needsUrlMigration) playlistDao.getAll() else allPlaylists
        val existing = currentPlaylists.firstOrNull {
            it.localFilePath.isBlank() && isCuratedDefaultPlaylistUrl(it.m3uUrl)
        }
        var succeeded = false
        if (existing != null && (needsAccountMigration || needsFilterMigration || needsUrlMigration || preferencesRepository.settings.value.usSanDiegoFilterEnabled)) {
            val res = refreshPlaylistAndEpg(existing.id, allowLargeDrop = needsFilterMigration || needsUrlMigration)
            if (res.isSuccess) {
                succeeded = true
                if (needsAccountMigration) {
                    preferencesRepository.markStreamAccountTagApplied(desiredTag)
                }
            }
        } else if (existing == null && currentPlaylists.isEmpty() && (needsFilterMigration || needsAccountMigration) && currentCuratedCredentials().hasCredentials) {
            val res = restoreDefaultPlaylist(allowLargeDrop = false)
            if (res.isSuccess) {
                succeeded = true
                if (needsAccountMigration) {
                    preferencesRepository.markStreamAccountTagApplied(desiredTag)
                }
            }
        } else if (existing == null) {
            succeeded = true
        }

        if (needsFilterMigration && succeeded) {
            preferencesRepository.markFilterMigrationApplied(CURRENT_FILTER_MIGRATION_VERSION)
        }
    }

    fun clearSyncError() {
        _syncStatus.value = _syncStatus.value.copy(error = null)
    }

    companion object {
        const val DEFAULT_PLAYLIST_NAME = "My Live TV"
        const val DEFAULT_PLAYLIST_URL =
            "https://raw.githubusercontent.com/Mrnapoleon/wavetv/main/playlists/curated.m3u"
        val LEGACY_DEFAULT_PLAYLIST_URLS: Set<String> = emptySet()
        const val DEFAULT_EPG_URL =
            "https://github.com/ferteque/Curated-M3U-Repository/raw/refs/heads/main/epg6.xml.gz"
        const val DEFAULT_USER_AGENT = "VLC/3.0.18 LibVLC/3.0.18"
        const val CURRENT_FILTER_MIGRATION_VERSION = 9
        private const val MIN_CURATED_CHANNEL_COUNT = 50
        private const val MIN_COUNT_FOR_DROP_GUARD = 50
        private const val MIN_KEEP_RATIO = 0.4

        fun isCuratedDefaultPlaylistUrl(url: String): Boolean {
            val trimmed = url.trim()
            return trimmed == DEFAULT_PLAYLIST_URL || trimmed in LEGACY_DEFAULT_PLAYLIST_URLS
        }

        internal fun isDisabledOrErrorStub(entries: List<ParsedM3uChannel>): Boolean {
            if (entries.isEmpty()) return true
            if (entries.size >= MIN_CURATED_CHANNEL_COUNT) return false
            return entries.any { entry ->
                val hay = "${entry.name} ${entry.groupTitle}".lowercase(Locale.US)
                "playlist disabled" in hay ||
                    "open a ticket" in hay ||
                    "account disabled" in hay ||
                    "account expired" in hay
            }
        }

        internal fun validateChannelCount(
            newCount: Int,
            previousCount: Int,
            allowLargeDrop: Boolean,
            isCuratedDefault: Boolean
        ) {
            if (newCount == 0) {
                throw IOException("Playlist returned 0 channels — kept your existing lineup")
            }
            if (isCuratedDefault && newCount < MIN_CURATED_CHANNEL_COUNT) {
                throw IOException(
                    "Curated playlist returned only $newCount valid channels — kept your existing lineup"
                )
            }
            if (previousCount >= MIN_COUNT_FOR_DROP_GUARD && newCount < MIN_COUNT_FOR_DROP_GUARD) {
                throw IOException(
                    "Playlist returned only $newCount channels (was $previousCount) — kept your existing lineup"
                )
            }
            if (!allowLargeDrop && previousCount >= MIN_COUNT_FOR_DROP_GUARD &&
                newCount < previousCount * MIN_KEEP_RATIO
            ) {
                throw IOException(
                    "Playlist returned only $newCount channels (was $previousCount) — kept your existing lineup"
                )
            }
        }
    }
}
