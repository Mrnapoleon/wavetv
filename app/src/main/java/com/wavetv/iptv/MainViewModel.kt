package com.wavetv.iptv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wavetv.iptv.data.local.AppSettings
import com.wavetv.iptv.data.local.BufferProfile
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.EpgProgramEntity
import com.wavetv.iptv.data.local.GroupCount
import com.wavetv.iptv.data.local.HiddenGroupEntity
import com.wavetv.iptv.data.local.PlaylistEntity
import com.wavetv.iptv.data.local.PreferencesRepository
import com.wavetv.iptv.data.local.ProgramSearchResult
import com.wavetv.iptv.data.local.RecordingEntity
import com.wavetv.iptv.data.local.VideoResizeMode
import com.wavetv.iptv.data.parser.EpgTimeUtils
import com.wavetv.iptv.data.repository.IptvRepository
import com.wavetv.iptv.data.repository.SyncStatus
import com.wavetv.iptv.drive.DriveAccountState
import com.wavetv.iptv.drive.DriveAuthRepository
import com.wavetv.iptv.drive.DriveRecordingItem
import com.wavetv.iptv.drive.GoogleDriveClient
import com.wavetv.iptv.dvr.ActiveRecordingStatus
import com.wavetv.iptv.dvr.DvrManager
import com.wavetv.iptv.network.StreamMirrorResolver
import com.wavetv.iptv.player.PlayerController
import com.wavetv.iptv.player.PlayerUiState
import com.wavetv.iptv.sports.FixtureStatus
import com.wavetv.iptv.sports.SportsChannelMatcher
import com.wavetv.iptv.sports.SportsFixture
import com.wavetv.iptv.sports.SportsLeague
import com.wavetv.iptv.sports.SportsScheduleRepository
import com.wavetv.iptv.update.OtaManifest
import com.wavetv.iptv.update.OtaUpdateManager
import com.wavetv.iptv.update.OtaUpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppTab(val label: String) {
    HOME("Home"),
    SPORTS("Sports"),
    LIVE("Live"),
    LIBRARY("Library")
}

enum class AppRoute {
    HOME,
    SPORTS,
    LIVE,
    LIBRARY,
    SEARCH,
    SETTINGS,
    QR_SETUP,
    FULLSCREEN
}

data class NowNextProgram(
    val now: EpgProgramEntity? = null,
    val next: EpgProgramEntity? = null
)

data class SearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val channels: List<ChannelEntity> = emptyList(),
    val programs: List<ProgramSearchResult> = emptyList()
)

class MainViewModel(
    val repository: IptvRepository,
    val preferences: PreferencesRepository,
    val watchHistory: com.wavetv.iptv.data.local.WatchHistoryRepository,
    val playerController: PlayerController,
    val driveAuthRepository: DriveAuthRepository,
    val googleDriveClient: GoogleDriveClient,
    val dvrManager: DvrManager,
    val sportsScheduleRepository: SportsScheduleRepository,
    val otaUpdateManager: OtaUpdateManager
) : ViewModel() {

    private val _currentRoute = MutableStateFlow(AppRoute.HOME)
    val currentRoute: StateFlow<AppRoute> = _currentRoute.asStateFlow()

    private val _backgroundRoute = MutableStateFlow(AppRoute.HOME)
    val backgroundRoute: StateFlow<AppRoute> = _backgroundRoute.asStateFlow()

    private var returnRouteBeforeFullscreen: AppRoute
        get() = _backgroundRoute.value
        set(value) {
            if (value != AppRoute.FULLSCREEN) {
                _backgroundRoute.value = value
            }
        }
    private var routeBeforeQrSetup: AppRoute = AppRoute.SETTINGS
    private var isTvDevice: Boolean = true

    fun setIsTvDevice(isTv: Boolean) {
        isTvDevice = isTv
        if (!isTv) {
            previewDebounceJob?.cancel()
        }
    }

    private val _nowMs = MutableStateFlow(System.currentTimeMillis())
    val nowMs: StateFlow<Long> = _nowMs.asStateFlow()

    private val _epgWindowStartMs = MutableStateFlow(
        EpgTimeUtils.floorToHalfHourMs(System.currentTimeMillis())
    )
    val epgWindowStartMs: StateFlow<Long> = _epgWindowStartMs.asStateFlow()

    private val _selectedGuideGroup = MutableStateFlow("All")
    val selectedGuideGroup: StateFlow<String> = _selectedGuideGroup.asStateFlow()

    private val _focusedGuideChannel = MutableStateFlow<ChannelEntity?>(null)
    val focusedGuideChannel: StateFlow<ChannelEntity?> = _focusedGuideChannel.asStateFlow()

    private val _programsByTvgId = MutableStateFlow<Map<String, List<EpgProgramEntity>>>(emptyMap())
    val programsByTvgId: StateFlow<Map<String, List<EpgProgramEntity>>> = _programsByTvgId.asStateFlow()

    private val _nowNextByTvgId = MutableStateFlow<Map<String, NowNextProgram>>(emptyMap())
    val nowNextByTvgId: StateFlow<Map<String, NowNextProgram>> = _nowNextByTvgId.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    val settings: StateFlow<AppSettings> = preferences.settings
    val syncStatus: StateFlow<SyncStatus> = repository.syncStatus
    val playerState: StateFlow<PlayerUiState> = playerController.uiState
    val driveState: StateFlow<DriveAccountState> = combine(
        driveAuthRepository.state,
        preferences.settings
    ) { authState, appSettings ->
        val localUrl = appSettings.localDvrServerUrl.trim()
        if (localUrl.isNotBlank()) {
            val hostLabel = localUrl.removePrefix("http://").removePrefix("https://").trimEnd('/')
            authState.copy(
                isConnected = true,
                accountEmail = "Home Server DVR ($hostLabel)",
                folderName = "Recordings/WaveTV",
                hasTvDeviceClient = false
            )
        } else {
            authState
        }
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        run {
            val localUrl = preferences.settings.value.localDvrServerUrl.trim()
            if (localUrl.isNotBlank()) {
                val hostLabel = localUrl.removePrefix("http://").removePrefix("https://").trimEnd('/')
                driveAuthRepository.state.value.copy(
                    isConnected = true,
                    accountEmail = "Home Server DVR ($hostLabel)",
                    folderName = "Recordings/WaveTV",
                    hasTvDeviceClient = false
                )
            } else {
                driveAuthRepository.state.value
            }
        }
    )
    val activeRecording: StateFlow<ActiveRecordingStatus?> = dvrManager.activeRecording
    val driveRecordings: StateFlow<List<DriveRecordingItem>> = dvrManager.driveRecordings
    val isLoadingDriveRecordings: StateFlow<Boolean> = dvrManager.isLoadingDriveRecordings
    val dvrMessage: StateFlow<String?> = dvrManager.dvrMessage
    val otaState: StateFlow<OtaUpdateState> = otaUpdateManager.state

    private val _showAccountRequiredPrompt = MutableStateFlow(false)
    val showAccountRequiredPrompt: StateFlow<Boolean> = _showAccountRequiredPrompt.asStateFlow()

    private val _openRecordingsTrigger = MutableStateFlow(0)
    val openRecordingsTrigger: StateFlow<Int> = _openRecordingsTrigger.asStateFlow()

    val scheduledRecordings: StateFlow<List<RecordingEntity>> = dvrManager.scheduledRecordings
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val playlists: StateFlow<List<PlaylistEntity>> = repository.playlists
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val needsCuratedAccountLogin: StateFlow<Boolean> = combine(
        playlists,
        settings
    ) { list, appSettings ->
        val hasCurated = list.any {
            it.localFilePath.isBlank() && IptvRepository.isCuratedDefaultPlaylistUrl(it.m3uUrl)
        }
        val effective = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = appSettings.customStreamHost,
            customUsername = appSettings.customStreamUsername,
            customPassword = appSettings.customStreamPassword,
            buildHost = BuildConfig.DEFAULT_STREAM_HOST,
            buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
            buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
        )
        hasCurated && !effective.hasCredentials
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val visibleChannels: StateFlow<List<ChannelEntity>> = repository.visibleChannels
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favoriteChannels: StateFlow<List<ChannelEntity>> = repository.favoriteChannels
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val recentChannels: StateFlow<List<ChannelEntity>> = repository.recentChannels
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val visibleGroups: StateFlow<List<GroupCount>> = repository.visibleGroups
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allGroups: StateFlow<List<GroupCount>> = repository.allGroups
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val hiddenGroups: StateFlow<List<HiddenGroupEntity>> = repository.hiddenGroups
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val hiddenChannels: StateFlow<List<ChannelEntity>> = repository.hiddenChannels
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val totalChannelCount: StateFlow<Int> = repository.totalChannelCount
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val totalProgramCount: StateFlow<Int> = repository.totalProgramCount
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val filteredGuideChannels: StateFlow<List<ChannelEntity>> = combine(
        visibleChannels,
        favoriteChannels,
        recentChannels,
        _selectedGuideGroup
    ) { all, favs, recents, group ->
        when (group) {
            "All" -> all
            "Favorites" -> favs
            "Recent", "Recents" -> recents
            else -> all.filter { it.groupTitle == group }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var previewDebounceJob: Job? = null
    private var searchJob: Job? = null
    private var isStartingRecordingWithRelay = false
    private val playlistUaCache = HashMap<Long, String>()

    private var userHasChosenGroup = false
    private val _guideViewportRange = MutableStateFlow(0..79)
    private val epgCache = LinkedHashMap<String, List<EpgProgramEntity>>(450, 0.75f, true)
    private var cachedWindowStartMs = -1L
    private var cachedProgramCount = -1
    private var cachedEpgRevision = -1L

    init {
        // Periodic 30-second clock tick for live clock, EPG bars, and time boundary roll-forward
        viewModelScope.launch {
            while (true) {
                delay(30_000L)
                val now = System.currentTimeMillis()
                _nowMs.value = now
                val floored = EpgTimeUtils.floorToHalfHourMs(now)
                if (_epgWindowStartMs.value < floored - 30 * 60_000L) {
                    _epgWindowStartMs.value = floored
                }
            }
        }

        // Refresh playlists user-agent cache whenever playlists change
        viewModelScope.launch {
            playlists.collect { list ->
                playlistUaCache.clear()
                list.forEach { playlistUaCache[it.id] = it.userAgent }
            }
        }

        // Default very large playlists (>1000 channels) to the first real channel group until user picks otherwise,
        // and fall back cleanly to "All" if a selected group no longer exists.
        viewModelScope.launch {
            combine(visibleChannels, visibleGroups) { channels, groups ->
                channels.size to groups
            }.collect { (totalSize, groups) ->
                val cur = _selectedGuideGroup.value
                if (totalSize > 1000 && !userHasChosenGroup && cur == "All") {
                    val firstReal = groups.firstOrNull { it.count >= 5 }?.groupTitle
                        ?: groups.firstOrNull()?.groupTitle
                    if (!firstReal.isNullOrBlank()) {
                        _selectedGuideGroup.value = firstReal
                    }
                } else if (groups.isNotEmpty() &&
                    cur !in setOf("All", "Favorites", "Recent", "Recents") &&
                    groups.none { it.groupTitle == cur }
                ) {
                    _selectedGuideGroup.value = "All"
                }
            }
        }

        // Demand-loaded viewport + active Home/Fullscreen EPG loader (safe for 20k+ channels on Fire TV)
        viewModelScope.launch {
            val activeHomeFlow = combine(
                visibleChannels,
                recentChannels,
                favoriteChannels,
                visibleGroups
            ) { all, recents, favs, groups ->
                val ids = LinkedHashSet<String>(160)
                recents.take(15).forEach { if (it.tvgId.isNotBlank()) ids.add(it.tvgId) }
                favs.take(15).forEach { if (it.tvgId.isNotBlank()) ids.add(it.tvgId) }
                val topGroupTitles = groups.take(6).map { it.groupTitle }.toSet()
                val perGroupCount = HashMap<String, Int>(6)
                for (ch in all) {
                    if (ch.groupTitle in topGroupTitles) {
                        val c = perGroupCount[ch.groupTitle] ?: 0
                        if (c < 15) {
                            perGroupCount[ch.groupTitle] = c + 1
                            if (ch.tvgId.isNotBlank()) ids.add(ch.tvgId)
                        }
                    }
                    if (perGroupCount.size == topGroupTitles.size && perGroupCount.values.all { it >= 15 }) {
                        break
                    }
                }
                if (ids.isEmpty()) {
                    all.take(15).forEach { if (it.tvgId.isNotBlank()) ids.add(it.tvgId) }
                }
                ids
            }

            val guideSliceFlow = combine(
                filteredGuideChannels,
                _guideViewportRange
            ) { guideList, range ->
                if (guideList.isEmpty()) {
                    emptySet()
                } else {
                    val from = range.first.coerceIn(0, guideList.size)
                    val to = (range.last + 1).coerceIn(from, guideList.size)
                    val ids = LinkedHashSet<String>(to - from + 2)
                    for (i in from until to) {
                        val tid = guideList[i].tvgId
                        if (tid.isNotBlank()) ids.add(tid)
                    }
                    ids
                }
            }

            val playerTvgFlow = playerState
                .map { it.currentChannel?.tvgId.orEmpty() to it.previousChannel?.tvgId.orEmpty() }
                .distinctUntilChanged()

            val activeIdsFlow = combine(
                activeHomeFlow,
                guideSliceFlow,
                playerTvgFlow
            ) { homeIds, guideIds, (curTvg, prevTvg) ->
                val combined = LinkedHashSet<String>(homeIds.size + guideIds.size + 4)
                combined.addAll(homeIds)
                combined.addAll(guideIds)
                if (curTvg.isNotBlank()) combined.add(curTvg)
                if (prevTvg.isNotBlank()) combined.add(prevTvg)
                combined
            }.distinctUntilChanged()

            combine(
                activeIdsFlow,
                _epgWindowStartMs,
                totalProgramCount,
                _nowMs,
                repository.epgRevision
            ) { activeIds, windowStart, progCount, now, epgRevision ->
                EpgFetchRequest(activeIds, windowStart, progCount, now, epgRevision)
            }.collect { req ->
                if (req.activeIds.isEmpty()) {
                    if (epgCache.isNotEmpty() || _programsByTvgId.value.isNotEmpty()) {
                        epgCache.clear()
                        _programsByTvgId.value = emptyMap()
                        _nowNextByTvgId.value = emptyMap()
                    }
                    return@collect
                }

                var cacheModified = false
                if (req.windowStart != cachedWindowStartMs ||
                    req.progCount != cachedProgramCount ||
                    req.epgRevision != cachedEpgRevision
                ) {
                    epgCache.clear()
                    cachedWindowStartMs = req.windowStart
                    cachedProgramCount = req.progCount
                    cachedEpgRevision = req.epgRevision
                    cacheModified = true
                }

                val missing = req.activeIds.filter { it !in epgCache }
                if (missing.isNotEmpty()) {
                    val queryStart = minOf(req.windowStart, req.now - 30 * 60_000L)
                    val queryEnd = maxOf(req.windowStart + EPG_WINDOW_HOURS * 3600_000L, req.now + 4 * 3600_000L)
                    val fetched = repository.getProgramsInWindow(missing, queryStart, queryEnd)
                    val grouped = fetched.groupBy { it.channelTvgId }
                    for (id in missing) {
                        epgCache[id] = grouped[id].orEmpty()
                    }
                    // Keep cache bounded under 400 channel keys for low-RAM Fire TV devices
                    while (epgCache.size > 400) {
                        val oldestKey = epgCache.entries.iterator().next().key
                        epgCache.remove(oldestKey)
                    }
                    cacheModified = true
                } else {
                    // Touch accessed IDs in LRU map
                    for (id in req.activeIds) {
                        epgCache[id]
                    }
                }

                if (cacheModified) {
                    _programsByTvgId.value = HashMap(epgCache)
                }
                val snapshotEntries = epgCache.entries.map { it.key to it.value }
                val nowNextMap = withContext(Dispatchers.Default) {
                    val map = HashMap<String, NowNextProgram>(snapshotEntries.size)
                    for ((tvgId, list) in snapshotEntries) {
                        if (list.isEmpty()) continue
                        val current = list.firstOrNull { it.startTimeMs <= req.now && it.endTimeMs > req.now }
                        val next = list.firstOrNull { it.startTimeMs >= (current?.endTimeMs ?: req.now) }
                        if (current != null || next != null) {
                            map[tvgId] = NowNextProgram(now = current, next = next)
                        }
                    }
                    map
                }
                _nowNextByTvgId.value = nowNextMap
            }
        }

        // Ensure focused guide channel always defaults cleanly
        viewModelScope.launch {
            filteredGuideChannels.collect { list ->
                val cur = _focusedGuideChannel.value
                if (list.isNotEmpty() && (cur == null || list.none { it.id == cur.id })) {
                    _focusedGuideChannel.value = list.first()
                } else if (list.isEmpty()) {
                    _focusedGuideChannel.value = null
                }
            }
        }

        // Auto-import preconfigured playlist + EPG on first launch, migrate filter if upgrading, then check stale EPG
        viewModelScope.launch {
            dvrManager.reconcileStaleRecordings()
            dvrManager.checkDueScheduledRecordings()
            repository.seedDefaultPlaylistIfNeeded()
            repository.applyFilterUpgradeIfNeeded()
            repository.refreshIfStale(forceIgnoreBackoff = true)
        }

        // Fetch live & upcoming sports schedule (NFL, NBA, F1, EPL, UCL, NCAAF, NHL, MLB)
        viewModelScope.launch {
            sportsScheduleRepository.refresh()
            while (true) {
                delay(180_000L)
                sportsScheduleRepository.refresh(force = false)
            }
        }

        // Periodic resident freshness check so long-running Fire TV sessions never go stale
        viewModelScope.launch {
            while (true) {
                delay(com.wavetv.iptv.data.repository.EpgRefreshPolicy.PERIODIC_CHECK_INTERVAL_MS)
                repository.refreshIfStale()
            }
        }

        // Silent startup OTA check (after initial playback/sync settles)
        viewModelScope.launch {
            otaUpdateManager.cleanupStaleApks()
            delay(4_000L)
            otaUpdateManager.checkForUpdates(silent = true)
        }

        // Auto-switch direct playback to Home DVR live relay if a recording starts (e.g. scheduled/web) on the watched channel
        viewModelScope.launch {
            activeRecording.collect { active ->
                if (active == null || !active.supportsLiveRelay || active.isFinalizing || isStartingRecordingWithRelay) {
                    return@collect
                }
                if (!dvrManager.isLocalDvrEnabled()) return@collect
                val state = playerState.value
                val playingCh = state.currentChannel ?: return@collect
                if (!state.isDvrPlayback &&
                    state.liveRelayRecordingId == null &&
                    (state.isPlaying || state.isBuffering || state.retryAttempt > 0 || state.isTimeshiftActive || state.isTerminalError) &&
                    active.matchesChannel(playingCh)
                ) {
                    val playable = resolvePlayableChannel(playingCh) ?: playingCh
                    playerController.pauseUpstreamForRelayHandoff(playable)
                    delay(200L)
                    val stillCurrent = playerState.value.currentChannel?.id == playable.id &&
                        !playerState.value.isDvrPlayback &&
                        activeRecording.value?.recordingId == active.recordingId
                    if (stillCurrent) {
                        val ua = playlistUaCache[playable.playlistId].orEmpty()
                        playerController.playChannel(
                            channel = playable,
                            playlistUserAgent = ua,
                            recordAsPrevious = false,
                            liveStreamUrlOverride = dvrManager.buildLocalLiveUrl(active.recordingId),
                            liveRelayRecordingId = active.recordingId
                        )
                        dvrManager.postMessage("Switched playback to Home DVR live relay")
                    }
                }
            }
        }
    }

    private data class EpgFetchRequest(
        val activeIds: Set<String>,
        val windowStart: Long,
        val progCount: Int,
        val now: Long,
        val epgRevision: Long
    )

    fun navigateTo(route: AppRoute) {
        if (route == AppRoute.QR_SETUP &&
            _currentRoute.value != AppRoute.QR_SETUP &&
            _currentRoute.value != AppRoute.FULLSCREEN
        ) {
            routeBeforeQrSetup = _currentRoute.value
        }
        if (route != AppRoute.FULLSCREEN) {
            returnRouteBeforeFullscreen = route
            if (playerState.value.isDvrPlayback) {
                flushActiveWatchSession()
                playerController.stopPlayback(clearChannel = true)
            }
        }
        _currentRoute.value = route
        if (route == AppRoute.SETTINGS) {
            // Keep any live stream running in the background so opening Settings mid-game never loses it
            previewDebounceJob?.cancel()
        } else if (route == AppRoute.QR_SETUP) {
            previewDebounceJob?.cancel()
            flushActiveWatchSession()
            playerController.stopPlayback(clearChannel = true)
        } else if (route == AppRoute.LIVE) {
            if (!playerState.value.hasActiveLiveStream) {
                val target = _focusedGuideChannel.value ?: filteredGuideChannels.value.firstOrNull()
                if (target != null && settings.value.guideLivePreviewEnabled) {
                    schedulePreview(target)
                }
            }
        } else if (route == AppRoute.HOME) {
            if (!playerState.value.hasActiveLiveStream) {
                val hero = playerState.value.currentChannel
                    ?: recentChannels.value.firstOrNull()
                    ?: favoriteChannels.value.firstOrNull()
                    ?: visibleChannels.value.firstOrNull()
                if (hero != null && settings.value.guideLivePreviewEnabled) {
                    schedulePreview(hero)
                } else {
                    previewDebounceJob?.cancel()
                }
            }
        }
    }

    fun navigateBackFromQr() {
        navigateTo(routeBeforeQrSetup)
    }

    fun selectTab(tab: AppTab) {
        when (tab) {
            AppTab.HOME -> navigateTo(AppRoute.HOME)
            AppTab.SPORTS -> navigateTo(AppRoute.SPORTS)
            AppTab.LIVE -> navigateTo(AppRoute.LIVE)
            AppTab.LIBRARY -> navigateTo(AppRoute.LIBRARY)
        }
    }

    fun dismissAccountRequiredPrompt() {
        _showAccountRequiredPrompt.value = false
    }

    private fun findMatchingActiveLocalRecording(channel: ChannelEntity): ActiveRecordingStatus? {
        if (!dvrManager.isLocalDvrEnabled()) return null
        val active = activeRecording.value ?: return null
        if (!active.supportsLiveRelay || active.isFinalizing) return null
        return active.takeIf { it.matchesChannel(channel) }
    }

    private fun resolvePlayableChannel(channel: ChannelEntity): ChannelEntity? {
        if (!StreamMirrorResolver.isMissingCredentialsUrl(channel.streamUrl)) {
            return channel
        }
        val s = settings.value
        val creds = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = s.customStreamHost,
            customUsername = s.customStreamUsername,
            customPassword = s.customStreamPassword,
            buildHost = BuildConfig.DEFAULT_STREAM_HOST,
            buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
            buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
        )
        if (!creds.hasCredentials) {
            return null
        }
        val rewritten = StreamMirrorResolver.rewriteKnownMirrorCredentials(
            url = channel.streamUrl,
            targetHost = creds.host.ifBlank { StreamMirrorResolver.DEFAULT_CURATED_HOST },
            targetUsername = creds.username,
            targetPassword = creds.password
        )
        return channel.copy(streamUrl = rewritten)
    }

    fun checkForUpdatesManual() {
        viewModelScope.launch {
            otaUpdateManager.checkForUpdates(silent = false)
        }
    }

    fun downloadOtaUpdate(manifest: OtaManifest) {
        otaUpdateManager.downloadUpdate(manifest)
    }

    fun cancelOtaDownload() {
        otaUpdateManager.cancelDownload()
    }

    fun dismissOtaPrompt() {
        otaUpdateManager.dismissPrompt()
    }

    fun stopPlaybackForOtaInstall() {
        previewDebounceJob?.cancel()
        flushActiveWatchSession()
        playerController.stopPlayback(clearChannel = true)
    }

    fun openFullscreenChannel(channel: ChannelEntity) {
        val playable = resolvePlayableChannel(channel)
        if (playable == null) {
            _showAccountRequiredPrompt.value = true
            return
        }
        previewDebounceJob?.cancel()
        if (_currentRoute.value != AppRoute.FULLSCREEN) {
            returnRouteBeforeFullscreen = _currentRoute.value
        }
        _focusedGuideChannel.value = playable
        _currentRoute.value = AppRoute.FULLSCREEN

        val nowMs = System.currentTimeMillis()
        if (activeWatchChannelId != null && activeWatchChannelId != playable.id) {
            flushActiveWatchSession(nowMs)
        }
        if (activeWatchChannelId != playable.id) {
            val liveProgram = playable.tvgId.takeIf { it.isNotBlank() }?.let { tvg ->
                nowNextByTvgId.value[tvg]?.now
                    ?: _topPicks.value.firstOrNull { it.channel.id == playable.id }?.program
            }
            val startedEvent = watchHistory.recordWatchStart(
                channel = playable,
                programTitle = liveProgram?.title.orEmpty(),
                programCategory = liveProgram?.category.orEmpty(),
                startedAtMs = nowMs
            )
            activeWatchChannelId = startedEvent.channelId
            activeWatchStartMs = startedEvent.startedAtMs
            _hasActiveWatchSession.value = true
        }

        val matchingRelay = findMatchingActiveLocalRecording(playable)
        val currentPlaying = playerState.value.currentChannel
        val alreadyPlayingExpected = currentPlaying?.id == playable.id &&
            (playerState.value.isPlaying || playerState.value.isBuffering || playerState.value.isTimeshiftActive) &&
            playerState.value.liveRelayRecordingId == matchingRelay?.recordingId
        if (!alreadyPlayingExpected) {
            if (matchingRelay == null && activeRecording.value != null && StreamMirrorResolver.isKnownMirrorUrl(playable.streamUrl)) {
                dvrManager.postMessage("Heads up: Watching live TV while recording may interrupt 1-connection accounts")
            }
            val ua = playlistUaCache[playable.playlistId].orEmpty()
            playerController.playChannel(
                channel = playable,
                playlistUserAgent = ua,
                recordAsPrevious = true,
                liveStreamUrlOverride = matchingRelay?.let { dvrManager.buildLocalLiveUrl(it.recordingId) },
                liveRelayRecordingId = matchingRelay?.recordingId
            )
        }
        viewModelScope.launch {
            repository.markChannelWatched(playable.id)
        }
    }

    fun openChannelById(channelId: Long) {
        val found = visibleChannels.value.firstOrNull { it.id == channelId } ?: return
        openFullscreenChannel(found)
    }

    fun exitFullscreen() {
        val target = if (returnRouteBeforeFullscreen == AppRoute.FULLSCREEN) {
            AppRoute.LIVE
        } else {
            returnRouteBeforeFullscreen
        }
        if (playerState.value.isDvrPlayback || target == AppRoute.SETTINGS || target == AppRoute.QR_SETUP) {
            flushActiveWatchSession()
            playerController.stopPlayback(clearChannel = true)
        }
        _currentRoute.value = target
    }

    fun resumeFullscreen() {
        val channel = playerState.value.currentChannel ?: return
        previewDebounceJob?.cancel()
        if (_currentRoute.value != AppRoute.FULLSCREEN) {
            returnRouteBeforeFullscreen = _currentRoute.value
        }
        _currentRoute.value = AppRoute.FULLSCREEN
        if (!playerState.value.hasActiveLiveStream && !playerState.value.isDvrPlayback) {
            val matchingRelay = findMatchingActiveLocalRecording(channel)
            val ua = playlistUaCache[channel.playlistId].orEmpty()
            playerController.playChannel(
                channel = channel,
                playlistUserAgent = ua,
                recordAsPrevious = false,
                liveStreamUrlOverride = matchingRelay?.let { dvrManager.buildLocalLiveUrl(it.recordingId) },
                liveRelayRecordingId = matchingRelay?.recordingId
            )
        }
    }

    fun stopBackgroundStream() {
        previewDebounceJob?.cancel()
        flushActiveWatchSession()
        playerController.stopPlayback(clearChannel = true)
    }

    fun onEnterPipMode() {
        previewDebounceJob?.cancel()
        if (_currentRoute.value != AppRoute.FULLSCREEN) {
            returnRouteBeforeFullscreen = _currentRoute.value
            _currentRoute.value = AppRoute.FULLSCREEN
        }
    }

    fun onPipDismissed() {
        previewDebounceJob?.cancel()
        flushActiveWatchSession()
        playerController.stopPlayback(clearChannel = true)
        val target = if (returnRouteBeforeFullscreen == AppRoute.FULLSCREEN ||
            returnRouteBeforeFullscreen == AppRoute.SETTINGS ||
            returnRouteBeforeFullscreen == AppRoute.QR_SETUP
        ) {
            AppRoute.HOME
        } else {
            returnRouteBeforeFullscreen
        }
        _currentRoute.value = target
    }

    fun onGuideChannelFocused(channel: ChannelEntity) {
        _focusedGuideChannel.value = channel
        if (_currentRoute.value == AppRoute.LIVE && settings.value.guideLivePreviewEnabled) {
            schedulePreview(channel)
        }
    }

    private fun schedulePreview(channel: ChannelEntity) {
        if (!isTvDevice) return
        val playable = resolvePlayableChannel(channel) ?: return
        // Never open a background preview stream while a recording is active (protects 1-connection accounts)
        if (activeRecording.value != null) {
            return
        }
        if (playerState.value.currentChannel?.id == playable.id &&
            (playerState.value.isPlaying || playerState.value.isBuffering)
        ) {
            return
        }
        previewDebounceJob?.cancel()
        val effectiveDelayMs = if (StreamMirrorResolver.isKnownMirrorUrl(playable.streamUrl)) {
            maxOf(settings.value.previewDelayMs, 1100L)
        } else {
            settings.value.previewDelayMs
        }
        previewDebounceJob = viewModelScope.launch {
            delay(effectiveDelayMs)
            val route = _currentRoute.value
            if (route == AppRoute.LIVE || route == AppRoute.HOME) {
                val ua = playlistUaCache[playable.playlistId].orEmpty()
                playerController.playChannel(playable, ua, recordAsPrevious = false)
            }
        }
    }

    fun selectGuideGroup(group: String) {
        userHasChosenGroup = true
        _selectedGuideGroup.value = if (group == "Recents") "Recent" else group
        _guideViewportRange.value = 0..79
    }

    fun onGuideViewportChanged(firstVisibleIndex: Int, visibleCount: Int) {
        val start = (firstVisibleIndex - 20).coerceAtLeast(0)
        val end = firstVisibleIndex + visibleCount.coerceAtLeast(15) + 35
        val newRange = start..end
        if (newRange != _guideViewportRange.value) {
            _guideViewportRange.value = newRange
        }
    }

    fun shiftEpgWindowHours(deltaHours: Int) {
        val nowFloored = EpgTimeUtils.floorToHalfHourMs(System.currentTimeMillis())
        val shifted = _epgWindowStartMs.value + deltaHours * 3600_000L
        val maxFuture = nowFloored + 48L * 3600_000L
        _epgWindowStartMs.value = shifted.coerceIn(nowFloored - 2L * 3600_000L, maxFuture)
    }

    fun jumpEpgToNow() {
        _epgWindowStartMs.value = EpgTimeUtils.floorToHalfHourMs(System.currentTimeMillis())
    }

    fun zapChannel(step: Int): ChannelEntity? {
        val list = filteredGuideChannels.value.ifEmpty { visibleChannels.value }
        if (list.isEmpty()) return null
        val effectiveStep = if (settings.value.invertZapKeys) -step else step
        val current = playerState.value.currentChannel
        val idx = if (current == null) 0 else list.indexOfFirst { it.id == current.id }
        val nextIdx = if (idx < 0) {
            0
        } else {
            ((idx + effectiveStep) % list.size + list.size) % list.size
        }
        val nextChannel = list[nextIdx]
        openFullscreenChannel(nextChannel)
        return nextChannel
    }

    fun recallLastChannel(): ChannelEntity? {
        val prev = playerState.value.previousChannel
            ?: settings.value.previousChannelId?.let { id ->
                visibleChannels.value.firstOrNull { it.id == id }
            }
            ?: return null
        if (prev.id == playerState.value.currentChannel?.id) return null
        openFullscreenChannel(prev)
        return prev
    }

    fun toggleFavorite(channel: ChannelEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(channel)
            // Keep playerState.currentChannel in sync for immediate UI heart feedback
            if (playerState.value.currentChannel?.id == channel.id) {
                // Re-read or rely on visibleChannels observer
            }
        }
    }

    fun setChannelHidden(channelId: Long, hidden: Boolean) {
        viewModelScope.launch {
            repository.setChannelHidden(channelId, hidden)
        }
    }

    fun hideGroup(groupTitle: String) {
        viewModelScope.launch {
            repository.hideGroup(groupTitle)
            if (_selectedGuideGroup.value == groupTitle) {
                _selectedGuideGroup.value = "All"
            }
        }
    }

    fun unhideGroup(groupTitle: String) {
        viewModelScope.launch {
            repository.unhideGroup(groupTitle)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchState.value = _searchState.value.copy(query = query)
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchState.value = SearchUiState(query = query)
            return
        }
        searchJob = viewModelScope.launch {
            _searchState.value = _searchState.value.copy(isSearching = true)
            delay(220L)
            val ch = repository.searchChannels(query)
            val pr = repository.searchPrograms(query)
            _searchState.value = SearchUiState(
                query = query,
                isSearching = false,
                channels = ch,
                programs = pr
            )
        }
    }

    fun addPlaylist(
        name: String,
        m3uUrl: String,
        epgUrl: String,
        userAgent: String,
        epgOffsetMinutes: Int
    ) {
        viewModelScope.launch {
            repository.addPlaylist(name, m3uUrl, epgUrl, userAgent, epgOffsetMinutes)
        }
    }

    fun updatePlaylist(playlist: PlaylistEntity, refreshAfter: Boolean) {
        viewModelScope.launch {
            repository.updatePlaylist(playlist)
            if (refreshAfter) {
                repository.refreshPlaylistAndEpg(playlist.id)
            }
        }
    }

    fun refreshPlaylist(playlistId: Long) {
        viewModelScope.launch {
            repository.refreshPlaylistAndEpg(playlistId)
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            repository.deletePlaylist(playlistId)
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            repository.refreshAll()
        }
    }

    fun refreshEpgAll() {
        viewModelScope.launch {
            repository.refreshEpgAll()
        }
    }

    fun clearEpgCache() {
        viewModelScope.launch {
            repository.clearEpgCache()
        }
    }

    fun addSampleDemoPlaylist() {
        viewModelScope.launch {
            repository.addSampleDemoPlaylist()
        }
    }

    fun restoreDefaultPlaylist() {
        viewModelScope.launch {
            repository.restoreDefaultPlaylist()
        }
    }

    fun updateCuratedStreamAccount(host: String, username: String, password: String) {
        viewModelScope.launch {
            repository.updateCuratedStreamAccount(host, username, password)
        }
    }

    fun clearCuratedStreamAccount() {
        viewModelScope.launch {
            repository.clearCuratedStreamAccount()
        }
    }

    fun setUsSanDiegoFilterEnabled(enabled: Boolean) {
        preferences.setUsSanDiegoFilterEnabled(enabled)
        viewModelScope.launch {
            repository.restoreDefaultPlaylist(allowLargeDrop = true)
        }
    }

    fun setBufferProfile(profile: BufferProfile) {
        preferences.setBufferProfile(profile)
        playerController.updateBufferProfile(profile)
    }

    fun setTimeshiftMinutes(minutes: Int) {
        preferences.setTimeshiftMinutes(minutes)
        playerController.updateTimeshiftMinutes(minutes)
    }

    fun setDefaultResizeMode(mode: VideoResizeMode) {
        preferences.setDefaultResizeMode(mode)
        playerController.setResizeMode(mode)
    }

    fun openLibraryRecordings() {
        _openRecordingsTrigger.value += 1
        navigateTo(AppRoute.LIBRARY)
    }

    fun startRecordingNow(channel: ChannelEntity, program: EpgProgramEntity?, durationMinutes: Int) {
        viewModelScope.launch {
            val playable = resolvePlayableChannel(channel)
            if (playable == null) {
                dvrManager.postMessage("Enter your IPTV username & password first")
                _showAccountRequiredPrompt.value = true
                return@launch
            }
            val currentState = playerState.value
            val isLocalDvr = dvrManager.isLocalDvrEnabled()
            val isWatchingSameChannel = !currentState.isDvrPlayback &&
                currentState.currentChannel != null &&
                (currentState.isPlaying || currentState.isBuffering || currentState.retryAttempt > 0 || currentState.isTimeshiftActive) &&
                (currentState.currentChannel.id == playable.id ||
                    currentState.currentChannel.name.trim().equals(playable.name.trim(), ignoreCase = true))
            val usesMirror = StreamMirrorResolver.isKnownMirrorUrl(playable.streamUrl)
            val showTitle = program?.title ?: playable.name
            val showDesc = program?.description.orEmpty()

            if (isLocalDvr && isWatchingSameChannel) {
                isStartingRecordingWithRelay = true
                try {
                    if (usesMirror) {
                        previewDebounceJob?.cancel()
                        playerController.pauseUpstreamForRelayHandoff(playable)
                        delay(350L)
                    }
                    val res = dvrManager.startInstantRecording(
                        channel = playable,
                        programTitle = showTitle,
                        programDescription = showDesc,
                        durationMinutes = durationMinutes
                    )
                    if (res.isFailure) {
                        dvrManager.postMessage(res.exceptionOrNull()?.message ?: "Could not start recording")
                        if (usesMirror &&
                            playerState.value.currentChannel?.id == playable.id &&
                            !playerState.value.isDvrPlayback
                        ) {
                            val ua = playlistUaCache[playable.playlistId].orEmpty()
                            playerController.playChannel(playable, ua, recordAsPrevious = false)
                        }
                    } else {
                        val started = res.getOrThrow()
                        if (started.supportsLiveRelay) {
                            if (playerState.value.currentChannel?.id == playable.id &&
                                !playerState.value.isDvrPlayback
                            ) {
                                val ua = playlistUaCache[playable.playlistId].orEmpty()
                                playerController.playChannel(
                                    channel = playable,
                                    playlistUserAgent = ua,
                                    recordAsPrevious = false,
                                    liveStreamUrlOverride = dvrManager.buildLocalLiveUrl(started.recordingId),
                                    liveRelayRecordingId = started.recordingId
                                )
                            }
                            dvrManager.postMessage("Recording '$showTitle' • Watching via Home DVR")
                        } else {
                            // Server without live relay support: free upstream socket so 1-connection recording succeeds
                            if (usesMirror) {
                                flushActiveWatchSession()
                                if (_currentRoute.value == AppRoute.FULLSCREEN) {
                                    val target = if (returnRouteBeforeFullscreen == AppRoute.FULLSCREEN) {
                                        AppRoute.LIVE
                                    } else {
                                        returnRouteBeforeFullscreen
                                    }
                                    _currentRoute.value = target
                                }
                                playerController.stopPlayback(clearChannel = true)
                            }
                            dvrManager.postMessage("Recording '$showTitle' to Home Server DVR")
                        }
                    }
                } finally {
                    isStartingRecordingWithRelay = false
                }
                return@launch
            }

            // Different channel or Google Drive DVR: free the player's upstream connection first on 1-connection accounts
            if (!currentState.isDvrPlayback && usesMirror) {
                previewDebounceJob?.cancel()
                flushActiveWatchSession()
                if (_currentRoute.value == AppRoute.FULLSCREEN) {
                    val target = if (returnRouteBeforeFullscreen == AppRoute.FULLSCREEN) AppRoute.LIVE else returnRouteBeforeFullscreen
                    _currentRoute.value = target
                }
                playerController.stopPlayback(clearChannel = true)
            }
            val res = dvrManager.startInstantRecording(
                channel = playable,
                programTitle = showTitle,
                programDescription = showDesc,
                durationMinutes = durationMinutes
            )
            if (res.isFailure) {
                dvrManager.postMessage(res.exceptionOrNull()?.message ?: "Could not start recording")
            } else {
                val targetLabel = if (isLocalDvr) "Home Server DVR" else "Google Drive"
                dvrManager.postMessage("Recording '$showTitle' to $targetLabel")
            }
        }
    }

    fun scheduleRecording(channel: ChannelEntity, program: EpgProgramEntity) {
        viewModelScope.launch {
            val playable = resolvePlayableChannel(channel)
            if (playable == null) {
                dvrManager.postMessage("Enter your IPTV username & password first")
                _showAccountRequiredPrompt.value = true
                return@launch
            }
            val res = dvrManager.scheduleRecording(
                channel = playable,
                programTitle = program.title,
                programDescription = program.description,
                startMs = program.startTimeMs,
                endMs = program.endTimeMs
            )
            if (res.isFailure) {
                dvrManager.postMessage(res.exceptionOrNull()?.message ?: "Could not schedule recording")
            }
        }
    }

    fun stopActiveRecording() {
        dvrManager.stopActiveRecording()
    }

    fun cancelScheduledRecording(recordingId: Long) {
        viewModelScope.launch {
            dvrManager.cancelScheduledRecording(recordingId)
        }
    }

    fun refreshDriveRecordings() {
        dvrManager.refreshDriveRecordings()
    }

    fun deleteDriveRecording(fileId: String) {
        viewModelScope.launch {
            dvrManager.deleteDriveRecording(fileId)
        }
    }

    fun playDriveRecording(item: DriveRecordingItem) {
        viewModelScope.launch {
            if (dvrManager.isLocalDvrEnabled()) {
                previewDebounceJob?.cancel()
                returnRouteBeforeFullscreen = AppRoute.LIBRARY
                _currentRoute.value = AppRoute.FULLSCREEN
                playerController.playDriveRecording(
                    fileId = item.fileId,
                    title = item.programTitle,
                    subtitle = item.channelName,
                    accessToken = "",
                    streamUrlOverride = dvrManager.buildLocalStreamUrl(item.fileId)
                )
                return@launch
            }
            val tokenRes = dvrManager.getAccessTokenForPlayback()
            if (tokenRes.isFailure) {
                dvrManager.postMessage(tokenRes.exceptionOrNull()?.message ?: "Google Drive auth failed")
                return@launch
            }
            previewDebounceJob?.cancel()
            returnRouteBeforeFullscreen = AppRoute.LIBRARY
            _currentRoute.value = AppRoute.FULLSCREEN
            playerController.playDriveRecording(
                fileId = item.fileId,
                title = item.programTitle,
                subtitle = item.channelName,
                accessToken = tokenRes.getOrThrow(),
                accessTokenProvider = {
                    kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                        dvrManager.getAccessTokenForPlayback().getOrNull()
                    }
                }
            )
        }
    }

    fun disconnectDrive() {
        driveAuthRepository.disconnect()
    }

    fun clearDvrMessage() {
        dvrManager.clearMessage()
    }

    fun onAppStopped() {
        previewDebounceJob?.cancel()
        flushActiveWatchSession()
        if (playerState.value.isDvrPlayback) {
            playerController.pausePlayback()
        } else {
            playerController.stopPlayback(clearChannel = _currentRoute.value != AppRoute.FULLSCREEN)
        }
    }

    fun onAppStarted() {
        otaUpdateManager.recheckInstallPermission()
        val now = System.currentTimeMillis()
        _nowMs.value = now
        val floored = EpgTimeUtils.floorToHalfHourMs(now)
        if (_epgWindowStartMs.value < floored - 30 * 60_000L ||
            _epgWindowStartMs.value > floored + 12 * 3600_000L
        ) {
            _epgWindowStartMs.value = floored
        }
        viewModelScope.launch {
            dvrManager.checkDueScheduledRecordings()
            repository.refreshIfStale()
            sportsScheduleRepository.refresh()
        }
        val route = _currentRoute.value
        val cur = playerState.value.currentChannel
        if (route == AppRoute.FULLSCREEN && cur != null) {
            val ua = playlistUaCache[cur.playlistId].orEmpty()
            playerController.playChannel(cur, ua, recordAsPrevious = false)
        } else if (route == AppRoute.LIVE && settings.value.guideLivePreviewEnabled) {
            val target = _focusedGuideChannel.value ?: filteredGuideChannels.value.firstOrNull()
            if (target != null) schedulePreview(target)
        }
    }

    private var activeWatchChannelId: Long? = null
    private var activeWatchStartMs: Long = 0L
    private val _hasActiveWatchSession = MutableStateFlow(false)
    val hasActiveWatchSession: StateFlow<Boolean> = _hasActiveWatchSession.asStateFlow()
    private var topPicksComputeJob: kotlinx.coroutines.Job? = null

    private val _topPicks =
        kotlinx.coroutines.flow.MutableStateFlow<List<com.wavetv.iptv.recommendation.RecommendedPick>>(emptyList())
    val topPicks: kotlinx.coroutines.flow.StateFlow<List<com.wavetv.iptv.recommendation.RecommendedPick>>
        get() = _topPicks

    private data class TopPicksInputs(
        val channels: List<ChannelEntity>,
        val favorites: List<ChannelEntity>,
        val recents: List<ChannelEntity>,
        val events: List<com.wavetv.iptv.data.local.WatchEvent>,
        val epgCount: Int,
        val epgStamp: Int,
        val timeBucket: Long,
        val epgRevision: Long
    )

    private data class TopPicksEpgSignal(
        val epgCount: Int,
        val epgStamp: Int,
        val timeBucket: Long,
        val epgRevision: Long
    )

    init {
        viewModelScope.launch {
            val timeBucketFlow = kotlinx.coroutines.flow.flow {
                while (true) {
                    emit(System.currentTimeMillis() / 300_000L)
                    kotlinx.coroutines.delay(60_000L)
                }
            }
            var lastInputs: TopPicksInputs? = null
            combine(
                visibleChannels,
                favoriteChannels,
                recentChannels,
                watchHistory.events,
                combine(nowNextByTvgId, timeBucketFlow, repository.epgRevision) { nowNext, bucket, rev ->
                    val stamp = nowNext.values.take(24).sumOf { it.now?.id?.hashCode() ?: 0 }
                    TopPicksEpgSignal(nowNext.size, stamp, bucket, rev)
                }
            ) { allChannels, favs, recents, events, sig ->
                TopPicksInputs(allChannels, favs, recents, events, sig.epgCount, sig.epgStamp, sig.timeBucket, sig.epgRevision)
            }.collect { inputs ->
                if (inputs == lastInputs) return@collect
                lastInputs = inputs
                topPicksComputeJob?.cancel()
                topPicksComputeJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(300L)
                    val nowMs = System.currentTimeMillis()
                    val dbNowMap = repository.getCurrentlyAiringPrograms(nowMs)
                    val mergedNowMap = HashMap<String, com.wavetv.iptv.data.local.EpgProgramEntity>(dbNowMap)
                    for ((tvgId, pair) in nowNextByTvgId.value) {
                        pair.now?.let { mergedNowMap.putIfAbsent(tvgId, it) }
                    }
                    val computed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        com.wavetv.iptv.recommendation.HomeRecommendationEngine.buildTopPicks(
                            channels = inputs.channels,
                            nowByTvgId = mergedNowMap,
                            watchHistory = inputs.events,
                            favoriteChannels = inputs.favorites,
                            recentChannels = inputs.recents,
                            nowMs = nowMs,
                            limit = 12
                        )
                    }
                    _topPicks.value = computed
                }
            }
        }
    }

    private fun flushActiveWatchSession(nowMs: Long = System.currentTimeMillis()) {
        _hasActiveWatchSession.value = false
        val chId = activeWatchChannelId ?: return
        val startedAt = activeWatchStartMs
        activeWatchChannelId = null
        activeWatchStartMs = 0L
        if (startedAt <= 0L) return
        val durationSec = ((nowMs - startedAt) / 1000L).coerceAtLeast(0L)
        val liveProgram = playerState.value.currentChannel
            ?.takeIf { it.id == chId }
            ?.tvgId
            ?.takeIf { it.isNotBlank() }
            ?.let { tvg ->
                nowNextByTvgId.value[tvg]?.now
                    ?: _topPicks.value.firstOrNull { it.channel.id == chId }?.program
            }
        watchHistory.updateWatchDuration(
            channelId = chId,
            startedAtMs = startedAt,
            durationSec = durationSec,
            programTitle = liveProgram?.title,
            programCategory = liveProgram?.category
        )
    }

    val sportsLoading: StateFlow<Boolean> = sportsScheduleRepository.isLoading

    private val _resolvedFixtures = MutableStateFlow<List<SportsFixture>>(emptyList())
    val resolvedFixtures: StateFlow<List<SportsFixture>> = _resolvedFixtures.asStateFlow()

    private val _homeFeaturedFixtures = MutableStateFlow<List<SportsFixture>>(emptyList())
    val homeFeaturedFixtures: StateFlow<List<SportsFixture>> = _homeFeaturedFixtures.asStateFlow()

    fun refreshSportsFixtures(extraDates: Set<String> = emptySet(), force: Boolean = true) {
        viewModelScope.launch {
            sportsScheduleRepository.refresh(extraDates = extraDates, force = force)
        }
    }

    fun loadSportsDate(dateKey: String) {
        viewModelScope.launch {
            sportsScheduleRepository.refresh(extraDates = setOf(dateKey), force = false)
        }
    }

    fun scheduleFixtureRecording(fixture: SportsFixture, channel: ChannelEntity) {
        viewModelScope.launch {
            val playable = resolvePlayableChannel(channel)
            if (playable == null) {
                dvrManager.postMessage("Enter your IPTV username & password first")
                _showAccountRequiredPrompt.value = true
                return@launch
            }
            val durMins = 210
            if (fixture.status == FixtureStatus.LIVE || fixture.startTimeMs <= System.currentTimeMillis() + 60_000L) {
                startRecordingNow(
                    channel = playable,
                    program = EpgProgramEntity(
                        id = fixture.id.hashCode().toLong(),
                        playlistId = playable.playlistId,
                        channelTvgId = playable.tvgId,
                        title = fixture.title,
                        description = fixture.subtitle,
                        category = fixture.league.label,
                        startTimeMs = fixture.startTimeMs,
                        endTimeMs = fixture.startTimeMs + durMins * 60_000L
                    ),
                    durationMinutes = durMins
                )
            } else {
                val res = dvrManager.scheduleRecording(
                    channel = playable,
                    programTitle = fixture.title,
                    programDescription = fixture.subtitle,
                    startMs = fixture.startTimeMs,
                    endMs = fixture.startTimeMs + durMins * 60_000L
                )
                if (res.isFailure) {
                    dvrManager.postMessage(res.exceptionOrNull()?.message ?: "Could not schedule game recording")
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            combine(
                sportsScheduleRepository.fixtures,
                visibleChannels,
                repository.epgRevision,
                nowMs.map { it / 60_000L }.distinctUntilChanged()
            ) { rawFixtures, channels, epgRev, _ ->
                QuadSportsInputs(rawFixtures, channels, epgRev, System.currentTimeMillis())
            }.collect { input ->
                val sportsTvgIds = input.channels
                    .asSequence()
                    .filter { it.tvgId.isNotBlank() }
                    .map { it.tvgId }
                    .distinct()
                    .toList()
                val winStart = input.nowMs - 4 * 3600_000L
                val winEnd = input.nowMs + 48 * 3600_000L
                val sportsProgs = if (sportsTvgIds.isEmpty()) {
                    emptyList()
                } else {
                    withContext(Dispatchers.IO) {
                        val acc = ArrayList<EpgProgramEntity>(512)
                        for (chunk in sportsTvgIds.chunked(400)) {
                            acc.addAll(repository.getProgramsInWindow(chunk, winStart, winEnd))
                        }
                        acc
                    }
                }
                val resolved = withContext(Dispatchers.Default) {
                    val progsByTvgLower = HashMap<String, MutableList<EpgProgramEntity>>()
                    for (p in sportsProgs) {
                        val k = p.channelTvgId.trim().lowercase()
                        if (k.isNotEmpty()) {
                            progsByTvgLower.getOrPut(k) { ArrayList() }.add(p)
                        }
                    }
                    val ppvFixtures = SportsChannelMatcher.synthesizePpvFixtures(
                        channels = input.channels,
                        programsByTvgLower = progsByTvgLower,
                        nowMs = input.nowMs,
                        existingFixtures = input.rawFixtures
                    )
                    val combinedRaw = input.rawFixtures + ppvFixtures
                    if (combinedRaw.isEmpty()) {
                        return@withContext emptyList()
                    }
                    val market = BuildConfig.DEFAULT_LOCAL_MARKET
                    combinedRaw
                        .map { fx ->
                            val feeds = SportsChannelMatcher.matchChannels(
                                fixture = fx,
                                channels = input.channels,
                                programsByTvgLower = progsByTvgLower,
                                homeMarket = market
                            )
                            val (prioScore, prioTag) = SportsChannelMatcher.computePriority(
                                fixture = fx,
                                nowMs = input.nowMs,
                                homeMarket = market,
                                feedCount = feeds.size
                            )
                            fx.copy(
                                matchedFeeds = feeds,
                                priorityScore = prioScore,
                                priorityTag = prioTag
                            )
                        }
                        .sortedWith(
                            compareByDescending<SportsFixture> { it.priorityScore }
                                .thenBy { it.startTimeMs }
                        )
                }
                if (resolved.isEmpty()) {
                    _resolvedFixtures.value = emptyList()
                    _homeFeaturedFixtures.value = emptyList()
                    return@collect
                }
                _resolvedFixtures.value = resolved
                val todayKey = SportsScheduleRepository.formatLocalDateKey(input.nowMs)
                val tomorrowKey = SportsScheduleRepository.formatLocalDateKey(input.nowMs + 24 * 3600_000L)
                val featured = resolved
                    .filter { fx ->
                        (fx.league != SportsLeague.COMBAT_PPV || fx.matchedFeeds.isNotEmpty()) &&
                            (
                                fx.status == FixtureStatus.LIVE ||
                                    (fx.status == FixtureStatus.UPCOMING && (fx.localDateKey == todayKey || fx.localDateKey == tomorrowKey)) ||
                                    (fx.localDateKey == todayKey && fx.priorityTag in setOf("NFL", "NBA", "MLB", "F1", "GOLF MAJOR", "PPV"))
                                )
                    }
                    .take(16)
                _homeFeaturedFixtures.value = featured
            }
        }
    }

    private data class QuadSportsInputs(
        val rawFixtures: List<SportsFixture>,
        val channels: List<ChannelEntity>,
        val epgRev: Long,
        val nowMs: Long
    )

    override fun onCleared() {
        super.onCleared()
        flushActiveWatchSession()
        // AppContainer owns PlayerController across Activity recreations / Back presses while process lives
        playerController.stopPlayback()
    }

    companion object {
        const val EPG_WINDOW_HOURS = 6
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                repository = container.iptvRepository,
                preferences = container.preferencesRepository,
                watchHistory = container.watchHistoryRepository,
                playerController = container.playerController,
                driveAuthRepository = container.driveAuthRepository,
                googleDriveClient = container.googleDriveClient,
                dvrManager = container.dvrManager,
                sportsScheduleRepository = container.sportsScheduleRepository,
                otaUpdateManager = container.otaUpdateManager
            ) as T
        }
    }
}
