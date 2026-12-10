package com.wavetv.iptv.player

import android.net.Uri
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

data class TimeshiftUpstreamError(
    val httpCode: Int?,
    val isNetworkFailure: Boolean,
    val causeMessage: String?,
    val isCleanEof: Boolean = false
)

class LiveTimeshiftSession(
    val sessionId: String,
    private val candidateUrls: List<String>,
    initialCandidateIndex: Int,
    private val userAgent: String,
    cacheDir: File,
    private val httpClient: OkHttpClient,
    private val timeshiftMinutes: Int,
    private val isLiveRelay: Boolean,
    private val onPlaybackReady: (Int) -> Unit,
    private val onFallbackToDirect: (Int) -> Unit,
    private val onUpstreamFatalError: (TimeshiftUpstreamError) -> Unit
) {
    private val rootDir = File(cacheDir, CACHE_ROOT_NAME).apply { mkdirs() }
    private val sessionDir = File(rootDir, sessionId)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var closed = false
    @Volatile private var fatalReported = false
    @Volatile private var hasSignaledReady = false
    @Volatile private var reconnecting = false
    @Volatile private var activeCall: Call? = null
    @Volatile private var ingestJob: Job? = null
    @Volatile private var currentUrlIndex = if (candidateUrls.isEmpty()) 0 else {
        initialCandidateIndex.coerceIn(0, candidateUrls.lastIndex)
    }

    @Volatile private var cachedBudgetAtMs = 0L
    @Volatile private var cachedMaxDiskBytes = 0L

    val isAlive: Boolean
        get() = !closed && !fatalReported

    val isReconnecting: Boolean
        get() = reconnecting

    val activeUrlIndex: Int
        get() = currentUrlIndex

    private val segmenter = TsTimeshiftSegmenter(
        sessionDir = sessionDir,
        maxDurationMs = timeshiftMinutes.coerceAtLeast(1) * 60_000L,
        maxDiskBytesProvider = { computeMaxDiskBytes() },
        onPlaybackReady = {
            if (!closed && !fatalReported && !hasSignaledReady) {
                hasSignaledReady = true
                onPlaybackReady(currentUrlIndex)
            }
        },
        onUnsupportedStream = { reason ->
            handleUnsupportedStream(reason)
        }
    )

    private fun handleUnsupportedStream(reason: String) {
        if (closed || fatalReported) return
        closed = true
        runCatching { activeCall?.cancel() }
        activeCall = null
        segmenter.closeAndDeleteAll()
        if (!hasSignaledReady) {
            onFallbackToDirect(currentUrlIndex)
        } else {
            fatalReported = true
            onUpstreamFatalError(
                TimeshiftUpstreamError(
                    httpCode = null,
                    isNetworkFailure = false,
                    causeMessage = reason
                )
            )
        }
    }

    fun start() {
        if (closed || ingestJob != null) return
        ingestJob = scope.launch {
            runIngestLoop()
        }
    }

    private fun computeMaxDiskBytes(): Long {
        val now = System.currentTimeMillis()
        if (now - cachedBudgetAtMs < DISK_STAT_REFRESH_MS && cachedMaxDiskBytes > 0L) {
            return cachedMaxDiskBytes
        }
        val avail = runCatching {
            val dir = if (sessionDir.exists()) sessionDir else rootDir
            StatFs(dir.absolutePath).availableBytes
        }.getOrDefault(0L)
        val computed = TimeshiftPolicy.computeEffectiveMaxDiskBytes(avail, timeshiftMinutes)
        cachedMaxDiskBytes = computed
        cachedBudgetAtMs = now
        return computed
    }

    private suspend fun runIngestLoop() {
        if (candidateUrls.isEmpty()) {
            reportFatal(TimeshiftUpstreamError(httpCode = null, isNetworkFailure = false, causeMessage = "No stream URL"))
            return
        }
        val initialBudget = computeMaxDiskBytes()
        if (initialBudget <= 0L) {
            closed = true
            segmenter.closeAndDeleteAll()
            onFallbackToDirect(currentUrlIndex)
            return
        }

        val buffer = ByteArray(READ_CHUNK_BYTES)
        var midStreamRetries = 0

        while (!closed && !fatalReported) {
            val url = candidateUrls[currentUrlIndex]
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Connection", "close")
                .build()

            val call = httpClient.newCall(request)
            activeCall = call
            var responseBodyClosed = false
            var midStreamFailure: TimeshiftUpstreamError? = null
            var cleanStreamEof = false

            try {
                val response = call.execute()
                try {
                    if (!response.isSuccessful) {
                        val code = response.code
                        response.close()
                        responseBodyClosed = true
                        if (!hasSignaledReady) {
                            reportFatal(TimeshiftUpstreamError(httpCode = code, isNetworkFailure = false, causeMessage = "Response code: $code"))
                            return
                        }
                        if (isLiveRelay && (code == 410 || code == 404)) {
                            reportFatal(TimeshiftUpstreamError(httpCode = code, isNetworkFailure = false, causeMessage = "Live relay ended", isCleanEof = true))
                            return
                        }
                        if (code in NON_RETRYABLE_HTTP_CODES) {
                            reportFatal(TimeshiftUpstreamError(httpCode = code, isNetworkFailure = false, causeMessage = "Response code: $code"))
                            return
                        }
                        midStreamFailure = TimeshiftUpstreamError(httpCode = code, isNetworkFailure = false, causeMessage = "Response code: $code")
                    } else {
                        val contentType = response.header("Content-Type")
                        val body = response.body
                        val stream = body?.byteStream()
                        if (stream == null) {
                            if (!hasSignaledReady) {
                                reportFatal(TimeshiftUpstreamError(httpCode = null, isNetworkFailure = false, causeMessage = "Empty stream body"))
                                return
                            }
                            midStreamFailure = TimeshiftUpstreamError(httpCode = null, isNetworkFailure = false, causeMessage = "Empty stream body")
                        } else {
                            val firstRead = stream.read(buffer)
                            if (firstRead <= 0) {
                                cleanStreamEof = true
                            } else if (!hasSignaledReady && TimeshiftPolicy.isNonTsResponse(contentType, buffer, firstRead)) {
                                response.close()
                                responseBodyClosed = true
                                runCatching { call.cancel() }
                                closed = true
                                segmenter.closeAndDeleteAll()
                                onFallbackToDirect(currentUrlIndex)
                                return
                            } else {
                                reconnecting = false
                                var bytesSinceConnect = firstRead.toLong()
                                segmenter.feed(buffer, firstRead)

                                while (!closed && !fatalReported) {
                                    val n = stream.read(buffer)
                                    if (n < 0) {
                                        cleanStreamEof = true
                                        break
                                    }
                                    if (n == 0) continue
                                    bytesSinceConnect += n.toLong()
                                    if (bytesSinceConnect >= HEALTHY_BYTES_RESET_RETRY && midStreamRetries > 0) {
                                        midStreamRetries = 0
                                    }
                                    segmenter.feed(buffer, n)
                                }
                            }
                        }
                    }
                } finally {
                    if (!responseBodyClosed) {
                        runCatching { response.close() }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (closed || fatalReported) return
                val isNet = isNetworkException(e)
                if (!hasSignaledReady) {
                    reportFatal(TimeshiftUpstreamError(httpCode = null, isNetworkFailure = isNet, causeMessage = e.message))
                    return
                }
                midStreamFailure = TimeshiftUpstreamError(httpCode = null, isNetworkFailure = isNet, causeMessage = e.message)
            } finally {
                activeCall = null
            }

            if (closed || fatalReported) return

            if (cleanStreamEof) {
                if (isLiveRelay) {
                    reportFatal(TimeshiftUpstreamError(httpCode = 410, isNetworkFailure = false, causeMessage = "Live relay ended", isCleanEof = true))
                    return
                }
                if (!hasSignaledReady) {
                    reportFatal(TimeshiftUpstreamError(httpCode = null, isNetworkFailure = false, causeMessage = "Stream ended"))
                    return
                }
                midStreamFailure = TimeshiftUpstreamError(httpCode = null, isNetworkFailure = false, causeMessage = "Stream connection closed")
            }

            val err = midStreamFailure ?: continue
            midStreamRetries++
            if (midStreamRetries > RETRY_DELAYS_MS.size) {
                reportFatal(err)
                return
            }
            reconnecting = true
            segmenter.markDiscontinuity()
            if (candidateUrls.size > 1) {
                currentUrlIndex = (currentUrlIndex + 1) % candidateUrls.size
            }
            delay(RETRY_DELAYS_MS[midStreamRetries - 1])
        }
    }

    private fun isNetworkException(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        val seen = HashSet<Throwable>()
        while (cur != null && depth < 12 && seen.add(cur)) {
            when (cur) {
                is SocketTimeoutException,
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException -> return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun reportFatal(error: TimeshiftUpstreamError) {
        if (closed || fatalReported) return
        fatalReported = true
        reconnecting = false
        onUpstreamFatalError(error)
    }

    fun renderPlaylist(): String = segmenter.renderPlaylist()

    fun getSegmentFile(sequence: Long): File? = segmenter.getSegmentFile(sequence)

    fun getStats(): TimeshiftStats = segmenter.getStats()

    fun buildPlaylistUri(): Uri = Uri.parse("$URI_SCHEME://$sessionId/$PLAYLIST_FILE_NAME")

    fun close() {
        if (closed) return
        closed = true
        reconnecting = false
        runCatching { activeCall?.cancel() }
        activeCall = null
        ingestJob?.cancel()
        ingestJob = null
        cleanupScope.launch {
            segmenter.closeAndDeleteAll()
        }
        scope.cancel()
    }

    companion object {
        const val URI_SCHEME = "wavetv-ts"
        const val PLAYLIST_FILE_NAME = "live.m3u8"
        const val CACHE_ROOT_NAME = "wavetv_timeshift"
        private const val READ_CHUNK_BYTES = 32 * 1024
        private const val DISK_STAT_REFRESH_MS = 10_000L
        private const val HEALTHY_BYTES_RESET_RETRY = 64L * 1024L
        private val RETRY_DELAYS_MS = longArrayOf(1500L, 3000L, 5000L, 8000L, 12000L)
        private val NON_RETRYABLE_HTTP_CODES = setOf(401, 403, 404, 410, 429, 460)
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun cleanupOrphanedCache(cacheDir: File, keepSessionId: String? = null) {
            runCatching {
                val root = File(cacheDir, CACHE_ROOT_NAME)
                if (!root.exists()) return
                root.listFiles()?.forEach { child ->
                    if (keepSessionId == null || child.name != keepSessionId) {
                        child.deleteRecursively()
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
class TimeshiftDataSource(
    private val sessionProvider: (String) -> LiveTimeshiftSession?
) : BaseDataSource(/* isNetwork = */ false) {

    private var opened = false
    private var currentUri: Uri? = null
    private var memoryBytes: ByteArray? = null
    private var memoryOffset = 0
    private var randomAccessFile: RandomAccessFile? = null
    private var bytesRemaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val uri = dataSpec.uri
        if (uri.scheme != LiveTimeshiftSession.URI_SCHEME) {
            throw IOException("Unsupported URI scheme: ${uri.scheme}")
        }
        val sessionId = uri.host?.takeIf { it.isNotBlank() }
            ?: throw IOException("Missing timeshift session id")
        val session = sessionProvider(sessionId)
            ?: throw IOException("Timeshift session closed: $sessionId")
        val segmentName = uri.lastPathSegment
            ?: throw IOException("Missing timeshift path segment")

        currentUri = uri

        if (segmentName == LiveTimeshiftSession.PLAYLIST_FILE_NAME) {
            val playlistBytes = session.renderPlaylist().toByteArray(Charsets.UTF_8)
            val startPos = dataSpec.position
            if (startPos < 0L || startPos > playlistBytes.size.toLong()) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            memoryBytes = playlistBytes
            memoryOffset = startPos.toInt()
            val available = (playlistBytes.size - memoryOffset).toLong()
            bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(dataSpec.length, available)
            } else {
                available
            }
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        }

        val match = SEGMENT_NAME_REGEX.matchEntire(segmentName)
            ?: throw IOException("Unknown timeshift resource: $segmentName")
        val seq = match.groupValues[1].toLongOrNull()
            ?: throw IOException("Invalid timeshift sequence: $segmentName")
        val segFile = session.getSegmentFile(seq)
            ?: throw IOException("Timeshift segment $seq missing or evicted")

        val raf = RandomAccessFile(segFile, "r")
        try {
            val fileLen = raf.length()
            val startPos = dataSpec.position
            if (startPos < 0L || startPos > fileLen) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            raf.seek(startPos)
            val available = fileLen - startPos
            bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(dataSpec.length, available)
            } else {
                available
            }
            randomAccessFile = raf
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        } catch (t: Throwable) {
            runCatching { raf.close() }
            throw t
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        val bytesRead = when {
            memoryBytes != null -> {
                val src = memoryBytes ?: return C.RESULT_END_OF_INPUT
                if (memoryOffset >= src.size) return C.RESULT_END_OF_INPUT
                val count = minOf(toRead, src.size - memoryOffset)
                System.arraycopy(src, memoryOffset, buffer, offset, count)
                memoryOffset += count
                count
            }
            randomAccessFile != null -> {
                val raf = randomAccessFile ?: return C.RESULT_END_OF_INPUT
                raf.read(buffer, offset, toRead)
            }
            else -> throw EOFException()
        }

        if (bytesRead <= 0) {
            return C.RESULT_END_OF_INPUT
        }
        bytesRemaining -= bytesRead.toLong()
        bytesTransferred(bytesRead)
        return bytesRead
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        memoryBytes = null
        memoryOffset = 0
        bytesRemaining = 0L
        try {
            randomAccessFile?.close()
        } finally {
            randomAccessFile = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        private val SEGMENT_NAME_REGEX = Regex("""seg_(\d+)\.ts""")
    }
}

@OptIn(UnstableApi::class)
class TimeshiftLoadErrorHandlingPolicy(
    private val isSessionAlive: () -> Boolean
) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val ex = loadErrorInfo.exception
        val isPlaylistTransient = ex is HlsPlaylistTracker.PlaylistStuckException ||
            ex is HlsPlaylistTracker.PlaylistResetException
        if (isSessionAlive() && isPlaylistTransient) {
            return if (loadErrorInfo.errorCount <= MAX_TIMESHIFT_RETRIES) RETRY_DELAY_MS else C.TIME_UNSET
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int {
        return if (isSessionAlive()) MAX_TIMESHIFT_RETRIES else super.getMinimumLoadableRetryCount(dataType)
    }

    companion object {
        private const val MAX_TIMESHIFT_RETRIES = 15
        private const val RETRY_DELAY_MS = 1_000L
    }
}
