package com.wavetv.iptv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.wavetv.iptv.data.local.BufferProfile
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.VideoResizeMode
import com.wavetv.iptv.data.repository.IptvRepository
import com.wavetv.iptv.network.StreamMirrorResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class TrackOption(
    val id: String,
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val isSelected: Boolean,
    val trackGroup: androidx.media3.common.TrackGroup? = null
)

data class PlayerUiState(
    val currentChannel: ChannelEntity? = null,
    val previousChannel: ChannelEntity? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isMuted: Boolean = false,
    val errorMessage: String? = null,
    val retryAttempt: Int = 0,
    val videoSizeLabel: String = "",
    val videoAspectRatio: Float = 16f / 9f,
    val fpsLabel: String = "",
    val audioCodecLabel: String = "",
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    val videoTracks: List<TrackOption> = emptyList(),
    val resizeMode: VideoResizeMode = VideoResizeMode.FIT,
    val sleepTimerRemainingSec: Int? = null,
    val isDvrPlayback: Boolean = false,
    val dvrTitle: String = "",
    val dvrSubtitle: String = "",
    val dvrDriveFileId: String = "",
    val liveRelayRecordingId: Long? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isTimeshiftActive: Boolean = false,
    val timeshiftBufferedMs: Long = 0L,
    val timeshiftPositionMs: Long = 0L,
    val timeshiftBehindLiveMs: Long = 0L,
    val isAtLiveEdge: Boolean = true,
    val isPaused: Boolean = false,
    /** True once playback has failed for good (no more automatic retries). Cleared on success / new channel. */
    val isTerminalError: Boolean = false
) {
    val hasActiveLiveStream: Boolean
        get() = !isDvrPlayback && currentChannel != null && (isPlaying || isBuffering || retryAttempt > 0 || isTimeshiftActive)
}

/** User-facing classification of a playback failure. */
data class PlaybackErrorInfo(
    val userMessage: String,
    val retryable: Boolean
)

/** Raw signals pulled out of a PlaybackException cause chain. */
data class PlaybackErrorSignals(
    val httpCode: Int?,
    val isNetworkFailure: Boolean,
    val causeMessage: String?
)

@OptIn(UnstableApi::class)
class PlayerController(
    private val context: Context,
    private val httpClient: OkHttpClient,
    initialBufferProfile: BufferProfile = BufferProfile.FAST,
    initialResizeMode: VideoResizeMode = VideoResizeMode.FIT,
    initialTimeshiftMinutes: Int = 10
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val streamHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 16
            }
        )
        .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private var activeBufferProfile: BufferProfile = initialBufferProfile
    private var activeTimeshiftMinutes: Int = initialTimeshiftMinutes.coerceAtLeast(0)
    private var exoPlayer: ExoPlayer = buildExoPlayer(initialBufferProfile)
    private var attachedView: PlayerView? = null
    private var lastPlaylistUserAgent: String = ""
    private var lastVideoAspectRatio: Float = 16f / 9f

    private var retryJob: Job? = null
    private var bufferingWatchdogJob: Job? = null
    private var sleepJob: Job? = null
    private var positionPollJob: Job? = null
    private var bufferingStartedAtMs: Long = 0L
    private var consecutiveStalls: Int = 0
    private var preferredMirrorHost: String? = null
    private var activeCandidateUrls: List<String> = emptyList()
    private var activeCandidateIndex: Int = 0
    private var activeLiveRelayRecordingId: Long? = null
    private var activeLiveRelayUrl: String? = null
    private val timeshiftSessions = ConcurrentHashMap<String, LiveTimeshiftSession>()
    @Volatile private var activeTimeshiftSession: LiveTimeshiftSession? = null
    @Volatile private var userPausedPlayback = false
    @Volatile private var hasTimeshiftRenderedReady = false
    private var timeshiftStartupTimeoutJob: Job? = null

    private val _uiState = MutableStateFlow(
        PlayerUiState(resizeMode = initialResizeMode)
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _uiState.update { it.copy(isBuffering = true) }
                    val curId = _uiState.value.currentChannel?.id
                    if (curId != null && !_uiState.value.isDvrPlayback && !userPausedPlayback) {
                        startBufferingWatchdog(curId)
                    }
                }
                Player.STATE_READY -> {
                    retryJob?.cancel()
                    bufferingWatchdogJob?.cancel()
                    timeshiftStartupTimeoutJob?.cancel()
                    bufferingStartedAtMs = 0L
                    consecutiveStalls = 0
                    if (_uiState.value.isTimeshiftActive) {
                        hasTimeshiftRenderedReady = true
                    }
                    if (!_uiState.value.isDvrPlayback && activeLiveRelayRecordingId == null) {
                        val activeUrl = activeCandidateUrls.getOrNull(activeCandidateIndex)
                        if (activeUrl != null && StreamMirrorResolver.isKnownMirrorUrl(activeUrl)) {
                            preferredMirrorHost = StreamMirrorResolver.extractHost(activeUrl)
                        }
                    }
                    _uiState.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = null,
                            retryAttempt = 0,
                            isTerminalError = false
                        )
                    }
                    if (_uiState.value.isTimeshiftActive) {
                        activeTimeshiftSession?.let { updateTimeshiftMetrics(it) }
                    }
                }
                Player.STATE_ENDED -> {
                    bufferingWatchdogJob?.cancel()
                    timeshiftStartupTimeoutJob?.cancel()
                    bufferingStartedAtMs = 0L
                    val state = _uiState.value
                    if (state.isDvrPlayback) {
                        _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
                    } else if (state.currentChannel != null) {
                        if (activeLiveRelayRecordingId != null) {
                            handoffFromEndedLiveRelay(state.currentChannel)
                        } else {
                            scheduleReconnect(GENERIC_ERROR_MESSAGE, forceHardReset = state.retryAttempt >= 1)
                        }
                    }
                }
                Player.STATE_IDLE -> {
                    bufferingWatchdogJob?.cancel()
                    bufferingStartedAtMs = 0L
                    if (_uiState.value.retryAttempt == 0) {
                        _uiState.update { it.copy(isBuffering = false) }
                    }
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && userPausedPlayback) {
                bufferingWatchdogJob?.cancel()
            }
            _uiState.update { state ->
                val paused = !playWhenReady && (state.isTimeshiftActive || state.isDvrPlayback || userPausedPlayback)
                state.copy(isPaused = paused)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { state ->
                state.copy(
                    isPlaying = isPlaying,
                    isPaused = if (isPlaying) false else state.isPaused
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            val par = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
            lastVideoAspectRatio = (videoSize.width * par) / videoSize.height.toFloat()
            val label = when {
                videoSize.height >= 2000 || videoSize.width >= 3800 -> "4K"
                videoSize.height >= 1000 -> "1080p"
                videoSize.height >= 700 -> "720p"
                videoSize.height >= 450 -> "480p"
                else -> "${videoSize.height}p"
            }
            _uiState.update { it.copy(videoSizeLabel = label, videoAspectRatio = lastVideoAspectRatio) }
            attachedView?.let { applyResizeModeToView(it, _uiState.value.resizeMode) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            parseTracks(tracks)
        }

        override fun onPlayerError(error: PlaybackException) {
            bufferingWatchdogJob?.cancel()
            timeshiftStartupTimeoutJob?.cancel()
            bufferingStartedAtMs = 0L
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW &&
                _uiState.value.isTimeshiftActive &&
                activeTimeshiftSession?.isAlive == true
            ) {
                recoverBehindLiveWindow()
                return
            }
            val currentChannel = _uiState.value.currentChannel
            if (_uiState.value.isTimeshiftActive &&
                activeTimeshiftSession?.isAlive == true &&
                currentChannel != null &&
                !_uiState.value.isDvrPlayback
            ) {
                fallbackActiveTimeshiftToDirect(currentChannel)
                return
            }
            val signals = extractPlaybackErrorSignals(error)
            if (_uiState.value.isDvrPlayback) {
                val dvrMessage = if (signals.isNetworkFailure) {
                    "Can't reach Google Drive. Check your internet connection."
                } else {
                    "This recording couldn't be played."
                }
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        errorMessage = dvrMessage,
                        isTerminalError = true
                    )
                }
            } else {
                val relayHttpCode = signals.httpCode ?: signals.causeMessage?.let { msg ->
                    RESPONSE_CODE_REGEX.find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()
                }
                val activeCh = _uiState.value.currentChannel
                if (activeLiveRelayRecordingId != null &&
                    (relayHttpCode == 410 || relayHttpCode == 404) &&
                    activeCh != null
                ) {
                    handoffFromEndedLiveRelay(activeCh)
                    return
                }
                val info = classifyPlaybackError(
                    httpCode = signals.httpCode,
                    causeMessage = signals.causeMessage,
                    isNetworkFailure = signals.isNetworkFailure
                )
                if (!info.retryable) {
                    failTerminally(info.userMessage)
                } else {
                    scheduleReconnect(
                        reason = info.userMessage,
                        forceHardReset = _uiState.value.retryAttempt >= 1
                    )
                }
            }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        scope.launch(Dispatchers.IO) {
            LiveTimeshiftSession.cleanupOrphanedCache(
                cacheDir = context.cacheDir,
                keepSessionId = activeTimeshiftSession?.sessionId
            )
        }
    }

    private fun buildExoPlayer(profile: BufferProfile): ExoPlayer {
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                profile.minBufferMs,
                profile.maxBufferMs,
                profile.bufferForPlaybackMs,
                profile.bufferForPlaybackAfterRebufferMs
            )
            .setBackBuffer(0, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .build()
    }

    private fun cancelLiveStreamConnections() {
        runCatching { streamHttpClient.dispatcher.cancelAll() }
        runCatching { streamHttpClient.connectionPool.evictAll() }
    }

    private fun recreateExoPlayer() {
        stopTimeshiftSession()
        val view = attachedView
        view?.player = null
        exoPlayer.removeListener(playerListener)
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        runCatching { exoPlayer.release() }
        cancelLiveStreamConnections()

        exoPlayer = buildExoPlayer(activeBufferProfile).apply {
            addListener(playerListener)
            volume = if (_uiState.value.isMuted) 0f else 1f
        }
        if (view != null) {
            view.player = exoPlayer
            applyResizeModeToView(view, _uiState.value.resizeMode)
        }
    }

    private fun startBufferingWatchdog(expectedChannelId: Long) {
        bufferingWatchdogJob?.cancel()
        if (userPausedPlayback) {
            bufferingStartedAtMs = 0L
            return
        }
        if (bufferingStartedAtMs == 0L) {
            bufferingStartedAtMs = System.currentTimeMillis()
        }
        bufferingWatchdogJob = scope.launch {
            delay(BUFFERING_STALL_TIMEOUT_MS)
            val state = _uiState.value
            val currentCh = state.currentChannel ?: return@launch
            if (!state.isDvrPlayback &&
                !userPausedPlayback &&
                !state.isPaused &&
                currentCh.id == expectedChannelId &&
                (exoPlayer.playbackState == Player.STATE_BUFFERING || state.isBuffering)
            ) {
                consecutiveStalls++
                if (state.isTimeshiftActive && !hasTimeshiftRenderedReady) {
                    fallbackActiveTimeshiftToDirect(currentCh)
                } else {
                    scheduleReconnect(GENERIC_ERROR_MESSAGE, forceHardReset = consecutiveStalls >= 1)
                }
            }
        }
    }

    fun updateBufferProfile(profile: BufferProfile) {
        if (profile == activeBufferProfile) return
        activeBufferProfile = profile
        val current = _uiState.value.currentChannel
        val shouldResume = !_uiState.value.isDvrPlayback &&
            (_uiState.value.isPlaying || _uiState.value.isBuffering || _uiState.value.isTimeshiftActive)
        val relayUrl = activeLiveRelayUrl
        val relayRecId = activeLiveRelayRecordingId
        recreateExoPlayer()
        if (current != null && shouldResume) {
            playChannel(
                channel = current,
                playlistUserAgent = lastPlaylistUserAgent,
                recordAsPrevious = false,
                liveStreamUrlOverride = relayUrl,
                liveRelayRecordingId = relayRecId
            )
        }
    }

    fun updateTimeshiftMinutes(minutes: Int) {
        val safe = minutes.coerceAtLeast(0)
        if (safe == activeTimeshiftMinutes) return
        activeTimeshiftMinutes = safe
        val state = _uiState.value
        val current = state.currentChannel
        if (current != null && !state.isDvrPlayback && (state.isPlaying || state.isBuffering || state.isTimeshiftActive)) {
            val relayUrl = activeLiveRelayUrl
            val relayRecId = activeLiveRelayRecordingId
            playChannel(
                channel = current,
                playlistUserAgent = lastPlaylistUserAgent,
                recordAsPrevious = false,
                liveStreamUrlOverride = relayUrl,
                liveRelayRecordingId = relayRecId
            )
        }
    }

    private fun stopTimeshiftSession() {
        timeshiftStartupTimeoutJob?.cancel()
        timeshiftStartupTimeoutJob = null
        hasTimeshiftRenderedReady = false
        val existing = activeTimeshiftSession
        activeTimeshiftSession = null
        if (existing != null) {
            timeshiftSessions.remove(existing.sessionId)
            existing.close()
        }
        positionPollJob?.cancel()
        positionPollJob = null
        _uiState.update { state ->
            if (!state.isTimeshiftActive && !state.isPaused && state.timeshiftBufferedMs == 0L) {
                state
            } else {
                state.copy(
                    isTimeshiftActive = false,
                    timeshiftBufferedMs = 0L,
                    timeshiftPositionMs = 0L,
                    timeshiftBehindLiveMs = 0L,
                    isAtLiveEdge = true,
                    isPaused = false
                )
            }
        }
    }

    fun attachView(playerView: PlayerView) {
        if (attachedView !== playerView) {
            attachedView?.player = null
            attachedView = playerView
            playerView.player = exoPlayer
        } else if (playerView.player !== exoPlayer) {
            playerView.player = exoPlayer
        }
        applyResizeModeToView(playerView, _uiState.value.resizeMode)
    }

    fun detachView(playerView: PlayerView) {
        if (attachedView === playerView) {
            playerView.player = null
            attachedView = null
        }
    }

    fun playChannel(
        channel: ChannelEntity,
        playlistUserAgent: String = "",
        recordAsPrevious: Boolean = true,
        liveStreamUrlOverride: String? = null,
        liveRelayRecordingId: Long? = null
    ) {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        userPausedPlayback = false
        hasTimeshiftRenderedReady = false
        stopTimeshiftSession()

        val currentState = _uiState.value
        val nowMs = System.currentTimeMillis()
        val bufferingElapsed = if (bufferingStartedAtMs > 0L) nowMs - bufferingStartedAtMs else 0L
        val shouldRecreate = shouldRecreatePlayerOnSwitch(
            consecutiveStalls = consecutiveStalls,
            retryAttempt = currentState.retryAttempt,
            hasError = currentState.errorMessage != null,
            bufferingElapsedMs = bufferingElapsed
        )

        if (shouldRecreate) {
            recreateExoPlayer()
            consecutiveStalls = 0
        } else {
            runCatching { exoPlayer.stop() }
            runCatching { exoPlayer.clearMediaItems() }
            cancelLiveStreamConnections()
        }

        val previous = currentState.currentChannel
        val updatedPrev = if (recordAsPrevious && previous != null && previous.id != channel.id) {
            previous
        } else {
            currentState.previousChannel
        }

        lastPlaylistUserAgent = playlistUserAgent
        bufferingStartedAtMs = nowMs
        if (!liveStreamUrlOverride.isNullOrBlank()) {
            activeCandidateUrls = listOf(liveStreamUrlOverride)
            activeLiveRelayUrl = liveStreamUrlOverride
            activeLiveRelayRecordingId = liveRelayRecordingId
        } else {
            activeCandidateUrls = StreamMirrorResolver.buildCandidateUrls(channel.streamUrl, preferredMirrorHost)
            activeLiveRelayUrl = null
            activeLiveRelayRecordingId = null
        }
        activeCandidateIndex = 0
        lastVideoAspectRatio = 16f / 9f
        _uiState.update {
            it.copy(
                currentChannel = channel,
                previousChannel = updatedPrev,
                isBuffering = true,
                errorMessage = null,
                retryAttempt = 0,
                isTerminalError = false,
                videoSizeLabel = "",
                videoAspectRatio = 16f / 9f,
                fpsLabel = "",
                audioCodecLabel = "",
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                videoTracks = emptyList(),
                isDvrPlayback = false,
                dvrTitle = "",
                dvrSubtitle = "",
                dvrDriveFileId = "",
                liveRelayRecordingId = activeLiveRelayRecordingId,
                positionMs = 0L,
                durationMs = 0L
            )
        }

        prepareAndPlayStream(channel, playlistUserAgent, activeCandidateUrls.firstOrNull())
        startBufferingWatchdog(channel.id)
    }

    /** Releases the direct upstream socket while keeping the player attached to [channel] for relay handoff. */
    fun pauseUpstreamForRelayHandoff(channel: ChannelEntity) {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        userPausedPlayback = false
        hasTimeshiftRenderedReady = false
        stopTimeshiftSession()
        bufferingStartedAtMs = System.currentTimeMillis()
        consecutiveStalls = 0
        activeLiveRelayRecordingId = null
        activeLiveRelayUrl = null
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        cancelLiveStreamConnections()
        _uiState.update {
            it.copy(
                currentChannel = channel,
                isPlaying = false,
                isBuffering = true,
                errorMessage = null,
                retryAttempt = 0,
                isTerminalError = false,
                isDvrPlayback = false,
                liveRelayRecordingId = null
            )
        }
    }

    private fun handoffFromEndedLiveRelay(channel: ChannelEntity) {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        stopTimeshiftSession()
        bufferingStartedAtMs = System.currentTimeMillis()
        consecutiveStalls = 0
        activeLiveRelayRecordingId = null
        activeLiveRelayUrl = null
        activeCandidateUrls = StreamMirrorResolver.buildCandidateUrls(channel.streamUrl, preferredMirrorHost)
        activeCandidateIndex = 0
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        cancelLiveStreamConnections()
        _uiState.update {
            it.copy(
                liveRelayRecordingId = null,
                isPlaying = false,
                isBuffering = true,
                errorMessage = null,
                retryAttempt = 0,
                isTerminalError = false
            )
        }
        retryJob = scope.launch {
            delay(500L)
            val state = _uiState.value
            if (state.currentChannel?.id != channel.id || state.isDvrPlayback || activeLiveRelayRecordingId != null) {
                return@launch
            }
            bufferingStartedAtMs = System.currentTimeMillis()
            prepareAndPlayStream(channel, lastPlaylistUserAgent, activeCandidateUrls.firstOrNull())
            startBufferingWatchdog(channel.id)
        }
    }

    fun playDriveRecording(
        fileId: String,
        title: String,
        subtitle: String,
        accessToken: String,
        streamUrlOverride: String? = null,
        accessTokenProvider: (() -> String?)? = null
    ) {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        stopTimeshiftSession()
        bufferingStartedAtMs = 0L
        consecutiveStalls = 0
        activeLiveRelayRecordingId = null
        activeLiveRelayUrl = null
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        cancelLiveStreamConnections()

        lastVideoAspectRatio = 16f / 9f
        _uiState.update {
            it.copy(
                currentChannel = null,
                isBuffering = true,
                errorMessage = null,
                retryAttempt = 0,
                isTerminalError = false,
                videoSizeLabel = "",
                videoAspectRatio = 16f / 9f,
                fpsLabel = "",
                audioCodecLabel = "",
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                videoTracks = emptyList(),
                isDvrPlayback = true,
                dvrTitle = title,
                dvrSubtitle = subtitle,
                dvrDriveFileId = fileId,
                liveRelayRecordingId = null,
                positionMs = 0L,
                durationMs = 0L
            )
        }

        val authedClient = if (accessTokenProvider != null || accessToken.isNotBlank()) {
            httpClient.newBuilder()
                .addInterceptor { chain ->
                    val freshToken = accessTokenProvider?.invoke()?.takeIf { it.isNotBlank() } ?: accessToken
                    val req = if (freshToken.isNotBlank()) {
                        chain.request().newBuilder()
                            .header("Authorization", "Bearer $freshToken")
                            .build()
                    } else {
                        chain.request()
                    }
                    chain.proceed(req)
                }
                .build()
        } else {
            httpClient
        }
        val okHttpFactory = OkHttpDataSource.Factory(authedClient)
        val dataSourceFactory = DefaultDataSource.Factory(context, okHttpFactory)
        val extractorsFactory = DefaultExtractorsFactory()
            .setTsExtractorTimestampSearchBytes(TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES * 4)
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
        val playbackUrl = streamUrlOverride?.takeIf { it.isNotBlank() }
            ?: com.wavetv.iptv.drive.GoogleDriveClient.mediaDownloadUrl(fileId)
        val mediaItem = MediaItem.Builder()
            .setUri(playbackUrl)
            .build()

        exoPlayer.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
        exoPlayer.playWhenReady = !userPausedPlayback
        exoPlayer.prepare()

        positionPollJob = scope.launch {
            while (true) {
                if (_uiState.value.isDvrPlayback) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                    _uiState.update { it.copy(positionMs = pos, durationMs = dur) }
                }
                delay(1000L)
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        val state = _uiState.value
        if (state.isDvrPlayback) {
            val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
            val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, dur)
            exoPlayer.seekTo(target)
            _uiState.update { it.copy(positionMs = target) }
            return
        }
        val session = activeTimeshiftSession
        if (state.isTimeshiftActive && session != null) {
            val windowInfo = readTimeshiftTimelineWindow()
            val dur = windowInfo?.first ?: session.getStats().bufferedDurationMs
            if (dur <= 0L) return
            val maxSeek = (dur - 2_000L).coerceAtLeast(0L)
            val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val rawTarget = currentPos + deltaMs
            val liveRef = windowInfo?.second ?: maxSeek
            if (deltaMs > 0L && rawTarget >= liveRef) {
                jumpToLive()
                return
            }
            val target = rawTarget.coerceIn(0L, maxSeek)
            exoPlayer.seekTo(target)
            updateTimeshiftMetrics(session, posOverride = target, windowInfoOverride = windowInfo)
        }
    }

    fun seekTo(positionMs: Long) {
        val state = _uiState.value
        if (state.isDvrPlayback) {
            val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
            val target = positionMs.coerceIn(0L, dur)
            exoPlayer.seekTo(target)
            _uiState.update { it.copy(positionMs = target) }
            return
        }
        val session = activeTimeshiftSession
        if (state.isTimeshiftActive && session != null) {
            val windowInfo = readTimeshiftTimelineWindow()
            val dur = windowInfo?.first ?: session.getStats().bufferedDurationMs
            if (dur <= 0L) return
            val maxSeek = (dur - 2_000L).coerceAtLeast(0L)
            val liveRef = windowInfo?.second ?: maxSeek
            if (dur > 4_000L && positionMs >= liveRef) {
                jumpToLive()
                return
            }
            val target = positionMs.coerceIn(0L, maxSeek)
            exoPlayer.seekTo(target)
            updateTimeshiftMetrics(session, posOverride = target, windowInfoOverride = windowInfo)
        }
    }

    fun jumpToLive() {
        val session = activeTimeshiftSession
        if (!_uiState.value.isTimeshiftActive || session == null) return
        userPausedPlayback = false
        exoPlayer.seekToDefaultPosition()
        exoPlayer.play()
        val curCh = _uiState.value.currentChannel
        if (curCh != null && exoPlayer.playbackState == Player.STATE_BUFFERING) {
            startBufferingWatchdog(curCh.id)
        }
        _uiState.update {
            it.copy(
                isAtLiveEdge = true,
                timeshiftBehindLiveMs = 0L,
                isPaused = false
            )
        }
    }

    private fun readTimeshiftTimelineWindow(): Pair<Long, Long>? {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return null
        val win = timeline.getWindow(0, Timeline.Window())
        val dur = win.durationMs.takeIf { it != C.TIME_UNSET && it > 0L } ?: return null
        val livePos = win.defaultPositionMs.takeIf { it != C.TIME_UNSET && it >= 0L }
            ?: (dur - 2_000L).coerceAtLeast(0L)
        return dur to minOf(dur, livePos)
    }

    private fun updateTimeshiftMetrics(
        session: LiveTimeshiftSession,
        posOverride: Long? = null,
        windowInfoOverride: Pair<Long, Long>? = null
    ) {
        if (!hasTimeshiftRenderedReady && posOverride == null) return
        val windowInfo = windowInfoOverride ?: readTimeshiftTimelineWindow() ?: return
        val totalDur = windowInfo.first.coerceAtLeast(0L)
        if (totalDur <= 0L) return
        val pos = (posOverride ?: exoPlayer.currentPosition.coerceAtLeast(0L)).coerceIn(0L, totalDur)
        val liveRef = windowInfo.second
        val rawBehindFromEnd = (totalDur - pos).coerceAtLeast(0L)
        val behindFromLive = (liveRef - pos).coerceAtLeast(0L)
        val isPausedNow = userPausedPlayback || (!exoPlayer.playWhenReady && exoPlayer.playbackState != Player.STATE_IDLE)
        val atLiveEdge = !isPausedNow && rawBehindFromEnd <= TimeshiftPolicy.LIVE_EDGE_THRESHOLD_MS
        val reportedBehind = if (atLiveEdge) 0L else behindFromLive

        _uiState.update { state ->
            if (!state.isTimeshiftActive) return@update state
            if (state.timeshiftBufferedMs == totalDur &&
                state.timeshiftPositionMs == pos &&
                state.timeshiftBehindLiveMs == reportedBehind &&
                state.isAtLiveEdge == atLiveEdge &&
                state.isPaused == isPausedNow
            ) {
                state
            } else {
                state.copy(
                    timeshiftBufferedMs = totalDur,
                    timeshiftPositionMs = pos,
                    timeshiftBehindLiveMs = reportedBehind,
                    isAtLiveEdge = atLiveEdge,
                    isPaused = isPausedNow
                )
            }
        }
    }

    private fun startTimeshiftPositionPoll(session: LiveTimeshiftSession) {
        positionPollJob?.cancel()
        positionPollJob = scope.launch {
            while (activeTimeshiftSession === session) {
                if (_uiState.value.isTimeshiftActive) {
                    updateTimeshiftMetrics(session)
                }
                delay(500L)
            }
        }
    }

    private fun recoverBehindLiveWindow() {
        val session = activeTimeshiftSession ?: return
        if (!session.isAlive) return
        hasTimeshiftRenderedReady = false
        val windowDur = readTimeshiftTimelineWindow()?.first ?: session.getStats().bufferedDurationMs
        val safePos = minOf(4_000L, (windowDur / 2L).coerceAtLeast(0L))
        exoPlayer.seekTo(safePos)
        exoPlayer.playWhenReady = !userPausedPlayback
        exoPlayer.prepare()
        _uiState.update { it.copy(isBuffering = true, errorMessage = null, isTerminalError = false) }
    }

    private fun prepareAndPlayStream(
        channel: ChannelEntity,
        playlistUserAgent: String,
        streamUrlOverride: String? = null
    ) {
        val targetUrl = streamUrlOverride ?: channel.streamUrl
        if (TimeshiftPolicy.isTimeshiftEligibleUrl(targetUrl, activeTimeshiftMinutes)) {
            prepareAndPlayTimeshiftStream(channel, playlistUserAgent, targetUrl)
        } else {
            prepareAndPlayDirectStream(channel, playlistUserAgent, targetUrl)
        }
    }

    private fun prepareAndPlayTimeshiftStream(
        channel: ChannelEntity,
        playlistUserAgent: String,
        targetUrl: String
    ) {
        stopTimeshiftSession()
        val sessionId = UUID.randomUUID().toString().replace("-", "").take(12)
        val ua = channel.userAgentOverride.ifBlank {
            playlistUserAgent.ifBlank { IptvRepository.DEFAULT_USER_AGENT }
        }
        val urls = activeCandidateUrls.ifEmpty { listOf(targetUrl) }
        val startIdx = activeCandidateIndex.coerceIn(0, urls.lastIndex)
        val isRelay = activeLiveRelayRecordingId != null

        lateinit var session: LiveTimeshiftSession
        session = LiveTimeshiftSession(
            sessionId = sessionId,
            candidateUrls = urls,
            initialCandidateIndex = startIdx,
            userAgent = ua,
            cacheDir = context.cacheDir,
            httpClient = streamHttpClient,
            timeshiftMinutes = activeTimeshiftMinutes,
            isLiveRelay = isRelay,
            onPlaybackReady = { readyUrlIdx ->
                scope.launch {
                    if (activeTimeshiftSession !== session || !session.isAlive) return@launch
                    if (readyUrlIdx in urls.indices) {
                        activeCandidateIndex = readyUrlIdx
                        val activeUrl = urls[readyUrlIdx]
                        if (!isRelay && StreamMirrorResolver.isKnownMirrorUrl(activeUrl)) {
                            preferredMirrorHost = StreamMirrorResolver.extractHost(activeUrl)
                        }
                    }
                    attachTimeshiftMediaSource(session)
                }
            },
            onFallbackToDirect = { fallbackUrlIdx ->
                scope.launch {
                    if (activeTimeshiftSession !== session) return@launch
                    val fallbackUrl = urls.getOrNull(fallbackUrlIdx) ?: targetUrl
                    fallbackActiveTimeshiftToDirect(channel, fallbackUrlOverride = fallbackUrl)
                }
            },
            onUpstreamFatalError = { err ->
                scope.launch {
                    if (activeTimeshiftSession !== session) return@launch
                    handleTimeshiftUpstreamError(channel, err)
                }
            }
        )
        activeTimeshiftSession = session
        timeshiftSessions[sessionId] = session
        hasTimeshiftRenderedReady = false
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        session.start()

        timeshiftStartupTimeoutJob?.cancel()
        timeshiftStartupTimeoutJob = scope.launch {
            delay(TIMESHIFT_STARTUP_TIMEOUT_MS)
            val state = _uiState.value
            if (activeTimeshiftSession === session &&
                !state.isTimeshiftActive &&
                !hasTimeshiftRenderedReady &&
                !userPausedPlayback &&
                !state.isDvrPlayback &&
                state.currentChannel?.id == channel.id
            ) {
                fallbackActiveTimeshiftToDirect(channel)
            }
        }
    }

    private fun attachTimeshiftMediaSource(session: LiveTimeshiftSession) {
        val dataSourceFactory = DataSource.Factory {
            TimeshiftDataSource { sid -> timeshiftSessions[sid] }
        }
        val extractorsFactory = DefaultHlsExtractorFactory(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
            false
        )
        val hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
            .setExtractorFactory(extractorsFactory)
            .setAllowChunklessPreparation(false)
            .setLoadErrorHandlingPolicy(TimeshiftLoadErrorHandlingPolicy { session.isAlive })

        val buffered = session.getStats().bufferedDurationMs
        val targetOffsetMs = buffered.coerceIn(2_500L, 4_500L)
        val mediaItem = MediaItem.Builder()
            .setUri(session.buildPlaylistUri())
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(targetOffsetMs)
                    .setMinOffsetMs(1_500L)
                    .setMaxOffsetMs(6_000L)
                    .setMinPlaybackSpeed(1.0f)
                    .setMaxPlaybackSpeed(1.0f)
                    .build()
            )
            .build()

        hasTimeshiftRenderedReady = false
        bufferingStartedAtMs = System.currentTimeMillis()
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        exoPlayer.setMediaSource(hlsFactory.createMediaSource(mediaItem))
        exoPlayer.playWhenReady = !userPausedPlayback
        exoPlayer.prepare()
        val curCh = _uiState.value.currentChannel
        if (curCh != null && !userPausedPlayback) {
            startBufferingWatchdog(curCh.id)
        }
        timeshiftStartupTimeoutJob?.cancel()
        timeshiftStartupTimeoutJob = scope.launch {
            delay(TIMESHIFT_ATTACH_TIMEOUT_MS)
            val state = _uiState.value
            if (activeTimeshiftSession === session &&
                state.isTimeshiftActive &&
                !hasTimeshiftRenderedReady &&
                !userPausedPlayback &&
                !state.isDvrPlayback &&
                state.currentChannel != null
            ) {
                fallbackActiveTimeshiftToDirect(state.currentChannel)
            }
        }
        _uiState.update {
            it.copy(
                isTimeshiftActive = true,
                isPaused = userPausedPlayback,
                isAtLiveEdge = true,
                timeshiftBehindLiveMs = 0L,
                timeshiftBufferedMs = buffered,
                timeshiftPositionMs = 0L
            )
        }
        startTimeshiftPositionPoll(session)
    }

    private fun fallbackActiveTimeshiftToDirect(
        channel: ChannelEntity,
        fallbackUrlOverride: String? = null
    ) {
        val session = activeTimeshiftSession
        val fallbackUrl = fallbackUrlOverride
            ?: session?.let { s -> activeCandidateUrls.getOrNull(s.activeUrlIndex) }
            ?: activeCandidateUrls.getOrNull(activeCandidateIndex)
            ?: channel.streamUrl
        timeshiftStartupTimeoutJob?.cancel()
        timeshiftStartupTimeoutJob = null
        bufferingWatchdogJob?.cancel()
        stopTimeshiftSession()
        cancelLiveStreamConnections()
        if (_uiState.value.currentChannel?.id != channel.id || _uiState.value.isDvrPlayback) {
            return
        }
        hasTimeshiftRenderedReady = false
        userPausedPlayback = false
        bufferingStartedAtMs = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                isTimeshiftActive = false,
                isBuffering = true,
                isPaused = false,
                isAtLiveEdge = true,
                timeshiftBehindLiveMs = 0L,
                timeshiftBufferedMs = 0L,
                timeshiftPositionMs = 0L
            )
        }
        prepareAndPlayDirectStream(channel, lastPlaylistUserAgent, fallbackUrl)
        startBufferingWatchdog(channel.id)
    }

    private fun handleTimeshiftUpstreamError(channel: ChannelEntity, err: TimeshiftUpstreamError) {
        stopTimeshiftSession()
        bufferingWatchdogJob?.cancel()
        bufferingStartedAtMs = 0L
        if (_uiState.value.currentChannel?.id != channel.id || _uiState.value.isDvrPlayback) {
            return
        }
        if (activeLiveRelayRecordingId != null &&
            (err.httpCode == 410 || err.httpCode == 404 || err.isCleanEof)
        ) {
            handoffFromEndedLiveRelay(channel)
            return
        }
        val info = classifyPlaybackError(
            httpCode = err.httpCode,
            causeMessage = err.causeMessage,
            isNetworkFailure = err.isNetworkFailure
        )
        if (!info.retryable) {
            failTerminally(info.userMessage)
        } else {
            scheduleReconnect(
                reason = info.userMessage,
                forceHardReset = _uiState.value.retryAttempt >= 1
            )
        }
    }

    private fun prepareAndPlayDirectStream(
        channel: ChannelEntity,
        playlistUserAgent: String,
        targetUrl: String
    ) {
        val ua = channel.userAgentOverride.ifBlank {
            playlistUserAgent.ifBlank { IptvRepository.DEFAULT_USER_AGENT }
        }
        val okHttpFactory = OkHttpDataSource.Factory(streamHttpClient)
            .setUserAgent(ua)
            .setDefaultRequestProperties(mapOf("Connection" to "close"))
        val dataSourceFactory = DefaultDataSource.Factory(context, okHttpFactory)
        val extractorsFactory = DefaultExtractorsFactory()
            .setTsExtractorTimestampSearchBytes(TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES * 4)
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)

        val mediaItem = MediaItem.Builder()
            .setUri(targetUrl)
            .apply {
                val lower = targetUrl.lowercase(Locale.US)
                when {
                    lower.contains(".m3u8") -> setMimeType(MimeTypes.APPLICATION_M3U8)
                    lower.contains(".mpd") -> setMimeType(MimeTypes.APPLICATION_MPD)
                }
            }
            .build()

        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        exoPlayer.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
        exoPlayer.playWhenReady = !userPausedPlayback
        exoPlayer.prepare()
    }

    fun retry() {
        val ch = _uiState.value.currentChannel ?: return
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        userPausedPlayback = false
        hasTimeshiftRenderedReady = false
        stopTimeshiftSession()
        consecutiveStalls = 0
        bufferingStartedAtMs = System.currentTimeMillis()
        if (activeCandidateUrls.size > 1) {
            activeCandidateIndex = (activeCandidateIndex + 1) % activeCandidateUrls.size
        }
        val targetUrl = activeCandidateUrls.getOrNull(activeCandidateIndex) ?: ch.streamUrl
        recreateExoPlayer()
        _uiState.update { it.copy(errorMessage = null, retryAttempt = 0, isBuffering = true, isTerminalError = false) }
        prepareAndPlayStream(ch, lastPlaylistUserAgent, targetUrl)
        startBufferingWatchdog(ch.id)
    }

    /**
     * Stops any reconnect loop, releases the stream connection (important for 1-connection IPTV
     * accounts) and shows a terminal, user-friendly error.
     */
    private fun failTerminally(userMessage: String) {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        hasTimeshiftRenderedReady = false
        stopTimeshiftSession()
        bufferingStartedAtMs = 0L
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        cancelLiveStreamConnections()
        _uiState.update {
            it.copy(
                isBuffering = false,
                isPlaying = false,
                retryAttempt = 0,
                errorMessage = terminalMessageFor(userMessage),
                isTerminalError = true
            )
        }
    }

    /** User-initiated cancel of an in-progress reconnect loop. */
    fun cancelReconnect() {
        if (_uiState.value.currentChannel == null || _uiState.value.isDvrPlayback) return
        if (_uiState.value.retryAttempt == 0 && !_uiState.value.isBuffering) return
        failTerminally("Reconnect cancelled.")
    }

    private fun scheduleReconnect(reason: String, forceHardReset: Boolean = false) {
        val ch = _uiState.value.currentChannel ?: return
        if (_uiState.value.isTerminalError) return
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        userPausedPlayback = false
        hasTimeshiftRenderedReady = false
        stopTimeshiftSession()
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        cancelLiveStreamConnections()

        val nextAttempt = _uiState.value.retryAttempt + 1
        if (nextAttempt > MAX_RETRY_ATTEMPTS) {
            failTerminally(reason)
            return
        }
        if (activeCandidateUrls.size > 1) {
            activeCandidateIndex = (activeCandidateIndex + 1) % activeCandidateUrls.size
        }
        val nextUrl = activeCandidateUrls.getOrNull(activeCandidateIndex) ?: ch.streamUrl
        _uiState.update {
            it.copy(
                isBuffering = true,
                retryAttempt = nextAttempt,
                isTerminalError = false,
                errorMessage = reconnectStatusText(nextAttempt)
            )
        }
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(RETRY_DELAYS_MS[nextAttempt - 1])
            if (_uiState.value.currentChannel?.id != ch.id || _uiState.value.isDvrPlayback) return@launch
            if (forceHardReset || nextAttempt >= 2) {
                recreateExoPlayer()
            }
            bufferingStartedAtMs = System.currentTimeMillis()
            prepareAndPlayStream(ch, lastPlaylistUserAgent, nextUrl)
            startBufferingWatchdog(ch.id)
        }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        val activePlaying = exoPlayer.playWhenReady &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED
        if (activePlaying) {
            userPausedPlayback = true
            bufferingWatchdogJob?.cancel()
            exoPlayer.pause()
            _uiState.update { it.copy(isPaused = true, isPlaying = false) }
        } else {
            userPausedPlayback = false
            if (exoPlayer.playbackState == Player.STATE_IDLE && state.currentChannel != null) {
                retry()
            } else {
                exoPlayer.play()
                _uiState.update { it.copy(isPaused = false) }
                val curCh = state.currentChannel
                if (curCh != null && !state.isDvrPlayback && exoPlayer.playbackState == Player.STATE_BUFFERING) {
                    startBufferingWatchdog(curCh.id)
                }
            }
        }
    }

    fun resumePlayback() {
        val state = _uiState.value
        userPausedPlayback = false
        if (exoPlayer.playbackState == Player.STATE_IDLE && state.currentChannel != null) {
            retry()
        } else {
            exoPlayer.play()
            _uiState.update { it.copy(isPaused = false) }
            val curCh = state.currentChannel
            if (curCh != null && !state.isDvrPlayback && exoPlayer.playbackState == Player.STATE_BUFFERING) {
                startBufferingWatchdog(curCh.id)
            }
        }
    }

    fun pausePlayback() {
        userPausedPlayback = true
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        exoPlayer.pause()
        _uiState.update { it.copy(isPaused = true, isPlaying = false) }
    }

    fun stopPlayback(clearChannel: Boolean = false) {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        userPausedPlayback = false
        hasTimeshiftRenderedReady = false
        stopTimeshiftSession()
        bufferingStartedAtMs = 0L
        consecutiveStalls = 0
        activeLiveRelayRecordingId = null
        activeLiveRelayUrl = null
        runCatching { exoPlayer.stop() }
        runCatching { exoPlayer.clearMediaItems() }
        cancelLiveStreamConnections()
        _uiState.update {
            if (clearChannel) {
                it.copy(
                    currentChannel = null,
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = null,
                    retryAttempt = 0,
                    isDvrPlayback = false,
                    liveRelayRecordingId = null,
                    isTerminalError = false
                )
            } else {
                it.copy(isPlaying = false, isBuffering = false, liveRelayRecordingId = null)
            }
        }
    }

    fun setMuted(muted: Boolean) {
        exoPlayer.volume = if (muted) 0f else 1f
        _uiState.update { it.copy(isMuted = muted) }
    }

    fun setResizeMode(mode: VideoResizeMode) {
        _uiState.update { it.copy(resizeMode = mode) }
        attachedView?.let { applyResizeModeToView(it, mode) }
    }

    fun cycleResizeMode(): VideoResizeMode {
        val entries = VideoResizeMode.entries
        val next = entries[(entries.indexOf(_uiState.value.resizeMode) + 1) % entries.size]
        setResizeMode(next)
        return next
    }

    private fun applyResizeModeToView(view: PlayerView, mode: VideoResizeMode) {
        val contentFrame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
        when (mode) {
            VideoResizeMode.FIT -> {
                contentFrame?.setAspectRatio(lastVideoAspectRatio)
                view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            VideoResizeMode.FILL -> {
                contentFrame?.setAspectRatio(lastVideoAspectRatio)
                view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            }
            VideoResizeMode.ZOOM_16_9 -> {
                contentFrame?.setAspectRatio(16f / 9f)
                view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            VideoResizeMode.ZOOM_4_3 -> {
                contentFrame?.setAspectRatio(4f / 3f)
                view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
    }

    fun selectAudioTrack(option: TrackOption) {
        val group = option.trackGroup ?: return
        val params = exoPlayer.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group, option.trackIndex))
            .build()
        exoPlayer.trackSelectionParameters = params
    }

    fun selectSubtitleTrack(option: TrackOption?) {
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
        if (option == null || option.trackGroup == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndex))
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    fun selectVideoTrack(option: TrackOption?) {
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
        if (option == null || option.trackGroup == null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        } else {
            builder.setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndex))
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _uiState.update { it.copy(sleepTimerRemainingSec = null) }
            return
        }
        var remaining = minutes * 60
        _uiState.update { it.copy(sleepTimerRemainingSec = remaining) }
        sleepJob = scope.launch {
            while (remaining > 0) {
                delay(1000L)
                remaining--
                _uiState.update { it.copy(sleepTimerRemainingSec = remaining) }
            }
            _uiState.update { it.copy(sleepTimerRemainingSec = null) }
            pausePlayback()
        }
    }

    private fun parseTracks(tracks: Tracks) {
        val audioList = ArrayList<TrackOption>()
        val subList = ArrayList<TrackOption>()
        val videoList = ArrayList<TrackOption>()
        var activeAudioLabel = ""
        var activeFpsLabel = ""

        tracks.groups.forEachIndexed { groupIdx, group ->
            val mediaTrackGroup = group.mediaTrackGroup
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val format = group.getTrackFormat(i)
                val selected = group.isTrackSelected(i)

                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> {
                        val lang = format.language?.uppercase(Locale.US)?.takeIf { it != "UND" }
                        val codec = simplifyAudioCodec(format.sampleMimeType)
                        val ch = if (format.channelCount > 0) "${format.channelCount}.0" else ""
                        val chPretty = when (format.channelCount) {
                            6 -> "5.1"
                            8 -> "7.1"
                            2 -> "Stereo"
                            1 -> "Mono"
                            else -> ch
                        }
                        val label = listOfNotNull(
                            format.label?.takeIf { it.isNotBlank() },
                            lang,
                            codec.takeIf { it.isNotBlank() },
                            chPretty.takeIf { it.isNotBlank() }
                        ).distinct().joinToString(" • ").ifBlank { "Audio ${audioList.size + 1}" }

                        audioList.add(
                            TrackOption(
                                id = "a_${groupIdx}_$i",
                                label = label,
                                groupIndex = groupIdx,
                                trackIndex = i,
                                isSelected = selected,
                                trackGroup = mediaTrackGroup
                            )
                        )
                        if (selected) {
                            activeAudioLabel = listOfNotNull(
                                codec.takeIf { it.isNotBlank() },
                                chPretty.takeIf { it.isNotBlank() && it != "Stereo" }
                            ).joinToString(" ")
                        }
                    }

                    C.TRACK_TYPE_TEXT -> {
                        val lang = format.language?.uppercase(Locale.US)?.takeIf { it != "UND" }
                        val label = listOfNotNull(
                            format.label?.takeIf { it.isNotBlank() },
                            lang
                        ).distinct().joinToString(" • ").ifBlank { "Track ${subList.size + 1}" }
                        subList.add(
                            TrackOption(
                                id = "s_${groupIdx}_$i",
                                label = label,
                                groupIndex = groupIdx,
                                trackIndex = i,
                                isSelected = selected,
                                trackGroup = mediaTrackGroup
                            )
                        )
                    }

                    C.TRACK_TYPE_VIDEO -> {
                        val res = if (format.height > 0) "${format.height}p" else "Video ${videoList.size + 1}"
                        val fps = if (format.frameRate > 0f) "${format.frameRate.roundToInt()}fps" else ""
                        val mbps = if (format.bitrate > 0) String.format(Locale.US, "%.1f Mbps", format.bitrate / 1_000_000f) else ""
                        val label = listOfNotNull(res, fps.takeIf { it.isNotBlank() }, mbps.takeIf { it.isNotBlank() })
                            .joinToString(" • ")
                        videoList.add(
                            TrackOption(
                                id = "v_${groupIdx}_$i",
                                label = label,
                                groupIndex = groupIdx,
                                trackIndex = i,
                                isSelected = selected,
                                trackGroup = mediaTrackGroup
                            )
                        )
                        if (selected && fps.isNotBlank()) {
                            activeFpsLabel = fps
                        }
                    }
                }
            }
        }

        _uiState.update { state ->
            state.copy(
                audioTracks = audioList,
                subtitleTracks = subList,
                videoTracks = videoList,
                audioCodecLabel = activeAudioLabel.ifBlank { state.audioCodecLabel },
                fpsLabel = activeFpsLabel.ifBlank { state.fpsLabel }
            )
        }
    }

    private fun simplifyAudioCodec(mime: String?): String {
        return when (mime?.lowercase(Locale.US)) {
            MimeTypes.AUDIO_AC3 -> "AC3"
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "EAC3"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_MPEG_L2 -> "MP2"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            else -> ""
        }
    }

    fun release() {
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        timeshiftStartupTimeoutJob?.cancel()
        sleepJob?.cancel()
        stopTimeshiftSession()
        timeshiftSessions.values.toList().forEach { runCatching { it.close() } }
        timeshiftSessions.clear()
        attachedView?.player = null
        attachedView = null
        exoPlayer.removeListener(playerListener)
        runCatching { exoPlayer.stop() }
        exoPlayer.release()
        cancelLiveStreamConnections()
        scope.cancel()
    }

    companion object {
        const val BUFFERING_STALL_TIMEOUT_MS = 10_000L
        const val TIMESHIFT_STARTUP_TIMEOUT_MS = 9_000L
        const val TIMESHIFT_ATTACH_TIMEOUT_MS = 8_000L
        private val RETRY_DELAYS_MS = longArrayOf(1500L, 3000L, 5000L, 8000L, 12000L)

        /** Number of automatic reconnect attempts before playback fails terminally. */
        val MAX_RETRY_ATTEMPTS: Int get() = RETRY_DELAYS_MS.size

        const val CONNECTION_LIMIT_MESSAGE =
            "Connection limit reached — another device or a recording is using this IPTV account."
        const val ACCOUNT_REJECTED_MESSAGE =
            "Your IPTV account was rejected (expired, blocked, or wrong login)."
        const val CHANNEL_OFFLINE_MESSAGE = "This channel is offline right now."
        const val SERVER_ERROR_MESSAGE = "The IPTV server is having problems. Retrying…"
        const val NETWORK_ERROR_MESSAGE = "Can't reach the IPTV server. Check your internet connection."
        const val GENERIC_ERROR_MESSAGE = "This channel couldn't be played."

        private val RESPONSE_CODE_REGEX = Regex("""(?i)response code:?\s*(\d{3})""")

        /** Status text while auto-reconnecting. Never includes hostnames. */
        fun reconnectStatusText(attempt: Int, maxAttempts: Int = MAX_RETRY_ATTEMPTS): String =
            "Reconnecting… (attempt $attempt of $maxAttempts)"

        /** Message shown once retries are over (drops the "Retrying…" promise). */
        fun terminalMessageFor(userMessage: String): String =
            userMessage.removeSuffix(" Retrying…").trim()

        /**
         * Pure mapping from raw error signals to a friendly message + retry policy.
         * [causeMessage] is only used as a fallback when [httpCode] is unknown.
         */
        fun classifyPlaybackError(
            httpCode: Int?,
            causeMessage: String?,
            isNetworkFailure: Boolean = false
        ): PlaybackErrorInfo {
            val code = httpCode ?: causeMessage?.let { msg ->
                RESPONSE_CODE_REGEX.find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
            if (code != null) {
                when {
                    code == 460 || code == 429 -> return PlaybackErrorInfo(CONNECTION_LIMIT_MESSAGE, retryable = false)
                    code == 401 || code == 403 -> return PlaybackErrorInfo(ACCOUNT_REJECTED_MESSAGE, retryable = false)
                    code == 404 || code == 410 -> return PlaybackErrorInfo(CHANNEL_OFFLINE_MESSAGE, retryable = false)
                    code in 500..599 -> return PlaybackErrorInfo(SERVER_ERROR_MESSAGE, retryable = true)
                }
            }
            val lower = causeMessage?.lowercase(Locale.US).orEmpty()
            val looksLikeNetwork = isNetworkFailure ||
                lower.contains("timed out") ||
                lower.contains("timeout") ||
                lower.contains("unable to resolve host") ||
                lower.contains("failed to connect") ||
                lower.contains("connection refused") ||
                lower.contains("network is unreachable")
            if (looksLikeNetwork) {
                return PlaybackErrorInfo(NETWORK_ERROR_MESSAGE, retryable = true)
            }
            return PlaybackErrorInfo(GENERIC_ERROR_MESSAGE, retryable = true)
        }

        /** Walks the cause chain for an HTTP response code and network-level failures. */
        fun extractPlaybackErrorSignals(error: Throwable): PlaybackErrorSignals {
            var httpCode: Int? = null
            var network = false
            var deepestMessage: String? = null
            val seen = HashSet<Throwable>()
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 16 && seen.add(current)) {
                when (current) {
                    is HttpDataSource.InvalidResponseCodeException -> {
                        if (httpCode == null) httpCode = current.responseCode
                    }
                    is SocketTimeoutException,
                    is UnknownHostException,
                    is ConnectException,
                    is NoRouteToHostException -> network = true
                }
                val msg = current.message
                if (!msg.isNullOrBlank()) deepestMessage = msg
                current = current.cause
                depth++
            }
            if (!network && error is PlaybackException) {
                network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            }
            return PlaybackErrorSignals(httpCode = httpCode, isNetworkFailure = network, causeMessage = deepestMessage)
        }

        fun shouldRecreatePlayerOnSwitch(
            consecutiveStalls: Int,
            retryAttempt: Int,
            hasError: Boolean,
            bufferingElapsedMs: Long
        ): Boolean {
            return consecutiveStalls > 0 || retryAttempt > 0 || hasError || bufferingElapsedMs >= 4000L
        }
    }
}
